"""Ollama 后端：POST /api/chat，format=json，一次只取一条消息。

Ollama 默认 11434 端口；CIV_MODEL 不填时用 qwen2.5:0.5b（0.5B 级小模型）。
"""

from __future__ import annotations

import logging
from typing import Optional

import httpx

from ..schemas import DecisionRequest
from .base import Backend, BackendTimeout, BackendUnavailable, parse_decision_payload

logger = logging.getLogger("civ.ai.backend.ollama")

DEFAULT_MODEL = "qwen2.5:0.5b"


class OllamaBackend(Backend):
    name = "ollama"
    is_model = True

    def __init__(self, base_url: str, model: str = "", timeout_ms: int = 20000) -> None:
        self.base_url = base_url.rstrip("/")
        self.model = model or DEFAULT_MODEL
        self._client = httpx.Client(timeout=httpx.Timeout(timeout_ms / 1000.0))

    def decide(self, request: DecisionRequest, prompt: str) -> tuple[Optional[str], float, str]:
        payload = {
            "model": self.model,
            "messages": [{"role": "user", "content": prompt}],
            "stream": False,
            "format": "json",
            "options": {"temperature": 0.2, "num_predict": 96},
        }
        try:
            response = self._client.post(f"{self.base_url}/api/chat", json=payload)
        except httpx.TimeoutException as exc:
            raise BackendTimeout(f"Ollama 推理超时（{self.model}）") from exc
        except httpx.HTTPError as exc:
            raise BackendUnavailable(f"无法连接 Ollama：{exc}") from exc

        if response.status_code >= 500:
            raise BackendUnavailable(f"Ollama 服务端错误 HTTP {response.status_code}")
        if response.status_code != 200:
            raise BackendUnavailable(
                f"Ollama 返回 HTTP {response.status_code}：{response.text[:160]}"
            )
        try:
            data = response.json()
        except ValueError as exc:
            raise BackendUnavailable("Ollama 响应不是合法 JSON") from exc

        content = ""
        message = data.get("message") if isinstance(data, dict) else None
        if isinstance(message, dict):
            content = message.get("content") or ""
        if not content and isinstance(data, dict):
            content = data.get("response") or ""
        logger.debug("Ollama 原始输出：%r", content[:300])
        return parse_decision_payload(content)

    def close(self) -> None:
        self._client.close()
