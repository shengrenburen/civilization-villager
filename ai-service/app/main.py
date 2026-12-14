"""FastAPI 应用：实现 docs/protocol.md 的全部端点。

状态码约定：
- 400：请求体 / 协议版本校验失败（Pydantic 或手写校验）；
- 422：模型输出重试后仍无法约束成合法选项（当前实现总会先走确定性启发式，
  因此正常请求不会命中 422；错误映射与处理器保留以便后续收紧策略）；
- 503：后端不可用（关闭 CIV_HEURISTIC_ON_BACKEND_ERROR 时）/ 队列已满 / 连启发式都无合法选项；
- 504：推理超时。
"""

from __future__ import annotations

import logging
from contextlib import asynccontextmanager
from typing import Any

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, Response
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from .backends import build_backend
from .backends.base import Backend
from .engine import DecisionEngine, DecisionError
from .schemas import DecisionRequest, DecisionResponse, MigrateRequest
from .sessions import SessionStore
from .settings import Settings

PROTOCOL_VERSION = "1"
logger = logging.getLogger("civ.ai")

_ERROR_CODES = {
    400: "BAD_REQUEST",
    422: "INVALID_MODEL_OUTPUT",
    503: "SERVICE_UNAVAILABLE",
    504: "TIMEOUT",
}


class ProtocolVersionMiddleware:
    """给所有响应加 X-Protocol-Version: 1，并拒绝明确不匹配的版本声明。"""

    def __init__(self, app: ASGIApp) -> None:
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return

        headers = {key.lower(): value for key, value in scope.get("headers", [])}
        declared = headers.get(b"x-protocol-version")
        if declared is not None and declared.strip() not in (b"", b"1"):
            response = JSONResponse(
                status_code=400,
                content={
                    "error": "BAD_REQUEST",
                    "detail": f"不支持的协议版本：{declared.decode('latin-1')}（当前为 1）",
                },
                headers={"X-Protocol-Version": PROTOCOL_VERSION},
            )
            await response(scope, receive, send)
            return

        async def send_with_version(message: Message) -> None:
            if message["type"] == "http.response.start":
                raw_headers = list(message.get("headers", []))
                raw_headers = [
                    (key, value)
                    for key, value in raw_headers
                    if key.lower() != b"x-protocol-version"
                ]
                raw_headers.append((b"x-protocol-version", PROTOCOL_VERSION.encode("ascii")))
                message = {**message, "headers": raw_headers}
            await send(message)

        await self.app(scope, receive, send_with_version)


def _error(status_code: int, detail: str) -> JSONResponse:
    return JSONResponse(
        status_code=status_code,
        content={"error": _ERROR_CODES.get(status_code, "ERROR"), "detail": detail},
    )


def _first_validation_message(exc: RequestValidationError) -> str:
    errors = exc.errors()
    if not errors:
        return "请求体校验失败"
    first = errors[0]
    location = ".".join(str(part) for part in first.get("loc", ()) if part != "body")
    message = " ".join(str(first.get("msg", "校验失败")).split())
    return f"{location}: {message}" if location else message


def create_app(settings: Settings | None = None, backend: Backend | None = None) -> FastAPI:
    """构造应用。测试可注入自定义 Settings / Backend。"""
    settings = settings or Settings.from_env()
    logging.basicConfig(
        level=getattr(logging, settings.log_level, logging.INFO),
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
    )
    logging.getLogger("httpx").setLevel(logging.WARNING)

    store = SessionStore(
        max_sessions=settings.max_sessions,
        ttl_s=settings.session_ttl_s,
        max_memory_turns=settings.max_memory_turns,
    )
    backend = backend or build_backend(settings)
    engine = DecisionEngine(settings, backend, store)

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        logger.info(
            "CIV AI 服务启动：backend=%s model=%s listen=%s:%s",
            backend.name,
            settings.model or "(默认)",
            settings.host,
            settings.port,
        )
        try:
            yield
        finally:
            engine.close()
            logger.info("CIV AI 服务已停止")

    app = FastAPI(title="CIV AI Service", version="1.0.0", lifespan=lifespan)
    app.add_middleware(ProtocolVersionMiddleware)
    app.state.settings = settings
    app.state.sessions = store
    app.state.engine = engine
    app.state.backend = backend

    @app.exception_handler(RequestValidationError)
    async def on_request_validation_error(_: Request, exc: RequestValidationError) -> JSONResponse:
        detail = _first_validation_message(exc)
        logger.info("请求校验失败：%s", detail)
        return _error(400, detail)

    @app.exception_handler(DecisionError)
    async def on_decision_error(_: Request, exc: DecisionError) -> JSONResponse:
        logger.info("决策失败 %d：%s", exc.status_code, exc.reason)
        return _error(exc.status_code, exc.reason)

    @app.exception_handler(Exception)
    async def on_unexpected_error(_: Request, exc: Exception) -> JSONResponse:
        logger.exception("未处理异常", exc_info=exc)
        return _error(503, "服务内部错误")

    # ---- 决策 ----

    @app.post("/v1/decision", response_model=DecisionResponse)
    async def decision(payload: DecisionRequest) -> DecisionResponse:
        return await engine.decide(payload)

    # ---- 上下文生命周期 ----

    @app.delete("/v1/context/{entity_id}", status_code=204)
    async def delete_context(entity_id: str) -> Response:
        existed = store.delete(entity_id)
        logger.info("删除上下文 entityId=%s existed=%s", entity_id, existed)
        return Response(status_code=204)

    @app.get("/v1/context/{entity_id}")
    async def get_context(entity_id: str) -> dict[str, Any]:
        snapshot = store.snapshot(entity_id)
        if snapshot is None:
            # 协议允许 404，但调试接口用 exists=false 更便于 Java 侧确认"已销毁"
            return {
                "protocolVersion": 1,
                "entityId": entity_id,
                "exists": False,
                "tier": None,
                "turns": 0,
                "createdAt": None,
                "lastUsedAt": None,
            }
        return {"protocolVersion": 1, **snapshot}

    @app.get("/v1/contexts")
    async def list_contexts() -> dict[str, Any]:
        ids = store.ids()
        return {"protocolVersion": 1, "count": len(ids), "ids": ids}

    @app.post("/v1/context/{entity_id}/migrate")
    async def migrate_context(entity_id: str, payload: MigrateRequest) -> dict[str, Any]:
        existed = store.snapshot(entity_id) is not None
        session = store.migrate(entity_id, payload.tier)
        snapshot = session.snapshot()
        logger.info("迁移上下文 entityId=%s tier=%s existed=%s", entity_id, payload.tier.value, existed)
        return {"protocolVersion": 1, **snapshot, "wasPresent": existed}

    # ---- 运维 ----

    @app.get("/healthz")
    async def healthz() -> dict[str, Any]:
        return {
            "status": "ok",
            "backend": backend.name,
            "sessions": store.count(),
            "queueDepth": engine.queue_depth,
            "modelReady": backend.is_model,
        }

    @app.get("/v1/stats")
    async def stats() -> dict[str, Any]:
        payload = engine.snapshot()
        payload["sessionAudit"] = store.audit()
        return payload

    return app


app = create_app()
