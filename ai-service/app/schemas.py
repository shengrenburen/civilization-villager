"""协议 v1 的请求 / 响应模型（Pydantic v2）。

校验范围严格照 docs/protocol.md 的"服务端必须校验"表；
协议没有给出约束的字段（如 needs、facts、memories 条目数量）一律宽松接受，
避免对 Java 侧产生没有约定的 400。未知字段直接忽略。
"""

from __future__ import annotations

import re
from enum import Enum
from typing import Any

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

_OPTION_ID_RE = re.compile(r"^[A-Z0-9_]{1,48}$")


class Tier(str, Enum):
    NORMAL = "NORMAL"
    LEADER = "LEADER"


class Kind(str, Enum):
    TASK_PRIORITY = "TASK_PRIORITY"
    TOOL_CRAFT_ORDER = "TOOL_CRAFT_ORDER"
    LOCAL_TACTIC = "LOCAL_TACTIC"
    STYLE_FORK = "STYLE_FORK"
    TRADE_ACTION = "TRADE_ACTION"
    RESOURCE_DECREE = "RESOURCE_DECREE"
    DIPLOMACY = "DIPLOMACY"
    INSTITUTION_VOTE = "INSTITUTION_VOTE"
    WAR_COUNCIL = "WAR_COUNCIL"


class Stage(str, Enum):
    INFANT = "INFANT"
    CHILD = "CHILD"
    TEEN = "TEEN"
    ADULT = "ADULT"
    ELDER = "ELDER"


class Source(str, Enum):
    MODEL = "MODEL"
    FALLBACK = "FALLBACK"
    HEURISTIC = "HEURISTIC"


class _ProtocolModel(BaseModel):
    model_config = ConfigDict(extra="ignore")


class Option(_ProtocolModel):
    """一个候选项。id 是唯一对执行层有意义的东西。"""

    id: str = Field(..., min_length=1, max_length=48)
    label: str = Field(..., min_length=1)
    description: str = ""

    @field_validator("id")
    @classmethod
    def _id_pattern(cls, value: str) -> str:
        if not _OPTION_ID_RE.fullmatch(value):
            raise ValueError("options[].id 只能由 [A-Z0-9_] 组成，长度 1-48")
        return value

    @field_validator("label")
    @classmethod
    def _label_not_blank(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("options[].label 不能为空白")
        return value

    @field_validator("description", mode="before")
    @classmethod
    def _description_none_as_empty(cls, value: object) -> object:
        return "" if value is None else value


class Personality(_ProtocolModel):
    openness: float = Field(0.0, ge=-1.0, le=1.0)
    conscientiousness: float = Field(0.0, ge=-1.0, le=1.0)
    extraversion: float = Field(0.0, ge=-1.0, le=1.0)
    agreeableness: float = Field(0.0, ge=-1.0, le=1.0)
    neuroticism: float = Field(0.0, ge=-1.0, le=1.0)


class Ideology(_ProtocolModel):
    economicAxis: float = Field(0.0, ge=-1.0, le=1.0)
    socialAxis: float = Field(0.0, ge=-1.0, le=1.0)
    militaryAxis: float = Field(0.0, ge=-1.0, le=1.0)


class Needs(_ProtocolModel):
    """协议未约定取值范围，只用于提示，不做硬校验。"""

    food: float = 0.0
    safety: float = 0.0
    belonging: float = 0.0


class EntityContext(_ProtocolModel):
    name: str = ""
    stage: Stage
    ageDays: int = Field(0, ge=0)
    lifespanDays: int = Field(0, ge=0)
    mood: float = 0.0
    personality: Personality = Field(default_factory=Personality)
    ideology: Ideology = Field(default_factory=Ideology)
    needs: Needs = Field(default_factory=Needs)
    memories: list[str] = Field(default_factory=list)
    facts: dict[str, Any] = Field(default_factory=dict)


class DecisionRequest(_ProtocolModel):
    protocolVersion: int
    requestId: str
    entityId: str
    tick: int = 0
    gameDay: int = 0
    tier: Tier
    kind: Kind
    seed: int | None = None
    context: EntityContext
    options: list[Option] = Field(..., min_length=3, max_length=8)

    @field_validator("protocolVersion")
    @classmethod
    def _protocol_version_is_one(cls, value: int) -> int:
        if value != 1:
            raise ValueError("protocolVersion 必须为 1")
        return value

    @field_validator("requestId", "entityId")
    @classmethod
    def _non_empty_ids(cls, value: str, info) -> str:
        if not value.strip():
            raise ValueError(f"{info.field_name} 不能为空")
        return value

    @model_validator(mode="after")
    def _option_ids_unique(self) -> "DecisionRequest":
        ids = [option.id for option in self.options]
        if len(set(ids)) != len(ids):
            raise ValueError("options[].id 必须互不重复")
        return self


class DecisionResponse(_ProtocolModel):
    protocolVersion: int = 1
    requestId: str
    optionId: str
    confidence: float = Field(..., ge=0.0, le=1.0)
    source: Source
    latencyMs: int = Field(..., ge=0)
    flavor: str | None = Field(None, max_length=120)

    @field_validator("protocolVersion")
    @classmethod
    def _protocol_version_is_one(cls, value: int) -> int:
        if value != 1:
            raise ValueError("protocolVersion 必须为 1")
        return value


class MigrateRequest(_ProtocolModel):
    tier: Tier
