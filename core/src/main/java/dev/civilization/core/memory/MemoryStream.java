package dev.civilization.core.memory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 有界记忆流：固定容量，满了淘汰"重要度最低且最旧"的一条。
 *
 * <p>为什么不是无限列表：一是内存预算（每个村民几百字节），二是**遗忘本身就是设计**——
 * 老人记不住太多事，但记得住最重要的几件。这比"永不忘事"更像人，也更省 token。
 */
public final class MemoryStream {

    public static final int DEFAULT_CAPACITY = 24;

    private final int capacity;
    private final List<MemoryEntry> entries;

    public MemoryStream() {
        this(DEFAULT_CAPACITY);
    }

    public MemoryStream(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1");
        }
        this.capacity = capacity;
        this.entries = new ArrayList<>(capacity);
    }

    public void remember(int gameDay, String text) {
        remember(new MemoryEntry(gameDay, text, 0.5));
    }

    public void rememberWithImportance(int gameDay, String text, double importance) {
        remember(new MemoryEntry(gameDay, text, importance));
    }

    public void remember(MemoryEntry entry) {
        entries.add(entry);
        if (entries.size() > capacity) {
            evictOne();
        }
    }

    /** 淘汰分数最低者；分数 = 重要度 - 0.002 * 年龄（越旧越容易被忘）。同分淘汰最旧。 */
    private void evictOne() {
        int victim = 0;
        double worst = Double.MAX_VALUE;
        int newestDay = entries.stream().mapToInt(MemoryEntry::gameDay).max().orElse(0);
        for (int i = 0; i < entries.size(); i++) {
            MemoryEntry e = entries.get(i);
            double score = e.importance() - 0.002 * Math.max(0, newestDay - e.gameDay());
            if (score < worst) {
                worst = score;
                victim = i;
            }
        }
        entries.remove(victim);
    }

    /** 取最近 n 条（按时间正序）。 */
    public List<MemoryEntry> recent(int n) {
        int from = Math.max(0, entries.size() - n);
        return new ArrayList<>(entries.subList(from, entries.size()));
    }

    /** 取最重要且最新的 n 条（喂给模型用：重要 + 近期混合）。 */
    public List<MemoryEntry> salient(int n) {
        List<MemoryEntry> copy = new ArrayList<>(entries);
        int newestDay = copy.stream().mapToInt(MemoryEntry::gameDay).max().orElse(0);
        copy.sort(Comparator.comparingDouble((MemoryEntry e) ->
                -(e.importance() - 0.002 * Math.max(0, newestDay - e.gameDay()))));
        List<MemoryEntry> out = copy.subList(0, Math.min(n, copy.size()));
        List<MemoryEntry> result = new ArrayList<>(out);
        result.sort(Comparator.comparingInt(MemoryEntry::gameDay));
        return result;
    }

    public int size() {
        return entries.size();
    }

    public int capacity() {
        return capacity;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** 死亡时调用：清空全部记忆引用，避免任何异步回调把死者的记忆带回来。 */
    public void clear() {
        entries.clear();
    }

    public List<MemoryEntry> all() {
        return new ArrayList<>(entries);
    }
}
