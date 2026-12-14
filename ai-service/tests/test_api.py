"""HTTP 端点测试：契约字段、状态码、上下文生命周期、运维端点。"""

from __future__ import annotations

import pytest

from conftest import make_payload


def _option_set(count: int) -> list[dict]:
    return [
        {"id": f"OPT_{index}", "label": f"选项{index}", "description": "测试选项"}
        for index in range(count)
    ]


def test_decision_returns_valid_option(client):
    payload = make_payload()
    response = client.post("/v1/decision", json=payload)
    assert response.status_code == 200, response.text

    body = response.json()
    assert body["protocolVersion"] == 1
    assert body["requestId"] == payload["requestId"]
    assert body["optionId"] in {option["id"] for option in payload["options"]}
    assert 0.0 <= body["confidence"] <= 1.0
    assert body["source"] == "HEURISTIC"  # echo 后端不走模型
    assert isinstance(body["latencyMs"], int) and body["latencyMs"] >= 0
    assert len(body.get("flavor") or "") <= 120
    assert response.headers["X-Protocol-Version"] == "1"


@pytest.mark.parametrize("count", [2, 9])
def test_options_count_out_of_range_is_400(client, count):
    response = client.post("/v1/decision", json=make_payload(options=_option_set(count)))
    assert response.status_code == 400, response.text
    body = response.json()
    assert body["error"] == "BAD_REQUEST"
    assert body["detail"]
    assert response.headers["X-Protocol-Version"] == "1"


def test_duplicate_option_ids_is_400(client):
    options = [
        {"id": "FARM", "label": "种地", "description": ""},
        {"id": "FARM", "label": "重复", "description": ""},
        {"id": "BUILD_WALL", "label": "修墙", "description": ""},
    ]
    response = client.post("/v1/decision", json=make_payload(options=options))
    assert response.status_code == 400, response.text


def test_invalid_option_id_pattern_is_400(client):
    options = _option_set(3)
    options[0]["id"] = "lower_case"
    response = client.post("/v1/decision", json=make_payload(options=options))
    assert response.status_code == 400, response.text


def test_blank_label_is_400(client):
    options = _option_set(3)
    options[1]["label"] = "   "
    response = client.post("/v1/decision", json=make_payload(options=options))
    assert response.status_code == 400, response.text


def test_protocol_version_mismatch_is_400(client):
    response = client.post("/v1/decision", json=make_payload(protocolVersion=2))
    assert response.status_code == 400, response.text


def test_protocol_header_mismatch_is_400(client):
    response = client.post(
        "/v1/decision",
        json=make_payload(),
        headers={"X-Protocol-Version": "2"},
    )
    assert response.status_code == 400, response.text
    assert response.headers["X-Protocol-Version"] == "1"


def test_personality_out_of_range_is_400(client):
    personality = {
        "openness": 1.5,
        "conscientiousness": 0.47,
        "extraversion": -0.05,
        "agreeableness": 0.33,
        "neuroticism": -0.21,
    }
    response = client.post("/v1/decision", json=make_payload(context={"personality": personality}))
    assert response.status_code == 400, response.text


def test_ideology_out_of_range_is_400(client):
    response = client.post(
        "/v1/decision",
        json=make_payload(context={"ideology": {"economicAxis": -1.2, "socialAxis": 0.0, "militaryAxis": 0.0}}),
    )
    assert response.status_code == 400, response.text


def test_invalid_stage_enum_is_400(client):
    response = client.post("/v1/decision", json=make_payload(context={"stage": "OLD"}))
    assert response.status_code == 400, response.text


def test_unknown_kind_is_400(client):
    response = client.post("/v1/decision", json=make_payload(kind="DO_SOMETHING"))
    assert response.status_code == 400, response.text


def test_option_description_null_is_tolerated(client):
    options = _option_set(3)
    options[0]["description"] = None
    response = client.post("/v1/decision", json=make_payload(options=options))
    assert response.status_code == 200, response.text


def test_decision_persists_memory_and_is_idempotent(client):
    payload = make_payload()
    first = client.post("/v1/decision", json=payload)
    assert first.status_code == 200
    second = client.post("/v1/decision", json=payload)
    assert second.status_code == 200
    assert second.json()["optionId"] == first.json()["optionId"]

    meta = client.get(f"/v1/context/{payload['entityId']}").json()
    assert meta["exists"] is True
    assert meta["turns"] == 1  # 幂等回放不重复记记忆
    assert meta["tier"] == "NORMAL"
    assert "memories" not in meta  # 调试接口不暴露记忆正文


