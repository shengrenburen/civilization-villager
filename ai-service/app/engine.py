"""推理编排：构造提示 → 调后端 → 解析校验 → 重试一次 → 确定性启发式兜底。

并发模型：
- 全局只有一个 ``ThreadPoolExecutor(max_workers=1)``，所有推理严格串行
  （协议要求单模型串行队列）；
- 等待中的请求数超过 CIV_QUEUE_SIZE 时立刻 503，不排队堆积；
- FastAPI 端点用 ``await run_in_executor`` 调用，事件循环不被阻塞。
"""

from __future__ import annotations

import asyncio
import hashlib
import logging
import threading
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor

from .backends.base import Backend, BackendTimeout, BackendUnavailable
from .prompt import build_prompt, build_retry_prompt
from .schemas import DecisionRequest, DecisionResponse
from .sessions import DecisionRecord, SessionStore
from .settings import Settings

logger = logging.getLogger("civ.ai.engine")


class DecisionError(Exception):
    """带 HTTP 状态码的决策失败，由 main.py 转成 JSON 错误响应。"""

    def __init__(self, status_code: int, reason: str) -> None:
        super().__init__(reason)
        self.status_code = status_code
        self.reason = reason


def _clean_flavor(flavor: str | None) -> str | None:
    if not flavor:
        return None
    flat = " ".join(str(flavor).split())
    if not flat:
        return None
    return flat[:119] + "…" if len(flat) > 120 else flat


