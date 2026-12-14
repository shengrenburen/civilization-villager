"""运行配置：全部来自环境变量，未设置时使用保守默认值。

协议里约定的变量（见 docs/protocol.md 与 README）：
    CIV_HOST / CIV_PORT / CIV_BACKEND / CIV_MODEL / CIV_OLLAMA_URL /
    CIV_OPENAI_BASE / CIV_TIMEOUT_MS / CIV_MAX_SESSIONS /
    CIV_SESSION_TTL_S / CIV_MAX_MEMORY_TURNS / CIV_QUEUE_SIZE

额外的运维变量（可选，不设置就用默认值）：
    CIV_PROMPT_MAX_CHARS         提示总字符上限（给 256 token 小模型调小）
    CIV_PROMPT_MEMORY_ITEMS      提示里最多带最近几条记忆
    CIV_PROMPT_MEMORY_ITEM_CHARS 每条记忆最多保留多少个字符
    CIV_HEURISTIC_ON_BACKEND_ERROR 后端不可用时是否直接降级为确定性启发式（默认 1）
    CIV_LOG_LEVEL                日志级别（默认 INFO）
"""

from __future__ import annotations

import os
from dataclasses import dataclass
from typing import Mapping

BACKENDS = ("echo", "ollama", "openai")


def _str(env: Mapping[str, str], name: str, default: str) -> str:
    raw = env.get(name)
    if raw is None or raw.strip() == "":
        return default
    return raw.strip()


def _int(env: Mapping[str, str], name: str, default: int, minimum: int = 1) -> int:
    raw = env.get(name)
    if raw is None or raw.strip() == "":
        return default
    try:
        value = int(raw.strip())
    except ValueError as exc:
        raise ValueError(f"环境变量 {name} 必须是整数，实际为 {raw!r}") from exc
    if value < minimum:
        raise ValueError(f"环境变量 {name} 必须 >= {minimum}，实际为 {value}")
    return value


def _bool(env: Mapping[str, str], name: str, default: bool) -> bool:
    raw = env.get(name)
    if raw is None or raw.strip() == "":
        return default
    return raw.strip().lower() not in ("0", "false", "no", "off")


@dataclass(frozen=True)
class Settings:
    """服务的全部可调参数（不可变，便于在线程间共享）。"""

    host: str = "127.0.0.1"
    port: int = 8765
    backend: str = "echo"
    model: str = ""
    ollama_url: str = "http://127.0.0.1:11434"
    openai_base: str = "http://127.0.0.1:8080/v1"
    timeout_ms: int = 20000
    max_sessions: int = 2048
    session_ttl_s: int = 7200
    max_memory_turns: int = 8
    queue_size: int = 256
    # 以下为额外运维项
    prompt_max_chars: int = 1200
    prompt_memory_items: int = 4
    prompt_memory_item_chars: int = 60
    heuristic_on_backend_error: bool = True
    log_level: str = "INFO"

    def __post_init__(self) -> None:
        if self.backend not in BACKENDS:
            raise ValueError(f"CIV_BACKEND 必须是 {BACKENDS} 之一，实际为 {self.backend!r}")
        if not (1 <= self.port <= 65535):
            raise ValueError(f"CIV_PORT 必须在 1..65535 之间，实际为 {self.port}")
        if self.timeout_ms < 1:
            raise ValueError("CIV_TIMEOUT_MS 必须 >= 1")
        if self.max_sessions < 1:
            raise ValueError("CIV_MAX_SESSIONS 必须 >= 1")
        if self.session_ttl_s < 1:
            raise ValueError("CIV_SESSION_TTL_S 必须 >= 1")
        if self.max_memory_turns < 0:
            raise ValueError("CIV_MAX_MEMORY_TURNS 必须 >= 0")
        if self.queue_size < 1:
            raise ValueError("CIV_QUEUE_SIZE 必须 >= 1")
        if self.prompt_max_chars < 120:
            raise ValueError("CIV_PROMPT_MAX_CHARS 必须 >= 120")
        if self.prompt_memory_items < 0:
            raise ValueError("CIV_PROMPT_MEMORY_ITEMS 必须 >= 0")
        if self.prompt_memory_item_chars < 4:
            raise ValueError("CIV_PROMPT_MEMORY_ITEM_CHARS 必须 >= 4")

    @property
    def timeout_s(self) -> float:
        return self.timeout_ms / 1000.0

    @classmethod
    def from_env(cls, env: Mapping[str, str] | None = None) -> "Settings":
        env = os.environ if env is None else env
        return cls(
            host=_str(env, "CIV_HOST", "127.0.0.1"),
            port=_int(env, "CIV_PORT", 8765, minimum=1),
            backend=_str(env, "CIV_BACKEND", "echo").lower(),
            model=_str(env, "CIV_MODEL", ""),
            ollama_url=_str(env, "CIV_OLLAMA_URL", "http://127.0.0.1:11434"),
            openai_base=_str(env, "CIV_OPENAI_BASE", "http://127.0.0.1:8080/v1"),
            timeout_ms=_int(env, "CIV_TIMEOUT_MS", 20000, minimum=1),
            max_sessions=_int(env, "CIV_MAX_SESSIONS", 2048, minimum=1),
            session_ttl_s=_int(env, "CIV_SESSION_TTL_S", 7200, minimum=1),
            max_memory_turns=_int(env, "CIV_MAX_MEMORY_TURNS", 8, minimum=0),
            queue_size=_int(env, "CIV_QUEUE_SIZE", 256, minimum=1),
            prompt_max_chars=_int(env, "CIV_PROMPT_MAX_CHARS", 1200, minimum=120),
            prompt_memory_items=_int(env, "CIV_PROMPT_MEMORY_ITEMS", 4, minimum=0),
            prompt_memory_item_chars=_int(env, "CIV_PROMPT_MEMORY_ITEM_CHARS", 60, minimum=4),
            heuristic_on_backend_error=_bool(env, "CIV_HEURISTIC_ON_BACKEND_ERROR", True),
            log_level=_str(env, "CIV_LOG_LEVEL", "INFO").upper(),
        )
