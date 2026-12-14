"""pytest 公共夹具：全部离线，用 echo 后端。"""

from __future__ import annotations

import copy
import sys
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from app.main import create_app  # noqa: E402
from app.settings import Settings  # noqa: E402

BASE_PAYLOAD = {
    "protocolVersion": 1,
    "requestId": "5f0c9d0e-6a4f-4a0f-9a2e-1c3b4d5e6f70",
    "entityId": "00000000-0000-0000-0000-000000000001",
    "tick": 128400,
    "gameDay": 42,
    "tier": "NORMAL",
    "kind": "TASK_PRIORITY",
    "seed": -8123423421,
    "context": {
        "name": "Alan",
        "stage": "ADULT",
        "ageDays": 31,
        "lifespanDays": 68,
        "mood": 0.62,
        "personality": {
            "openness": 0.12,
            "conscientiousness": 0.47,
            "extraversion": -0.05,
            "agreeableness": 0.33,
            "neuroticism": -0.21,
        },
        "ideology": {"economicAxis": -0.18, "socialAxis": 0.22, "militaryAxis": 0.05},
        "needs": {"food": 0.31, "safety": 0.78, "belonging": 0.55},
        "memories": ["day 39: 被一只僵尸追过", "day 41: 和 Mira 一起修好了东墙"],
        "facts": {"village.foodRatio": "1.24", "village.threatLevel": "0.10"},
    },
    "options": [
        {"id": "CHOP_WOOD", "label": "去砍树", "description": "储备木材，为建造做准备"},
        {"id": "FARM", "label": "去种地", "description": "补充食物库存"},
        {"id": "BUILD_WALL", "label": "修城墙", "description": "提高防御，消耗石料"},
    ],
}


def make_payload(**overrides):
    """基于协议示例构造合法请求；context 做浅合并，options 整体替换。"""
    payload = copy.deepcopy(BASE_PAYLOAD)
    for key, value in overrides.items():
        if key == "context" and isinstance(value, dict):
            payload["context"].update(copy.deepcopy(value))
        else:
            payload[key] = copy.deepcopy(value)
    return payload


@pytest.fixture
def settings() -> Settings:
    return Settings(
        backend="echo",
        max_sessions=32,
        session_ttl_s=3600,
        max_memory_turns=8,
        queue_size=16,
        prompt_max_chars=1200,
    )


@pytest.fixture
def client(settings):
    app = create_app(settings)
    with TestClient(app) as test_client:
        yield test_client
