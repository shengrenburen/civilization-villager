package dev.civilization.core.social;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 信任表：整个社会层的唯一原始数据。它的边界必须被钉死。
 */
class TrustTableTest {

    @Test
    @DisplayName("默认信任为 0（陌生人）")
    void defaultZero() {
        TrustTable table = new TrustTable();
        assertEquals(0.0, table.get(UUID.randomUUID()), 1e-12);
    }

    @Test
    @DisplayName("信任值钳制在 [-1,1]")
    void clamped() {
        TrustTable table = new TrustTable();
        UUID other = UUID.randomUUID();
        table.adjust(other, 5.0);
        assertEquals(1.0, table.get(other), 1e-12);
        table.adjust(other, -10.0);
        assertEquals(-1.0, table.get(other), 1e-12);
    }

    @Test
    @DisplayName("衰减让关系变淡，趋近 0 的条目被清除")
    void decayRemovesWeakTies() {
        TrustTable table = new TrustTable();
        UUID weak = UUID.randomUUID();
        UUID strong = UUID.randomUUID();
        table.adjust(weak, 0.05);
        table.adjust(strong, 0.9);
        for (int i = 0; i < 100; i++) {
            table.decayAll(0.9);
        }
        assertEquals(0.0, table.get(weak), 1e-12);
        assertTrue(table.get(strong) < 0.9, "强关系也会衰减");
        assertTrue(table.size() <= 1, "弱关系应已被删除：" + table.size());
    }

    @Test
    @DisplayName("认识的人有上限：超出后忘掉最弱的")
    void entryLimit() {
        TrustTable table = new TrustTable(5);
        for (int i = 0; i < 20; i++) {
            table.adjust(UUID.randomUUID(), 0.1 + i * 0.01);
        }
        assertEquals(5, table.size());
    }

    @Test
    @DisplayName("strongestAlly 只返回达到阈值的最大信任者")
    void strongestAlly() {
        TrustTable table = new TrustTable();
        UUID friend = UUID.randomUUID();
        UUID acquaintance = UUID.randomUUID();
        table.adjust(friend, 0.8);
        table.adjust(acquaintance, 0.2);
        assertEquals(friend, table.strongestAlly(0.5).orElseThrow());
        assertTrue(table.strongestAlly(0.95).isEmpty());
    }

    @Test
    @DisplayName("快照是副本，改快照不影响原表")
    void snapshotIsCopy() {
        TrustTable table = new TrustTable();
        UUID other = UUID.randomUUID();
        table.adjust(other, 0.5);
        var snapshot = table.snapshot();
        snapshot.clear();
        assertEquals(0.5, table.get(other), 1e-12);
    }
}
