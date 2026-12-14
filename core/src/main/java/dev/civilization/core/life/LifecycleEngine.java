package dev.civilization.core.life;

import dev.civilization.core.context.VillagerContext;

/**
 * 每日生命周期推进：年龄 +1、意识形态漂移、信任衰减、情绪回归、死亡判定。
 *
 * <p>刻意不做的事：不碰 Minecraft、不发事件、不写存档。它只返回一个结论，
 * 由 {@code LifecycleTicker} 决定怎么把它变成世界里的事（杀实体、发消息、触发继任）。
 * 这条边界让"人口动力学"可以脱离游戏跑几千天的蒙特卡洛测试。
 */
public final class LifecycleEngine {

    /** 意识形态的每日基础漂移概率（参照 Villager Ideology 的 8%/日 起点）。 */
    public static final double BASE_IDEOLOGY_DRIFT = 0.08;
    /** 信任的每日衰减系数。没有共同经历的熟人关系每天淡 0.5%。 */
    public static final double TRUST_DECAY = 0.995;
    /** 情绪每日向中性回归的速度。 */
    public static final double MOOD_REGRESSION = 0.03;

    /** 一天推进的结论。 */
    public enum Outcome {
        /** 还活着，什么都没变。 */
        ALIVE,
        /** 还活着，但跨了一个生命阶段。 */
        STAGE_CHANGED,
        /** 自然死亡。 */
        DIED_NATURAL
    }

    public record DayResult(Outcome outcome, LifeStage stage, int ageDays, double deathChance) {
        public boolean died() {
            return outcome == Outcome.DIED_NATURAL;
        }
    }

    private LifecycleEngine() {
    }

    /**
     * 推进一天。
     *
     * @param gameDay 当前游戏日（写记忆用）
     * @param env     村庄环境快照（决定寿命惩罚/生育等，当前只影响记录与未来扩展）
     */
    public static DayResult advanceDay(VillagerContext ctx, VillageEnvironment env, int gameDay) {
        if (ctx.isDestroyed()) {
            return new DayResult(Outcome.ALIVE, ctx.stage(), ctx.ageDays(), 0.0);
        }

        boolean stageChanged = ctx.advanceAge();
        if (stageChanged) {
            ctx.memory().rememberWithImportance(gameDay, "我" + ctx.stage().zhLabel() + "了", 0.7);
        }

        // 意识形态漂移：概率由人格调制，方向是人格偏置 + 噪声——统计上可预期，个体上不可预测
        ctx.ideology().driftDaily(ctx.personality(), BASE_IDEOLOGY_DRIFT, ctx.rng());

        // 关系自然变淡
        ctx.trust().decayAll(TRUST_DECAY);

        // 情绪向中性回归
        double mood = ctx.mood();
        ctx.setMood(mood + (0.5 - mood) * MOOD_REGRESSION);

        // 老年记忆衰退：每过 10 日忘掉一条最不重要的（MemoryStream 内部淘汰已实现，这里只做提示）
        double chance = LifespanModel.naturalDeathChance(ctx.ageDays());
        if (chance > 0 && ctx.rng().chance(chance)) {
            return new DayResult(Outcome.DIED_NATURAL, ctx.stage(), ctx.ageDays(), chance);
        }

        Outcome outcome = stageChanged ? Outcome.STAGE_CHANGED : Outcome.ALIVE;
        return new DayResult(outcome, ctx.stage(), ctx.ageDays(), chance);
    }
}
