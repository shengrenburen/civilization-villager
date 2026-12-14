"""会话存储单测：LRU、TTL、删除即焚、迁移保留记忆。"""

from __future__ import annotations

from app.schemas import Tier
from app.sessions import DecisionRecord, SessionStore


def test_delete_purges_memory_text_and_keeps_audit_counter_only():
    store = SessionStore(max_sessions=4, ttl_s=100, max_memory_turns=4)
    session = store.get_or_create("entity-1", tier=Tier.NORMAL)
    session.remember(
        "第 42 天 TASK_PRIORITY→FARM 的秘密记忆",
        "req-1",
        DecisionRecord("FARM", 0.7, "MODEL", "去种地"),
    )
    assert session.turns == 1
    assert session.cached("req-1") is not None

    assert store.delete("entity-1") is True
    # 旧引用里的文本也必须被清空（"死亡即焚"）
    assert session.turns == 0
    assert not session.decisions
    assert store.get("entity-1") is None
    assert store.count() == 0
    assert store.purged_total == 1
    assert store.audit() == {"deletedSessions": 1, "expiredSessions": 0, "evictedSessions": 0}


def test_delete_is_idempotent():
    store = SessionStore()
    assert store.delete("nobody") is False
    assert store.purged_total == 0


def test_lru_eviction_keeps_recently_used():
    store = SessionStore(max_sessions=2, ttl_s=100, max_memory_turns=2)
    store.get_or_create("a")
    store.get_or_create("b")
    store.get("a")  # a 变成最近使用
    store.get_or_create("c")  # 淘汰 b

    assert store.get("a") is not None
    assert store.get("b") is None
    assert store.count() == 2
    assert store.evicted_total == 1


def test_ttl_expiry_drops_session():
    now = [1000.0]
    store = SessionStore(max_sessions=4, ttl_s=10, max_memory_turns=2, clock=lambda: now[0])
    session = store.get_or_create("a")
    session.remember("记忆", "req-1", DecisionRecord("FARM", 0.5, "HEURISTIC"))

    now[0] += 5
    assert store.get("a") is not None  # 这次访问把 last_used_at 刷新到 1005

    now[0] += 11  # 距上次使用 11 秒 > ttl
    assert store.get("a") is None
    assert store.expired_total == 1
    assert store.count() == 0


def test_migrate_switches_tier_in_place_and_keeps_memory():
    store = SessionStore(max_sessions=4, ttl_s=100, max_memory_turns=4)
    session = store.get_or_create("leader-to-be", tier=Tier.NORMAL)
    session.remember("第 42 天 TASK_PRIORITY→FARM", "req-1", DecisionRecord("FARM", 0.6, "HEURISTIC"))

    migrated = store.migrate("leader-to-be", Tier.LEADER)
    assert migrated is session
    assert migrated.tier is Tier.LEADER
    assert migrated.turns == 1
    assert store.count() == 1
    assert store.snapshot("leader-to-be")["tier"] == "LEADER"


def test_memory_turns_are_capped():
    store = SessionStore(max_sessions=4, ttl_s=100, max_memory_turns=3)
    session = store.get_or_create("e")
    for index in range(5):
        session.remember(f"第{index}天", f"req-{index}", DecisionRecord("FARM", 0.5, "HEURISTIC"))
    assert session.turns == 3
    assert list(session.memories) == ["第2天", "第3天", "第4天"]
