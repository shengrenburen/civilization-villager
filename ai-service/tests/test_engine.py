"""推理编排测试：重试、降级、幂等、超时与队列上限。"""

from __future__ import annotations

import asyncio
import time

import pytest
from fastapi.testclient import TestClient

from app.backends.base import Backend, BackendTimeout, BackendUnavailable
from app.engine import DecisionError
from app.engine import DecisionEngine
from app.main import create_app
from app.schemas import DecisionRequest
from app.sessions import SessionStore
from app.settings import Settings
from conftest import make_payload


class ScriptedBackend(Backend):
    name = "scripted"
    is_model = True

    def __init__(self, outputs):
        self.outputs = list(outputs)
        self.prompts: list[str] = []

    def decide(self, request, prompt):
        self.prompts.append(prompt)
        return self.outputs.pop(0)


class AlwaysInvalidBackend(Backend):
    name = "invalid"
    is_model = True

    def __init__(self):
        self.prompts: list[str] = []

    def decide(self, request, prompt):
        self.prompts.append(prompt)
        return "EAT_CAKE", 0.99, "我就想吃蛋糕"


class DownBackend(Backend):
    name = "down"
    is_model = True

    def decide(self, request, prompt):
        raise BackendUnavailable("connection refused")


class TimeoutBackend(Backend):
    name = "timeout"
    is_model = True

    def decide(self, request, prompt):
        raise BackendTimeout("模拟超时")


def _client(settings: Settings, backend: Backend) -> TestClient:
    return TestClient(create_app(settings, backend))


def test_invalid_output_retried_with_stricter_prompt_then_model_succeeds():
    backend = ScriptedBackend([("NOT_AN_OPTION", 0.9, "胡说"), ("FARM", 0.8, "去种地")])
    with _client(Settings(backend="echo"), backend) as client:
        response = client.post("/v1/decision", json=make_payload())

    assert response.status_code == 200, response.text
    body = response.json()
    assert body["optionId"] == "FARM"
    assert body["source"] == "MODEL"
    assert body["flavor"] == "去种地"
    assert len(backend.prompts) == 2
    # 第二次提示更强：只给 id 列表，不带标签
    assert "去砍树" not in backend.prompts[1]
    assert "CHOP_WOOD" in backend.prompts[1]
    assert "只能" in backend.prompts[1]


def test_invalid_output_twice_falls_back_to_heuristic():
    backend = AlwaysInvalidBackend()
    with _client(Settings(backend="echo"), backend) as client:
        first = client.post("/v1/decision", json=make_payload(requestId="req-a"))
        second = client.post(
            "/v1/decision",
            json=make_payload(requestId="req-b"),
        )
        stats = client.get("/v1/stats").json()

    assert len(backend.prompts) == 4  # 每次请求都重试一次
    assert first.status_code == 200 and second.status_code == 200
    first_body, second_body = first.json(), second.json()
    assert first_body["source"] == "HEURISTIC"
    assert first_body["optionId"] in {"CHOP_WOOD", "FARM", "BUILD_WALL"}
    # 启发式只跟 kind + entityId + seed 有关，与 requestId 无关 => 两次结果一致
    assert first_body["optionId"] == second_body["optionId"]
    assert stats["degradedCount"] == 2
    assert stats["modelDecisions"] == 0
    assert stats["heuristicDecisions"] == 2


def test_backend_unavailable_degrades_to_heuristic_by_default():
    with _client(Settings(backend="echo"), DownBackend()) as client:
        response = client.post("/v1/decision", json=make_payload())
        stats = client.get("/v1/stats").json()

    assert response.status_code == 200, response.text
    assert response.json()["source"] == "HEURISTIC"
    assert stats["degradedCount"] == 1


def test_backend_unavailable_returns_503_when_heuristic_disabled():
    settings = Settings(backend="echo", heuristic_on_backend_error=False)
    with _client(settings, DownBackend()) as client:
        response = client.post("/v1/decision", json=make_payload())

    assert response.status_code == 503
    assert response.json()["error"] == "SERVICE_UNAVAILABLE"


def test_backend_timeout_returns_504():
    with _client(Settings(backend="echo"), TimeoutBackend()) as client:
        response = client.post("/v1/decision", json=make_payload())

    assert response.status_code == 504
    assert response.json()["error"] == "TIMEOUT"
    assert response.headers["X-Protocol-Version"] == "1"


def test_queue_full_returns_503():
    class SlowBackend(Backend):
        name = "slow"
        is_model = True

        def decide(self, request, prompt):
            time.sleep(0.3)
            return "FARM", 0.9, ""

    settings = Settings(backend="echo", queue_size=1)
    engine = DecisionEngine(
        settings,
        SlowBackend(),
        SessionStore(max_sessions=4, ttl_s=60, max_memory_turns=4),
    )
    request_one = DecisionRequest.model_validate(make_payload(requestId="queue-1", entityId="queue-entity-1"))
    request_two = DecisionRequest.model_validate(make_payload(requestId="queue-2", entityId="queue-entity-2"))

    async def scenario():
        first = asyncio.create_task(engine.decide(request_one))
        await asyncio.sleep(0.05)  # 让第一个请求进入单线程执行器
        with pytest.raises(DecisionError) as error:
            await engine.decide(request_two)
        assert error.value.status_code == 503
        assert (await first).optionId == "FARM"

    try:
        asyncio.run(scenario())
    finally:
        engine.close()


def test_engine_close_is_idempotent():
    engine = DecisionEngine(
        Settings(backend="echo"),
        AlwaysInvalidBackend(),
        SessionStore(),
    )
    engine.close()
    engine.close()