def test_delete_context_is_idempotent_and_purges_memory(client):
    payload = make_payload()
    assert client.post("/v1/decision", json=payload).status_code == 200
    entity_id = payload["entityId"]

    session = client.app.state.sessions.get(entity_id)
    assert session is not None and session.turns == 1

    deleted = client.delete(f"/v1/context/{entity_id}")
    assert deleted.status_code == 204
    assert deleted.content == b""

    # 删除会清空旧对象里的记忆文本，只留审计计数
    assert session.turns == 0
    assert not session.decisions
    assert client.app.state.sessions.purged_total == 1
    assert client.app.state.sessions.get(entity_id) is None

    # 幂等：再删一次仍 204
    assert client.delete(f"/v1/context/{entity_id}").status_code == 204

    meta = client.get(f"/v1/context/{entity_id}")
    assert meta.status_code == 200
    body = meta.json()
    assert body["exists"] is False
    assert body["turns"] == 0
    assert body["createdAt"] is None
    assert entity_id not in client.get("/v1/contexts").json()["ids"]


def test_get_unknown_context_returns_exists_false(client):
    response = client.get("/v1/context/does-not-exist")
    assert response.status_code == 200
    body = response.json()
    assert body["exists"] is False
    assert body["protocolVersion"] == 1


def test_migrate_changes_tier_and_keeps_memory(client):
    payload = make_payload()
    entity_id = payload["entityId"]
    assert client.post("/v1/decision", json=payload).status_code == 200

    before = client.get(f"/v1/context/{entity_id}").json()
    assert before["tier"] == "NORMAL"
    assert before["turns"] == 1
    memories_before = list(client.app.state.sessions.get(entity_id).memories)

    migrated = client.post(f"/v1/context/{entity_id}/migrate", json={"tier": "LEADER"})
    assert migrated.status_code == 200, migrated.text
    assert migrated.json()["tier"] == "LEADER"
    assert migrated.json()["turns"] == 1

    after = client.get(f"/v1/context/{entity_id}").json()
    assert after["tier"] == "LEADER"
    assert after["turns"] == 1
    assert list(client.app.state.sessions.get(entity_id).memories) == memories_before


def test_migrate_invalid_tier_is_400(client):
    response = client.post("/v1/context/abc/migrate", json={"tier": "KING"})
    assert response.status_code == 400


def test_contexts_list(client):
    first = make_payload(requestId="req-1", entityId="entity-1")
    second = make_payload(requestId="req-2", entityId="entity-2")
    client.post("/v1/decision", json=first)
    client.post("/v1/decision", json=second)

    body = client.get("/v1/contexts").json()
    assert body["count"] == 2
    assert set(body["ids"]) == {"entity-1", "entity-2"}


def test_healthz_structure(client):
    response = client.get("/healthz")
    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "ok"
    assert body["backend"] == "echo"
    assert isinstance(body["sessions"], int)
    assert body["queueDepth"] == 0
    assert body["modelReady"] is False
    assert response.headers["X-Protocol-Version"] == "1"


def test_stats_structure(client):
    for index in range(2):
        payload = make_payload(
            requestId=f"stats-{index}",
            entityId=f"stats-entity-{index}",
            kind="TASK_PRIORITY",
        )
        assert client.post("/v1/decision", json=payload).status_code == 200

    body = client.get("/v1/stats").json()
    assert body["protocolVersion"] == 1
    assert body["backend"] == "echo"
    assert body["totalRequests"] == 2
    assert body["heuristicDecisions"] == 2
    assert body["modelDecisions"] == 0
    assert body["degradedCount"] == 0
    assert body["byKind"]["TASK_PRIORITY"] == 2
    assert body["avgLatencyMs"] >= 0
    assert body["queueDepth"] == 0
    assert body["sessions"] == 2
    assert isinstance(body["errors"], dict)
    assert "deletedSessions" in body["sessionAudit"]


def test_invalid_json_body_is_400(client):
    response = client.post(
        "/v1/decision",
        content=b"{not json",
        headers={"Content-Type": "application/json"},
    )
    assert response.status_code == 400


def test_missing_required_field_is_400(client):
    payload = make_payload()
    payload.pop("options")
    response = client.post("/v1/decision", json=payload)
    assert response.status_code == 400