class DecisionEngine:
    def __init__(self, settings: Settings, backend: Backend, store: SessionStore) -> None:
        self.settings = settings
        self.backend = backend
        self.store = store

        self._executor = ThreadPoolExecutor(max_workers=1, thread_name_prefix="civ-infer")
        self._guard = threading.Lock()
        self._pending = 0
        self._running = 0
        self._started_at = time.time()

        self._stats_lock = threading.Lock()
        self._total = 0
        self._model_decisions = 0
        self._heuristic_decisions = 0
        self._degraded = 0
        self._latency_ms_sum = 0.0
        self._by_kind: Counter[str] = Counter()
        self._errors: Counter[str] = Counter()

    # ---- 队列 / 统计 ----

    @property
    def queue_depth(self) -> int:
        """等待中的请求数（不含正在推理的那一个）。"""
        with self._guard:
            return max(0, self._pending - self._running)

    def _count_error(self, status_code: int) -> None:
        with self._stats_lock:
            self._errors[str(status_code)] += 1

    def snapshot(self) -> dict:
        with self._stats_lock:
            total = self._total
            payload = {
                "protocolVersion": 1,
                "backend": self.backend.name,
                "model": self.settings.model or "",
                "totalRequests": total,
                "modelDecisions": self._model_decisions,
                "heuristicDecisions": self._heuristic_decisions,
                "degradedCount": self._degraded,
                "avgLatencyMs": round(self._latency_ms_sum / total, 2) if total else 0.0,
                "byKind": dict(self._by_kind),
                "errors": dict(self._errors),
                "uptimeS": round(time.time() - self._started_at, 1),
            }
        payload["queueDepth"] = self.queue_depth
        payload["sessions"] = self.store.count()
        return payload

    # ---- 对外入口 ----

    async def decide(self, request: DecisionRequest) -> DecisionResponse:
        loop = asyncio.get_running_loop()
        rejected = False
        with self._guard:
            if self._pending >= self.settings.queue_size:
                rejected = True
            else:
                self._pending += 1
        if rejected:
            logger.warning(
                "推理队列已满（pending=%d, queue_size=%d），拒绝请求 %s",
                self._pending,
                self.settings.queue_size,
                request.requestId,
            )
            with self._stats_lock:
                self._errors["503"] += 1
                self._total += 1
                self._by_kind[request.kind.value] += 1
            raise DecisionError(503, "推理队列已满，请稍后重试")
        try:
            return await loop.run_in_executor(self._executor, self._decide_blocking, request)
        finally:
            with self._guard:
                self._pending -= 1

    # ---- 单线程内执行 ----

    def _decide_blocking(self, request: DecisionRequest) -> DecisionResponse:
        started = time.perf_counter()
        kind = request.kind.value
        with self._guard:
            self._running += 1
        try:
            response = self._run(request, started)
            with self._stats_lock:
                self._by_kind[kind] += 1
            return response
        except DecisionError as exc:
            with self._stats_lock:
                self._by_kind[kind] += 1
            self._count_error(exc.status_code)
            raise
        except Exception as exc:  # 兜底：任何未预期异常都变成可降级的 503
            logger.exception("推理流程未预期异常：requestId=%s", request.requestId)
            with self._stats_lock:
                self._by_kind[kind] += 1
            self._count_error(503)
            raise DecisionError(503, "内部推理错误") from exc
        finally:
            latency_ms = max(0.0, (time.perf_counter() - started) * 1000.0)
            with self._stats_lock:
                self._total += 1
                self._latency_ms_sum += latency_ms
            with self._guard:
                self._running -= 1

    def _run(self, request: DecisionRequest, started: float) -> DecisionResponse:
        session = self.store.get_or_create(request.entityId, tier=request.tier)

        cached = session.cached(request.requestId)
        if cached is not None:
            logger.info("requestId=%s 命中幂等缓存，回放先到结论", request.requestId)
            return self._response(
                request,
                cached.option_id,
                cached.confidence,
                cached.source,
                cached.flavor,
                started,
            )

        valid_ids = {option.id for option in request.options}
        prompt = build_prompt(
            request,
            session,
            max_chars=self.settings.prompt_max_chars,
            memory_item_max_chars=self.settings.prompt_memory_item_chars,
            memory_items=self.settings.prompt_memory_items,
        )

        option_id: str | None = None
        confidence = 0.5
        flavor = ""
        fallback = False

        for attempt in (1, 2):
            attempt_prompt = prompt if attempt == 1 else build_retry_prompt(request)
            try:
                candidate, raw_confidence, raw_flavor = self.backend.decide(request, attempt_prompt)
            except BackendTimeout as exc:
                logger.warning("后端推理超时：requestId=%s（%s）", request.requestId, exc)
                raise DecisionError(504, "模型推理超时") from exc
            except BackendUnavailable as exc:
                if not self.settings.heuristic_on_backend_error:
                    logger.warning("后端不可用且未开启降级：requestId=%s（%s）", request.requestId, exc)
                    raise DecisionError(503, f"模型后端不可用：{exc}") from exc
                logger.warning("后端不可用，直接降级为确定性启发式：requestId=%s（%s）", request.requestId, exc)
                fallback = True
                option_id = None
                break

            confidence = raw_confidence
            flavor = raw_flavor
            if isinstance(candidate, str) and candidate.strip() in valid_ids:
                option_id = candidate.strip()
                break
            logger.warning(
                "第 %d 次模型输出不合格（optionId=%r 不在 options 中）：requestId=%s",
                attempt,
                candidate,
                request.requestId,
            )

        if option_id is None:
            option_id = self._heuristic(request)
            if option_id is None:
                raise DecisionError(503, "没有可用于启发式的合法选项")
            confidence = 0.35
            flavor = ""
            fallback = True

        if fallback:
            source = "HEURISTIC"
        elif self.backend.is_model:
            source = "MODEL"
        else:
            source = "HEURISTIC"

        confidence = min(1.0, max(0.0, float(confidence)))
        flavor = _clean_flavor(flavor) or ""

        session.remember(
            f"第 {request.gameDay} 天 {request.kind.value}→{option_id}",
            request.requestId,
            DecisionRecord(option_id, confidence, source, flavor),
        )

        with self._stats_lock:
            if source == "MODEL":
                self._model_decisions += 1
            else:
                self._heuristic_decisions += 1
            if fallback:
                self._degraded += 1

        logger.info(
            "决策 %s/%s → %s source=%s confidence=%.2f",
            request.entityId,
            request.kind.value,
            option_id,
            source,
            confidence,
        )
        return self._response(request, option_id, confidence, source, flavor, started)

    def _response(
        self,
        request: DecisionRequest,
        option_id: str,
        confidence: float,
        source: str,
        flavor: str,
        started: float,
    ) -> DecisionResponse:
        latency_ms = max(0, int((time.perf_counter() - started) * 1000.0))
        return DecisionResponse(
            protocolVersion=1,
            requestId=request.requestId,
            optionId=option_id,
            confidence=min(1.0, max(0.0, float(confidence))),
            source=source,
            latencyMs=latency_ms,
            flavor=_clean_flavor(flavor),
        )

    @staticmethod
    def _heuristic(request: DecisionRequest) -> str | None:
        """确定性启发式：kind + options 顺序 + entityId 哈希。

        不用 requestId，因此同一实体在同一情境下即使模型连续失败，答案也稳定。
        """
        ids = [option.id for option in request.options]
        if not ids:
            return None
        material = f"{request.kind.value}:{request.entityId}:{0 if request.seed is None else request.seed}"
        digest = hashlib.sha256(material.encode("utf-8")).hexdigest()
        kind_offset = sum(ord(char) for char in request.kind.value) % len(ids)
        index = (int(digest[:8], 16) + kind_offset) % len(ids)
        return ids[index]

    def close(self) -> None:
        try:
            self._executor.shutdown(wait=False, cancel_futures=True)
        finally:
            self.backend.close()
