package dev.civilization.core.social;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 有向信任表：A 对 B 的信任值，范围 [-1, 1]，默认 0（陌生人）。
 *
 * <p>这是整个社会层的**唯一原始数据**。归属、联盟、选举、贸易都从这张表推出来，
 * 没有独立的"分配函数"。改这一张表的行为，等于改了整个世界的历史。
 *
 * <p>表有上限（{@code maxEntries}）：人认识的人有限，超出后最弱的信任被遗忘。
 * 这条限制同时是性能护栏和"熟人社会"的建模。
 */
public final class TrustTable {

    public static final int DEFAULT_MAX_ENTRIES = 64;

    private final Map<UUID, Double> trusts = new HashMap<>();
    private final int maxEntries;

    public TrustTable() {
        this(DEFAULT_MAX_ENTRIES);
    }

    public TrustTable(int maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be >= 1");
        }
        this.maxEntries = maxEntries;
    }

    public double get(UUID other) {
        Double v = trusts.get(other);
        return v == null ? 0.0 : v;
    }

    /** 增减信任并钳制；值趋近 0 的条目会被顺手删除，避免表被噪声填满。 */
    public void adjust(UUID other, double delta) {
        double next = clamp(get(other) + delta);
        if (Math.abs(next) < 0.01) {
            trusts.remove(other);
            return;
        }
        if (!trusts.containsKey(other) && trusts.size() >= maxEntries) {
            evictWeakest();
        }
        trusts.put(other, next);
    }

    public void set(UUID other, double value) {
        adjust(other, value - get(other));
    }

    /** 全局衰减：每天朝 0 靠近一点点。没有共同经历的关系会自然变淡。 */
    public void decayAll(double factor) {
        double f = Math.max(0.0, Math.min(1.0, factor));
        trusts.entrySet().removeIf(e -> {
            double next = e.getValue() * f;
            e.setValue(next);
            return Math.abs(next) < 0.01;
        });
    }

    private void evictWeakest() {
        Optional<Map.Entry<UUID, Double>> weakest = trusts.entrySet().stream()
                .min(Map.Entry.comparingByValue((a, b) -> Double.compare(Math.abs(a), Math.abs(b))));
        weakest.ifPresent(e -> trusts.remove(e.getKey()));
    }

    public Optional<UUID> strongestAlly(double minTrust) {
        return trusts.entrySet().stream()
                .filter(e -> e.getValue() >= minTrust)
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey);
    }

    public int size() {
        return trusts.size();
    }

    public Map<UUID, Double> snapshot() {
        return new HashMap<>(trusts);
    }

    /** 死亡/离开时清空，防止死人继续"影响"活人的信任计算。 */
    public void clear() {
        trusts.clear();
    }

    private static double clamp(double v) {
        return Math.max(-1.0, Math.min(1.0, v));
    }
}
