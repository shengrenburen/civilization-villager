package dev.civilization.core.personality;

import dev.civilization.core.rng.DeterministicRandom;

/**
 * 性格的生成与一生漂移规则。全部是纯函数式的静态方法，方便单测与复现。
 *
 * <p>三条设计原则：
 * <ol>
 *   <li><b>遗传是基线不是宿命</b>：父母均值只占一部分，噪声与时代精神共同决定；</li>
 *   <li><b>漂移有预算</b>：{@link #applyLifeEvent} 一生每维最多改 ±0.3，防止"越老越极端"；</li>
 *   <li><b>回归均值</b>：每代有 10% 概率把某一维往 0 拉 0.1，避免连续十代同类领袖的宿命论。</li>
 * </ol>
 */
public final class PersonalityFactory {

    /** 出生时的遗传扰动幅度（±）。 */
    public static final double GENETIC_NOISE = 0.3;
    /** 出生时环境（村庄时代精神）偏置权重。 */
    public static final double ZEITGEIST_WEIGHT = 0.15;
    /** 出生时的纯随机噪声幅度（±）。 */
    public static final double BIRTH_NOISE = 0.2;
    /** 每代回归均值的触发概率与步长。 */
    public static final double MEAN_REVERSION_CHANCE = 0.10;
    public static final double MEAN_REVERSION_STEP = 0.10;

    private PersonalityFactory() {
    }

    /**
     * 出生时生成性格：父母中点 → 遗传扰动 → 时代精神偏置 → 随机噪声 → 钳制。
     *
     * @param father    父亲性格（父母未知时传 null）
     * @param mother    母亲性格（父母未知时传 null）
     * @param zeitgeist 村庄时代精神（可为全 0 向量）
     */
    public static PersonalityVector birth(PersonalityVector father, PersonalityVector mother,
                                         PersonalityVector zeitgeist, DeterministicRandom rng) {
        PersonalityVector base;
        if (father != null && mother != null) {
            base = PersonalityVector.mid(father, mother);
        } else if (father != null || mother != null) {
            base = PersonalityVector.copyOf(father != null ? father : mother);
        } else {
            base = PersonalityVector.zeros();
        }

        base.addNoise(rng, GENETIC_NOISE);

        if (zeitgeist != null) {
            for (PersonalityVector.Trait t : PersonalityVector.Trait.values()) {
                base.add(t, zeitgeist.get(t) * ZEITGEIST_WEIGHT);
            }
        }

        base.addNoise(rng, BIRTH_NOISE);
        base.clamp();
        return base;
    }

    /**
     * 代际回归均值：每维独立以 10% 概率向 0 靠近 0.1。
     * 这是对"性格决定论滑坡"的唯一结构性解药——它保证极端家族不会永久统治。
     */
    public static void applyMeanReversion(PersonalityVector p, DeterministicRandom rng) {
        for (PersonalityVector.Trait t : PersonalityVector.Trait.values()) {
            if (rng.chance(MEAN_REVERSION_CHANCE)) {
                double v = p.get(t);
                p.set(t, v > 0 ? Math.max(0.0, v - MEAN_REVERSION_STEP) : Math.min(0.0, v + MEAN_REVERSION_STEP));
            }
        }
    }

    /**
     * 重大生活事件造成的性格扰动。
     *
     * @param delta    逐维增量（顺序同 {@link PersonalityVector.Trait}）
     * @param budget   该村民已消耗的漂移额度（调用方持有，用于跨事件累计）
     * @param maxTotal 单维一生上限，通常传 {@link PersonalityVector#MAX_LIFETIME_DRIFT}
     * @return 实际应用的增量（可能因额度用尽而小于 delta）
     */
    public static double[] applyLifeEvent(PersonalityVector p, double[] delta, double[] budget, double maxTotal) {
        double[] applied = new double[PersonalityVector.COUNT];
        for (int i = 0; i < PersonalityVector.COUNT; i++) {
            double remainingPositive = maxTotal - budget[i];
            double remainingNegative = maxTotal + budget[i];
            double d = delta[i];
            double actual = d >= 0 ? Math.min(d, Math.max(0, remainingPositive))
                    : Math.max(d, -Math.max(0, remainingNegative));
            if (actual != 0) {
                PersonalityVector.Trait t = PersonalityVector.Trait.values()[i];
                p.add(t, actual);
                budget[i] += actual;
                applied[i] = actual;
            }
        }
        return applied;
    }

    /** 孤儿创伤后的抚养质量。同一创伤，方向由环境决定。 */
    public enum FosterQuality {
        HIGH(0.1, 0.0, 0.2),
        ADEQUATE(0.0, 0.0, 0.1),
        LOW(-0.3, 0.0, 0.2);

        private final double agreeablenessPerTrauma;
        private final double extraversionDelta;
        private final double conscientiousnessDelta;

        FosterQuality(double agreeablenessPerTrauma, double extraversionDelta, double conscientiousnessDelta) {
            this.agreeablenessPerTrauma = agreeablenessPerTrauma;
            this.extraversionDelta = extraversionDelta;
            this.conscientiousnessDelta = conscientiousnessDelta;
        }

        public double agreeablenessPerTrauma() {
            return agreeablenessPerTrauma;
        }

        public double extraversionDelta() {
            return extraversionDelta;
        }

        public double conscientiousnessDelta() {
            return conscientiousnessDelta;
        }
    }

    /**
     * 孤儿创伤写入人格：神经质必然上升；宜人性方向由抚养质量决定；尽责性小幅上升（被迫早熟）。
     *
     * <p>"温暖环境→坚韧领袖 / 冷漠环境→反社会者" 就发生在这三行里，不需要额外的分支脚本。
     */
    public static void applyOrphanTrauma(PersonalityVector p, double trauma, FosterQuality quality,
                                         double[] budget, double maxTotal) {
        double[] delta = new double[PersonalityVector.COUNT];
        delta[PersonalityVector.Trait.NEUROTICISM.ordinal()] = Math.max(0, Math.min(1, trauma)) * 0.4;
        delta[PersonalityVector.Trait.AGREEABLENESS.ordinal()] = quality.agreeablenessPerTrauma() * Math.max(0, trauma);
        delta[PersonalityVector.Trait.CONSCIENTIOUSNESS.ordinal()] = quality.conscientiousnessDelta();
        delta[PersonalityVector.Trait.EXTRAVERSION.ordinal()] = quality.extraversionDelta();
        applyLifeEvent(p, delta, budget, maxTotal);
    }

    /**
     * 代际创伤传递：父母是孤儿 → 子代神经质 +0.1、尽责性 +0.05。
     * 连续三代和平后基本消失（由调用方按"和平世代数"线性减半实现，不在这里写死）。
     *
     * @param dilution 0 = 父母就是孤儿本人，1 = 已隔三代，可线性衰减
     */
    public static void applyIntergenerationalTrauma(PersonalityVector child, boolean fatherOrphan,
                                                    boolean motherOrphan, double dilution,
                                                    double[] budget, double maxTotal) {
        if (!fatherOrphan && !motherOrphan) {
            return;
        }
        double scale = Math.max(0.0, 1.0 - Math.max(0, Math.min(1, dilution)));
        if (scale <= 0) {
            return;
        }
        double[] delta = new double[PersonalityVector.COUNT];
        delta[PersonalityVector.Trait.NEUROTICISM.ordinal()] = 0.1 * scale;
        delta[PersonalityVector.Trait.CONSCIENTIOUSNESS.ordinal()] = 0.05 * scale;
        applyLifeEvent(child, delta, budget, maxTotal);
    }
}
