"""后端工厂：按 CIV_BACKEND 选择具体实现。"""

from __future__ import annotations

from ..settings import Settings
from .base import (
    Backend,
    BackendError,
    BackendTimeout,
    BackendUnavailable,
    parse_decision_payload,
)
from .echo import EchoBackend
from .ollama import OllamaBackend
from .openai import OpenAICompatibleBackend

__all__ = [
    "Backend",
    "BackendError",
    "BackendTimeout",
    "BackendUnavailable",
    "EchoBackend",
    "OllamaBackend",
    "OpenAICompatibleBackend",
    "build_backend",
    "parse_decision_payload",
]


def build_backend(settings: Settings) -> Backend:
    """按配置构造后端；参数不合法时直接抛 ValueError（启动即失败，不静默）。"""
    if settings.backend == "echo":
        return EchoBackend()
    if settings.backend == "ollama":
        return OllamaBackend(settings.ollama_url, settings.model, settings.timeout_ms)
    if settings.backend == "openai":
        return OpenAICompatibleBackend(settings.openai_base, settings.model, settings.timeout_ms)
    raise ValueError(f"不支持的后端：{settings.backend!r}")
