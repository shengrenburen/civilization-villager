package dev.civilization.core.personality;

import dev.civilization.core.rng.DeterministicRandom;

/**
 * 三维意识形态向量，每维 [-1, 1]。
 *
 * <ul>
 *   <li>{@code economicAxis}：-1 = 集体/公有，+1 = 自由/私有</li>
 *   <li>{@code socialAxis}：-1 = 保守/传统，+1 = 进步/开放</li>
 *   <li>{@code militaryAxis}：-1 = 和平/孤立，+1 = 强硬/扩张</li>
 * </ul>
 *
 * <p>关键取舍：向量更新是**确定性数学**，模型不参与。模型只在需要"说话"时被调用（宣言、演讲、说服文本），
 * 且那些文本被规定为表现层，绝不回流成选票或决议。否则一次幻觉就能改写政治。
 */
public final class IdeologyVector {

    private double economicAxis;
    private double socialAxis;
    private double militaryAxis;

    public IdeologyVector() {
    }

    public IdeologyVector(double economicAxis, double socialAxis, double militaryAxis) {
        this.economicAxis = clamp(economicAxis);
        this.socialAxis = clamp(socialAxis);
        this.militaryAxis = clamp(militaryAxis);
    }

    public static IdeologyVector copyOf(IdeologyVector other) {
        return new IdeologyVector(other.economicAxis, other.socialAxis, other.militaryAxis);
    }

    public double economicAxis() {
        return economicAxis;
    }

    public double socialAxis() {
        return socialAxis;
    }

    public double militaryAxis() {
        return militaryAxis;
    }

    public void add(double dEconomic, double dSocial, double dMilitary) {
        economicAxis = clamp(economicAxis + dEconomic);
        socialAxis = clamp(socialAxis + dSocial);
        militaryAxis = clamp(militaryAxis + dMilitary);
    }

    public void clamp() {
        economicAxis = clamp(economicAxis);
        socialAxis = clamp(socialAxis);
        militaryAxis = clamp(militaryAxis);
    }

    /**
     * 余弦相似度，范围 [-1, 1]；1 = 立场完全一致，-1 = 完全对立，0 = 正交（互不关心）。
     * 用于选举的 ideologyMatch 与群体归属的价值距离。
     */
    public double cosineSimilarity(IdeologyVector other) {
        double dot = economicAxis * other.economicAxis
                + socialAxis * other.socialAxis
                + militaryAxis * other.militaryAxis;
        double na = Math.sqrt(economicAxis * economicAxis + socialAxis * socialAxis + militaryAxis * militaryAxis);
        double nb = Math.sqrt(other.economicAxis * other.economicAxis
                + other.socialAxis * other.socialAxis
                + other.militaryAxis * other.militaryAxis);
        if (na < 1e-9 || nb < 1e-9) {
            // 双方都接近原点（政治冷感）时视作中性，而不是 NaN / 0
            return 0.0;
        }
        return dot / (na * nb);
    }

    /** 余弦距离 = 1 - 相似度，范围 [0, 2]，越小越近。 */
    public double cosineDistance(IdeologyVector other) {
        return 1.0 - cosineSimilarity(other);
    }

    /**
     * 每日漂移。不是必然发生：先按开放性与基础概率决定"今天是否动了一下"，
     * 再按人格给每个轴一个偏置方向，叠加上下 0.1 的对称噪声。
     *
     * <p>结果在统计上倾向明显、个体上不可预测——这正是"有倾向但非决定论"的实现方式。
     */
    public void driftDaily(PersonalityVector p, double baseChance, DeterministicRandom rng) {
        double driftChance = baseChance * (1.0 + p.openness() * 0.5);
        if (!rng.chance(driftChance)) {
            return;
        }
        double economicBias = p.agreeableness() * 0.3;    // 宜人 → 偏集体
        double socialBias = p.openness() * 0.4;           // 开放 → 偏进步
        double militaryBias = -p.agreeableness() * 0.3;   // 宜人低 → 偏强硬
        add(
                economicBias * rng.range(0.1, 0.3) + rng.range(-0.1, 0.1),
                socialBias * rng.range(0.1, 0.3) + rng.range(-0.1, 0.1),
                militaryBias * rng.range(0.1, 0.3) + rng.range(-0.1, 0.1));
    }

    /** 与信任对象互动后的小幅靠近/远离：trust>0 靠近，trust<0 远离。 */
    public void interactToward(IdeologyVector other, double trust, double rate) {
        double effective = Math.max(-1.0, Math.min(1.0, trust)) * rate;
        add((other.economicAxis - economicAxis) * effective,
                (other.socialAxis - socialAxis) * effective,
                (other.militaryAxis - militaryAxis) * effective);
    }

    /** 出生继承：父母中点 + 时代精神偏置 + 噪声。意识形态不直接复制，只受"家庭环境偏置"。 */
    public static IdeologyVector birth(IdeologyVector father, IdeologyVector mother, IdeologyVector zeitgeist,
                                       DeterministicRandom rng) {
        double e = (father.economicAxis + mother.economicAxis) * 0.5 * 0.55 + zeitgeist.economicAxis * 0.15
                + rng.gaussian(0.18);
        double s = (father.socialAxis + mother.socialAxis) * 0.5 * 0.55 + zeitgeist.socialAxis * 0.15
                + rng.gaussian(0.18);
        double m = (father.militaryAxis + mother.militaryAxis) * 0.5 * 0.55 + zeitgeist.militaryAxis * 0.15
                + rng.gaussian(0.18);
        return new IdeologyVector(e, s, m);
    }

    private static double clamp(double v) {
        if (Double.isNaN(v)) {
            return 0.0;
        }
        return Math.max(-1.0, Math.min(1.0, v));
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.ROOT, "I[econ=%+.2f soc=%+.2f mil=%+.2f]",
                economicAxis, socialAxis, militaryAxis);
    }
}
