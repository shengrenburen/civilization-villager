"""后端工具测试：模型输出解析、OpenAI URL 归一化、echo 确定性。"""

from __future__ import annotations

from app.backends.base import parse_decision_payload
from app.backends.echo import EchoBackend
from app.backends.openai import chat_completions_url
from app.schemas import DecisionRequest
from conftest import make_payload


def test_parse_plain_json():
    option_id, confidence, flavor = parse_decision_payload(
        '{"optionId":"FARM","confidence":0.7,"flavor":"去种地"}'
    )
    assert option_id == "FARM"
    assert confidence == 0.7
    assert flavor == "去种地"


def test_parse_fenced_json():
    text = '```json\n{"optionId": "BUILD_WALL", "confidence": 0.4}\n```'
    option_id, confidence, _ = parse_decision_payload(text)
    assert option_id == "BUILD_WALL"
    assert confidence == 0.4


def test_parse_regex_fallback():
    option_id, _, _ = parse_decision_payload('decision: optionId="CHOP_WOOD" 完毕')
    assert option_id == "CHOP_WOOD"


def test_parse_bare_option_id():
    option_id, confidence, flavor = parse_decision_payload("FARM")
    assert option_id == "FARM"
    assert confidence == 0.5
    assert flavor == ""


def test_parse_garbage_returns_none():
    assert parse_decision_payload("我不想选。")[0] is None
    assert parse_decision_payload("")[0] is None


def test_confidence_is_clamped():
    assert parse_decision_payload('{"optionId":"FARM","confidence":9}')[1] == 1.0
    assert parse_decision_payload('{"optionId":"FARM","confidence":"abc"}')[1] == 0.5


def test_chat_completions_url_normalization():
    assert chat_completions_url("http://127.0.0.1:8080/v1") == "http://127.0.0.1:8080/v1/chat/completions"
    assert chat_completions_url("http://127.0.0.1:8080/v1/") == "http://127.0.0.1:8080/v1/chat/completions"
    assert chat_completions_url("http://127.0.0.1:8080") == "http://127.0.0.1:8080/v1/chat/completions"
    assert (
        chat_completions_url("http://127.0.0.1:8080/v1/chat/completions")
        == "http://127.0.0.1:8080/v1/chat/completions"
    )


def test_echo_backend_is_deterministic():
    request = DecisionRequest.model_validate(make_payload())
    backend = EchoBackend()
    first = backend.decide(request, "ignored")
    second = backend.decide(request, "ignored")
    assert first == second
    assert first[0] in {option.id for option in request.options}
    assert 0.0 <= first[1] <= 1.0
