"""后端抽象与"模型原始输出 → optionId"的容错解析。

后端只负责拿到文本并尽力解析，不负责判断 id 是否属于请求的 options；
合法性校验、重试、降级都在 engine 里统一做。
"""

from __future__ import annotations

import json
import re
from abc import ABC, abstractmethod
from typing import Optional

from ..schemas import DecisionRequest


class BackendError(Exception):
    """所有后端异常的父类，HTTP 层据此映射 503。"""

    status_code = 503


class BackendUnavailable(BackendError):
    """连不上 / 非 2xx / 响应损坏。"""

    status_code = 503


class BackendTimeout(BackendError):
    """推理超时。"""

    status_code = 504


class Backend(ABC):
    name = "base"
    is_model = True

    @abstractmethod
    def decide(self, request: DecisionRequest, prompt: str) -> tuple[Optional[str], float, str]:
        """返回 (optionId 或 None, confidence, flavor)。

        optionId 可能是模型编造的非法 id，由 engine 校验。
        """

    def close(self) -> None:
        """释放连接等资源；默认无事可做。"""


_JSON_OBJECT_RE = re.compile(r"\{.*\}", re.S)
_KEYED_ID_RE = re.compile(r'"?(?:optionId|option_id|choice|action|id)"?\s*[:=]\s*"([A-Za-z0-9_]{1,64})"')
_BARE_ID_RE = re.compile(r"^\s*([A-Za-z0-9_]{1,64})\s*$")
_KEY_NAMES = ("optionId", "option_id", "choice", "action", "id", "answer")


def _strip_code_fence(text: str) -> str:
    stripped = text.strip()
    if not stripped.startswith("```"):
        return stripped
    stripped = re.sub(r"^```[A-Za-z]*\s*", "", stripped)
    stripped = re.sub(r"\s*```$", "", stripped)
    return stripped.strip()


def _coerce_confidence(value: object) -> float:
    try:
        number = float(value)  # type: ignore[arg-type]
    except (TypeError, ValueError):
        return 0.5
    return min(1.0, max(0.0, number))


def parse_decision_payload(text: str) -> tuple[Optional[str], float, str]:
    """从模型输出里尽力取出 (optionId, confidence, flavor)。"""
    if not text or not text.strip():
        return None, 0.5, ""
    raw = _strip_code_fence(text)

    data: object = None
    try:
        data = json.loads(raw)
    except json.JSONDecodeError:
        match = _JSON_OBJECT_RE.search(raw)
        if match:
            try:
                data = json.loads(match.group(0))
            except json.JSONDecodeError:
                data = None

    option_id: Optional[str] = None
    confidence = 0.5
    flavor = ""

    if isinstance(data, dict):
        for key in _KEY_NAMES:
            value = data.get(key)
            if isinstance(value, str) and value.strip():
                option_id = value.strip()
                break
        confidence = _coerce_confidence(data.get("confidence", 0.5))
        raw_flavor = data.get("flavor")
        if isinstance(raw_flavor, str):
            flavor = raw_flavor

    if option_id is None:
        match = _KEYED_ID_RE.search(raw)
        if match:
            option_id = match.group(1)

    if option_id is None:
        match = _BARE_ID_RE.match(raw)
        if match:
            option_id = match.group(1)

    return option_id, confidence, flavor
