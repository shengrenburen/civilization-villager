package dev.civilization.core.life;

import dev.civilization.core.rng.DeterministicRandom;

/**
 * 寿命与生死概率模型。所有函数都是纯函数（随机性由调用方注入），可在测试里精确断言。
 *
 * <p>单位统一为**游戏日**。一局游戏里成年村民的基础寿命落在 55–90 日，
 * 换算成现实时间约 18–30 小时——足够让玩家认识这个角色，也足够短到权力一定会轮替。
 */
public final class LifespanModel {

    /** 寿命下限/上限（游戏日）。下限保证"刚成年就死"不会成为常态，上限防止人瑞霸权。 */
    public static final int MIN_LIFESPAN = 55;
    public static final int MAX_LIFESPAN = 90;
    /** 战乱环境的寿命惩罚 / 繁荣环境的加成。 */
    public static final int WAR_PENALTY = 8;
    public static final int PROSPERITY_BONUS = 8;
    /** 自然死亡概率开始上升的年龄。 */
    public static final int MORTALITY_ONSET_AGE = 55;
    /** 任何年龄的每日基础死亡风险。 */
    public static final double BASELINE_DAILY_DEATH = 0.001;

    private LifespanModel() {
    }

    /** 出生时的基础寿命：遗传中点 + 环境 + 个体随机，钳制到 [55, 90]。 */
    public static int generateBaseLifespan(int fatherLifespan, int motherLifespan,
                                           boolean warTorn, boolean prosperous, DeterministicRandom rng) {
        int genetic = Math.floorDiv(fatherLifespan + motherLifespan, 2);
        int environmental = warTorn ? -WAR_PENALTY : prosperous ? PROSPERITY_BONUS : 0;
        int random = rng.nextInt(21) - 10; // [-10, +10]
        return clamp(genetic + environmental + random, MIN_LIFESPAN, MAX_LIFESPAN);
    }

    /**
     * 每日自然死亡概率。
     *
     * <p>以 55 岁为起点按 ((超标年龄)/30)^3.5 加速，锚点：70 岁 ≈ 0.7%/日，80 岁 ≈ 4%/日，
     * 85 岁 ≈ 8%/日，90 岁 ≈ 13%/日。指数用 3.5 而不是 2：平方曲线会让 80 岁只有 1.4%，
     * 老人会活得太久，权力轮替失效；立方以上又会让 70 岁就大批暴毙。
     *
     * <p>注意：原设计方案里写的 {@code ((excess)/10)^2.5 * 0.05} 与它自己标注的锚点
     * （70 岁 0.5%）是矛盾的——那个式子算出来 70 岁是 13.8%/日。此处以锚点为准。
     */
    public static double naturalDeathChance(int ageDays) {
        if (ageDays < MORTALITY_ONSET_AGE) {
            return BASELINE_DAILY_DEATH;
        }
        double excessRatio = (ageDays - MORTALITY_ONSET_AGE) / 30.0;
        return BASELINE_DAILY_DEATH + 0.079 * Math.pow(excessRatio, 3.5);
    }

    /**
     * 每日生育概率：食物² × 安全 × 密度余量。
     *
     * <p>三约束相乘而不是相加，是为了让"食物紧张 + 战争"时生育率**趋近于 0**，
     * 而不是某个下限。人口动力学必须真的会崩，否则战争没有代价。
     */
    public static double birthChance(double foodRatio, boolean atWar, boolean recentDeaths, double populationRatio) {
        double base = 0.03;
        double foodFactor = Math.pow(clamp(foodRatio, 0, 1), 2);
        double safetyFactor = atWar ? 0.3 : (recentDeaths ? 0.6 : 1.0);
        double densityFactor = 1.0 - clamp(populationRatio, 0, 0.8);
        return base * foodFactor * safetyFactor * densityFactor;
    }

    /**
     * 每场战斗的阵亡概率：基础 5% × 护甲 × 技艺 × 年龄。
     * 10 人 × 3 场 ≈ 期望 1.5 人阵亡；连打三场会留下 30% 的成年男性缺口。
     */
    public static double combatDeathChance(int armorLevel, double combatSkill, int ageDays) {
        double base = 0.05;
        double armorFactor = Math.max(0.55, 1.0 - clamp01(armorLevel / 3.0) * 0.45);
        double skillFactor = Math.max(0.6, 1.0 - clamp01(combatSkill) * 0.2);
        double ageFactor = ageDays > 50 ? 1.5 : 1.0;
        return Math.max(0.0, base * armorFactor * skillFactor * ageFactor);
    }

    public static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
