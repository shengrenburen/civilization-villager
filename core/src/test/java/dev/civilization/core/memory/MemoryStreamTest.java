package dev.civilization.core.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 有界记忆流：遗忘是特性，不是 bug。
 */
class MemoryStreamTest {

    @Test
    @DisplayName("容量上限被强制：超出后淘汰而不是无限增长")
    void capacityEnforced() {
        MemoryStream stream = new MemoryStream(10);
        for (int i = 0; i < 100; i++) {
            stream.remember(i, "第" + i + "件事");
        }
        assertEquals(10, stream.size());
        assertEquals(10, stream.all().size());
    }

    @Test
    @DisplayName("淘汰优先丢掉最不重要的，保留高重要度记忆")
    void evictsLeastImportant() {
        MemoryStream stream = new MemoryStream(3);
        stream.rememberWithImportance(1, "今天吃了个苹果", 0.1);
        stream.rememberWithImportance(2, "目睹了一场屠杀", 1.0);
        stream.rememberWithImportance(3, "见到了新邻居", 0.2);
        stream.rememberWithImportance(4, "无所事事的一天", 0.05);

        List<String> kept = stream.all().stream().map(MemoryEntry::text).toList();
        assertTrue(kept.contains("目睹了一场屠杀"), "重要记忆必须保留：" + kept);
        assertFalse(kept.contains("无所事事的一天"), "最不重要的应先被遗忘：" + kept);
    }

    @Test
    @DisplayName("salient 返回重要 + 近期混合，且按时间正序")
    void salientIsOrdered() {
        MemoryStream stream = new MemoryStream(10);
        stream.rememberWithImportance(1, "很久以前的小事", 0.3);
        stream.rememberWithImportance(5, "关键事件", 0.95);
        stream.rememberWithImportance(9, "昨天的小事", 0.3);

        List<MemoryEntry> salient = stream.salient(2);
        assertEquals(2, salient.size());
        assertTrue(salient.get(0).gameDay() <= salient.get(1).gameDay(), "输出必须按时间正序");
        assertTrue(salient.stream().anyMatch(e -> e.text().equals("关键事件")));
    }

    @Test
    @DisplayName("记忆文本被截断到 120 字，避免撑爆小模型上下文")
    void textTruncated() {
        MemoryStream stream = new MemoryStream(4);
        stream.remember(1, "啊".repeat(500));
        assertTrue(stream.all().get(0).text().length() <= 120);
    }

    @Test
    @DisplayName("clear 之后彻底为空（死亡即焚）")
    void clearEmpties() {
        MemoryStream stream = new MemoryStream(4);
        stream.remember(1, "甲");
        stream.remember(2, "乙");
        stream.clear();
        assertEquals(0, stream.size());
        assertTrue(stream.isEmpty());
    }

    @Test
    @DisplayName("render 输出紧凑格式，适合塞进 prompt")
    void renderFormat() {
        MemoryEntry entry = new MemoryEntry(42, "修好了东墙", 0.5);
        assertEquals("d42: 修好了东墙", entry.render());
    }
}
