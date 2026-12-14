"""确定性离线后端：不依赖任何模型，用于开发与测试。

用 entityId + requestId 的稳定哈希在选项里挑一个，同一请求永远同一答案。
"""

from __future__ import annotations

import hashlib
from typing import Optional

from ..schemas import DecisionRequest
from .base import Backend

_FLAVOR_LINES = (
    "先把手头这件事做了。",
    "按部就班，别急。",
    "这个稳妥。",
    "该动手了。",
    "想好了，就它。",
)


class EchoBackend(Backend):
    name = "echo"
    is_model = False

    def decide(self, request: DecisionRequest, prompt: str) -> tuple[Optional[str], float, str]:
        digest = hashlib.sha256(f"{request.entityId}:{request.requestId}".encode("utf-8")).hexdigest()
        option = request.options[int(digest[:8], 16) % len(request.options)]
        confidence = 0.55 + (int(digest[8:12], 16) % 40) / 100.0
        flavor = _FLAVOR_LINES[int(digest[12:16], 16) % len(_FLAVOR_LINES)]
        return option.id, round(confidence, 2), flavor
