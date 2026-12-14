"""会话存储：每个 entityId 一份村民记忆，仅存在于内存。

设计要点：
- 容量上限 + LRU 淘汰 + TTL 惰性过期；
- ``delete()`` 是"死亡即焚"：先清空记忆文本与决策记录，再从索引移除，
  外部只累加一个不含内容的审计计数；
- ``migrate()`` 原地切换 tier，不重建会话，因此记忆不丢。
"""

from __future__ import annotations

import threading
import time
from collections import OrderedDict, deque
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Callable

from .schemas import Tier

# 每个会话最多缓存的 requestId 结论数（只用于幂等回放，不参与提示）
DECISION_HISTORY = 64


def _iso(ts: float) -> str:
    return datetime.fromtimestamp(ts, tz=timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")


@dataclass
class DecisionRecord:
    """一次决策的结论，用于同一 requestId 的幂等回放。"""

    option_id: str
    confidence: float
    source: str
    flavor: str = ""


@dataclass
class Session:
    entity_id: str
    tier: Tier
    created_at: float
    last_used_at: float
    memories: deque[str] = field(default_factory=lambda: deque(maxlen=8))
    decisions: "OrderedDict[str, DecisionRecord]" = field(default_factory=OrderedDict)

    @property
    def turns(self) -> int:
        return len(self.memories)

    def touch(self, now: float) -> None:
        self.last_used_at = now

    def remember(self, memory_line: str, request_id: str, record: DecisionRecord) -> None:
        if self.memories.maxlen != 0:
            self.memories.append(memory_line)
        self.decisions[request_id] = record
        while len(self.decisions) > DECISION_HISTORY:
            self.decisions.popitem(last=False)

    def cached(self, request_id: str) -> DecisionRecord | None:
        return self.decisions.get(request_id)

    def clear(self) -> None:
        """彻底丢弃记忆与决策文本（死亡即焚的落点）。"""
        self.memories.clear()
        self.decisions.clear()

    def snapshot(self) -> dict:
        return {
            "entityId": self.entity_id,
            "exists": True,
            "tier": self.tier.value,
            "turns": self.turns,
            "createdAt": _iso(self.created_at),
            "lastUsedAt": _iso(self.last_used_at),
        }


class SessionStore:
    """线程安全的会话表（FastAPI 端点与单线程推理器都会访问）。"""

    def __init__(
        self,
        max_sessions: int = 2048,
        ttl_s: int = 7200,
        max_memory_turns: int = 8,
        clock: Callable[[], float] | None = None,
    ) -> None:
        self.max_sessions = max(1, int(max_sessions))
        self.ttl_s = max(1.0, float(ttl_s))
        self.max_memory_turns = max(0, int(max_memory_turns))
        self._clock = clock or time.time
        self._lock = threading.RLock()
        self._items: "OrderedDict[str, Session]" = OrderedDict()
        # 只保留不含内容的审计计数
        self.purged_total = 0
        self.expired_total = 0
        self.evicted_total = 0

    # ---- 内部工具（调用时已持锁） ----

    def _now(self) -> float:
        return float(self._clock())

    def _expire_locked(self, now: float) -> None:
        stale = [key for key, session in self._items.items() if now - session.last_used_at > self.ttl_s]
        for key in stale:
            session = self._items.pop(key)
            session.clear()
            self.expired_total += 1

    def _evict_locked(self) -> None:
        while len(self._items) > self.max_sessions:
            _, victim = self._items.popitem(last=False)
            victim.clear()
            self.evicted_total += 1

    def _create_locked(self, entity_id: str, tier: Tier, now: float) -> Session:
        session = Session(
            entity_id=entity_id,
            tier=tier,
            created_at=now,
            last_used_at=now,
            memories=deque(maxlen=self.max_memory_turns),
        )
        self._items[entity_id] = session
        self._evict_locked()
        return session

    # ---- 公开接口 ----

    def get(self, entity_id: str) -> Session | None:
        with self._lock:
            now = self._now()
            self._expire_locked(now)
            session = self._items.get(entity_id)
            if session is None:
                return None
            session.touch(now)
            self._items.move_to_end(entity_id)
            return session

    def get_or_create(self, entity_id: str, tier: Tier = Tier.NORMAL) -> Session:
        with self._lock:
            now = self._now()
            self._expire_locked(now)
            session = self._items.get(entity_id)
            if session is not None:
                session.touch(now)
                self._items.move_to_end(entity_id)
                return session
            return self._create_locked(entity_id, tier, now)

    def delete(self, entity_id: str) -> bool:
        """删除会话，返回之前是否存在。不存在也安全（幂等）。"""
        with self._lock:
            self._expire_locked(self._now())
            session = self._items.pop(entity_id, None)
            if session is None:
                return False
            session.clear()
            self.purged_total += 1
            return True

    def migrate(self, entity_id: str, tier: Tier) -> Session:
        """原地切换 tier；会话不存在时以新 tier 建一个空会话。"""
        with self._lock:
            now = self._now()
            self._expire_locked(now)
            session = self._items.get(entity_id)
            if session is None:
                session = self._create_locked(entity_id, tier, now)
            session.tier = tier
            session.touch(now)
            self._items.move_to_end(entity_id)
            return session

    def snapshot(self, entity_id: str) -> dict | None:
        """返回不含记忆正文的会话元信息；不存在时返回 None。"""
        with self._lock:
            now = self._now()
            self._expire_locked(now)
            session = self._items.get(entity_id)
            if session is None:
                return None
            session.touch(now)
            self._items.move_to_end(entity_id)
            return session.snapshot()

    def ids(self) -> list[str]:
        with self._lock:
            self._expire_locked(self._now())
            return list(self._items.keys())

    def count(self) -> int:
        with self._lock:
            self._expire_locked(self._now())
            return len(self._items)

    def audit(self) -> dict:
        with self._lock:
            return {
                "deletedSessions": self.purged_total,
                "expiredSessions": self.expired_total,
                "evictedSessions": self.evicted_total,
            }

    def clear(self) -> None:
        """测试用：清空所有会话内容。"""
        with self._lock:
            for session in self._items.values():
                session.clear()
            self._items.clear()
