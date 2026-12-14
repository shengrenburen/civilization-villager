package dev.civilization.core.rng;

import java.util.List;

/**
 * SplitMix64 确定性随机流。
 *
 * <p>设计要点：每个村民在出生时用 {@code mix(worldSeed, entityId)} 派生一条**独立的**随机流。
 * 这样「同一个存档 + 同一个村民」在重放时得到完全相同的性格、意识形态漂移与死亡判定，
 * 而村民之间互不干扰——不会因为服务器上多出生了一个婴儿，就把别人的寿命改掉。
 *
 * <p>这不是线程安全的；每个上下文独占一条流，只在服务器线程（或该上下文的持有线程）上使用。
 */
public final class DeterministicRandom {

    private long state;

    public DeterministicRandom(long seed) {
        this.state = seed;
    }

    /** 由两个 long 派生稳定的种子（世界种子 + UUID 的高低位等）。 */
    public static long mix(long a, long b) {
        return mix64(a * 0x9E3779B97F4A7C15L ^ mix64(b));
    }

    /** 由字符串（通常是 UUID）派生种子，保证跨进程一致（Java 与 Python 侧可用同一算法复现）。 */
    public static long fromString(String s) {
        long h = 1125899906842597L;
        for (int i = 0; i < s.length(); i++) {
            h = 31 * h + s.charAt(i);
        }
        return mix64(h);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    public long nextLong() {
        state += 0x9E3779B97F4A7C15L;
        return mix64(state);
    }

    /** [0, 1) 均匀分布。 */
    public double nextDouble() {
        return (nextLong() >>> 11) * 0x1.0p-53;
    }

    public double range(double min, double max) {
        return min + (max - min) * nextDouble();
    }

    /** [0, bound) 均匀整数；bound 必须为正。 */
    public int nextInt(int bound) {
        if (bound <= 0) {
            throw new IllegalArgumentException("bound must be positive: " + bound);
        }
        return (int) Math.floorMod(nextLong(), (long) bound);
    }

    /** 以概率 p 返回 true（p<=0 恒 false，p>=1 恒 true）。 */
    public boolean chance(double p) {
        if (p <= 0.0) {
            return false;
        }
        if (p >= 1.0) {
            return true;
        }
        return nextDouble() < p;
    }

    public <T> T pick(List<T> list) {
        if (list == null || list.isEmpty()) {
            return null;
        }
        return list.get(nextInt(list.size()));
    }

    /** 均值 0、标准差 sd 的正态分布（Box–Muller）。用于性格与意识形态的对称扰动。 */
    public double gaussian(double sd) {
        double u1 = Math.max(nextDouble(), 1e-12);
        double u2 = nextDouble();
        double z = Math.sqrt(-2.0 * Math.log(u1)) * Math.cos(2.0 * Math.PI * u2);
        return z * sd;
    }

    public double gaussian() {
        return gaussian(1.0);
    }
}
