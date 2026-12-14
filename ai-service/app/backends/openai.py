"""OpenAI 兼容后端：POST {base}/v1/chat/completions，兼容 llama.cpp server。

CIV_OPENAI_BASE 默认 http://127.0.0.1:8080/v1（llama.cpp server 的默认端口）。
不带 response_format，尽量兼容各种 OpenAI 兼容实现；JSON 由提示 + 解析器兜底。
"""

from __future__ import annotations

import logging
from typing import Optional

import httpx

from ..schemas import DecisionRequest
from .base import Backend, BackendTimeout, BackendUnavailable, parse_decision_payload

logger = logging.getLogger("civ.ai.backend.openai")

DEFAULT_MODEL = "local-model"


def chat_completions_url(base: str) -> str:
    """把 base 归一化成 .../v1/chat/completions。"""
    normalized = base.rstrip("/")
    if normalized.endswith("/chat/completions"):
        return normalized
    if normalized.endswith("/v1"):
        return f"{normalized}/chat/completions"
    return f"{normalized}/v1/chat/completions"


class OpenAICompatibleBackend(Backend):
    name = "openai"
    is_model = True

    def __init__(self, base_url: str, model: str = "", timeout_ms: int = 20000) -> None:
        self.base_url = base_url.rstrip("/")
        self.model = model or DEFAULT_MODEL
        self._url = chat_completions_url(self.base_url)
        self._client = httpx.Client(timeout=httpx.Timeout(timeout_ms / 1000.0))

    def decide(self, request: DecisionRequest, prompt: str) -> tuple[Optional[str], float, str]:
        payload = {
            "model": self.model,
            "messages": [{"role": "user", "content": prompt}],
            "temperature": 0.2,
            "max_tokens": 96,
            "stream": False,
        }
        try:
            response = self._client.post(self._url, json=payload)
        except httpx.TimeoutException as exc:
            raise BackendTimeout(f"OpenAI 兼容后端推理超时（{self._url}）") from exc
        except httpx.HTTPError as exc:
            raise BackendUnavailable(f"无法连接 OpenAI 兼容后端：{exc}") from exc

        if response.status_code >= 500:
            raise BackendUnavailable(f"OpenAI 兼容后端服务端错误 HTTP {response.status_code}")
        if response.status_code != 200:
            raise BackendUnavailable(
                f"OpenAI 兼容后端返回 HTTP {response.status_code}：{response.text[:160]}"
            )
        try:
            data = response.json()
        except ValueError as exc:
            raise BackendUnavailable("OpenAI 兼容后端响应不是合法 JSON") from exc

        content = ""
        choices = data.get("choices") if isinstance(data, dict) else None
        if isinstance(choices, list) and choices:
            message = choices[0].get("message") if isinstance(choices[0], dict) else None
            if isinstance(message, dict):
                content = message.get("content") or ""
        logger.debug("OpenAI 兼容后端原始输出：%r", content[:300])
        return parse_decision_payload(content)

    def close(self) -> None:
        self._client.close()
