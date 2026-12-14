"""提示构建测试：字符上限、选项保留、记忆裁剪、强约束。"""

from __future__ import annotations

from app.prompt import build_prompt, build_retry_prompt
from app.schemas import DecisionRequest
from app.sessions import DecisionRecord, SessionStore
from conftest import make_payload


def _request(**overrides) -> DecisionRequest:
    return DecisionRequest.model_validate(make_payload(**overrides))


def test_prompt_fits_char_limit_with_huge_memory():
    request = _request(context={"memories": ["记忆" * 100 for _ in range(50)]})
    store = SessionStore(max_sessions=2, ttl_s=100, max_memory_turns=32)
    session = store.get_or_create(request.entityId)
    for index in range(30):
        session.memories.append(f"第{index}天：一条非常长的记忆内容" * 4)

    prompt = build_prompt(
        request,
        session,
        max_chars=800,
        memory_item_max_chars=24,
        memory_items=4,
    )

    assert len(prompt) <= 800
    for option in request.options:
        assert option.id in prompt
    assert "只能" in prompt  # 铁律必须始终存在
    # 只取最近 4 条记忆
    assert "第29天" in prompt
    assert "第0天" not in prompt
    assert "第25天" not in prompt


def test_prompt_without_session_is_still_hard_constrained():
    request = _request()
    prompt = build_prompt(request, None, max_chars=1200)

    assert len(prompt) <= 1200
    assert "optionId" in prompt
    for option in request.options:
        assert option.id in prompt


def test_prompt_compacts_when_budget_is_tight():
    options = [
        {"id": f"OPTION_{index}", "label": f"选项{index}", "description": "描述" * 30}
        for index in range(8)
    ]
    request = _request(options=options)
    prompt = build_prompt(request, None, max_chars=320)

    assert len(prompt) <= 320
    for option in options:
        assert option["id"] in prompt
    assert "只能" in prompt


def test_retry_prompt_contains_only_ids():
    request = _request()
    prompt = build_retry_prompt(request)

    for option in request.options:
        assert option.id in prompt
    assert "去砍树" not in prompt  # 第二次不给标签
    assert "optionId" in prompt
    assert len(prompt) <= 600


def test_memory_lines_are_truncated():
    request = _request()
    store = SessionStore(max_sessions=2, ttl_s=100, max_memory_turns=8)
    session = store.get_or_create(request.entityId)
    long_line = "甲" * 500
    session.memories.append(long_line)

    prompt = build_prompt(request, session, max_chars=1200, memory_item_max_chars=20)

    assert "甲" * 19 in prompt
    assert "甲" * 21 not in prompt


def test_facts_and_memories_do_not_leak_into_retry_prompt():
    request = _request()
    prompt = build_retry_prompt(request)
    assert "village.foodRatio" not in prompt
