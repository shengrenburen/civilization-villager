package dev.civilization.core.memory;

import java.util.Locale;

/**
 * 一条简短记忆。刻意设计得很小：14M 级模型的 256 token 窗口装不下长文本，
 * 所以记忆必须是"一行一句话"，且带重要度用于筛选。
 *
 * <p>记忆**不持久化**。村民死亡时整条流被丢弃——这正是"死亡是社会演化核心驱动力"的技术前提：
 * 知识无法被完整继承，新一代必须重新学习。
 */
public record MemoryEntry(int gameDay, String text, double importance) {

    public MemoryEntry {
        if (text == null) {
            text = "";
        }
        if (text.length() > 120) {
            text = text.substring(0, 117) + "...";
        }
        importance = Math.max(0.0, Math.min(1.0, importance));
    }

    /** 给模型看的紧凑形式：{@code d42: 和 Mira 一起修好了东墙}。 */
    public String render() {
        return String.format(Locale.ROOT, "d%d: %s", gameDay, text);
    }
}
