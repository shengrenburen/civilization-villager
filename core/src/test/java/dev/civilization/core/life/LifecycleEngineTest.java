package dev.civilization.core.life;

import dev.civilization.core.context.VillagerContext;
import dev.civilization.core.personality.IdeologyVector;
import dev.civilization.core.personality.PersonalityVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 每日推进的闭环：老化、跨阶段、自然死亡、以及对已销毁上下文的免疫力。
 */
class LifecycleEngineTest {

    private static VillagerContext adult(int age, int lifespan, long seed) {
        VillagerContext ctx = VillagerContext.create(UUID.randomUUID(), "测试村民", seed, 0,
                PersonalityVector.zeros(), new IdeologyVector(), lifespan, null, null);
        ctx.setAgeDays(age);
        return ctx;
    }

    @Test
    @DisplayName("跨阶段：55 岁成人第二天变成老年")
    void stageTransition() {
        VillagerContext ctx = adult(55, 90, 1);
        LifecycleEngine.DayResult result = LifecycleEngine.advanceDay(ctx, VillageEnvironment.idle(), 1);
        assertEquals(56, ctx.ageDays());
        assertEquals(LifeStage.ELDER, ctx.stage());
        assertEquals(LifecycleEngine.Outcome.STAGE_CHANGED, result.outcome());
    }

    @Test
    @DisplayName("跨阶段会写入一条记忆")
    void stageTransitionIsRemembered() {
        VillagerContext ctx = adult(20, 90, 2);
        LifecycleEngine.advanceDay(ctx, VillageEnvironment.idle(), 5);
        assertTrue(ctx.memory().size() > 0, "跨阶段应留下记忆");
    }

    @Test
    @DisplayName("高龄村民在有限天数内必然自然死亡")
    void oldVillagerDiesEventually() {
        VillagerContext ctx = adult(90, 95, 3);
        boolean died = false;
        for (int day = 0; day < 60 && !died; day++) {
            died = LifecycleEngine.advanceDay(ctx, VillageEnvironment.idle(), day).died();
        }
        assertTrue(died, "90 岁村民 60 天内应死亡");
    }

    @Test
    @DisplayName("年轻村民不会在短期内自然死亡")
    void youngVillagerSurvives() {
        VillagerContext ctx = adult(25, 80, 4);
        for (int day = 0; day < 30; day++) {
            assertFalse(LifecycleEngine.advanceDay(ctx, VillageEnvironment.idle(), day).died());
        }
    }

    @Test
    @DisplayName("已销毁的上下文不再推进（防诈尸）")
    void destroyedContextIsInert() {
        VillagerContext ctx = adult(30, 80, 5);
        ctx.destroy();
        int ageBefore = ctx.ageDays();
        LifecycleEngine.DayResult result = LifecycleEngine.advanceDay(ctx, VillageEnvironment.idle(), 1);
        assertEquals(ageBefore, ctx.ageDays(), "已销毁的上下文不应再老化");
        assertEquals(LifecycleEngine.Outcome.ALIVE, result.outcome());
        assertFalse(result.died());
    }

    @Test
    @DisplayName("意识形态漂移长期有界，且不会全员收敛到同一点")
    void ideologyDriftStaysBoundedAndDiverse() {
        VillagerContext[] ctxs = new VillagerContext[50];
        for (int i = 0; i < ctxs.length; i++) {
            ctxs[i] = adult(30, 200, 1000 + i);
        }
        for (int day = 0; day < 200; day++) {
            for (VillagerContext ctx : ctxs) {
                LifecycleEngine.advanceDay(ctx, VillageEnvironment.idle(), day);
            }
        }
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        for (VillagerContext ctx : ctxs) {
            double v = ctx.ideology().socialAxis();
            assertTrue(v >= -1 && v <= 1, "越界：" + v);
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        assertTrue(max - min > 0.05, "50 人 200 天后不应收敛成同一个立场（极差 " + (max - min) + "）");
    }
}
