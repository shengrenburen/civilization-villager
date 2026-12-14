package dev.civilization.core.life;

import dev.civilization.core.context.ContextRegistry;
import dev.civilization.core.context.VillagerContext;
import dev.civilization.core.personality.IdeologyVector;
import dev.civilization.core.personality.PersonalityVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 人口动力学蒙特卡洛。这是"死亡驱动社会演化"的定量证据，也是性能冒烟测试。
 *
 * <p>断言的是**统计性质**而非逐个个体：寿命分布、老年死亡集中度、以及"没有不死者"。
 */
class PopulationSimulationTest {

    private static VillagerContext spawn(int index) {
        long seed = 10_000L + index;
        VillagerContext ctx = VillagerContext.create(UUID.randomUUID(), "P" + index, seed, 0,
                PersonalityVector.zeros(), new IdeologyVector(),
                LifespanModel.generateBaseLifespan(70, 72, index % 5 == 0, index % 3 == 0,
                        new dev.civilization.core.rng.DeterministicRandom(seed)),
                null, null);
        ctx.setAgeDays(21);
        return ctx;
    }

    @Test
    @DisplayName("500 名成年村民：寿命分布合理，且没有不死者")
    void everyoneDiesWithinLifetime() {
        int n = 500;
        ContextRegistry registry = new ContextRegistry(n + 10);
        List<VillagerContext> villagers = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            VillagerContext ctx = spawn(i);
            villagers.add(ctx);
            registry.register(ctx);
        }

        List<Integer> deathAges = new ArrayList<>();
        int maxDays = 130;
        for (int day = 1; day <= maxDays; day++) {
            for (VillagerContext ctx : villagers) {
                if (ctx.isDestroyed()) {
                    continue;
                }
                LifecycleEngine.DayResult result = LifecycleEngine.advanceDay(ctx, VillageEnvironment.idle(), day);
                if (result.died()) {
                    deathAges.add(ctx.ageDays());
                    registry.destroy(ctx.id(), "death");
                }
            }
        }

        assertEquals(n, deathAges.size(), "130 天内所有村民都应死亡（无不死者）");
        double mean = deathAges.stream().mapToInt(Integer::intValue).average().orElse(0);
        assertTrue(mean > 55 && mean < 95, "平均死亡年龄应在 55–95 之间，实际 " + mean);

        long under55 = deathAges.stream().filter(a -> a < 55).count();
        assertTrue(under55 < n * 0.15, "55 岁前死亡应为少数，实际 " + under55 + "/" + n);

        long elder = deathAges.stream().filter(a -> a >= 56).count();
        assertTrue(elder > n * 0.6, "多数人应活到老年，实际 " + elder + "/" + n);
    }

    @Test
    @DisplayName("随机流互相独立：一个村民的命运不影响另一个")
    void randomnessIsPerVillager() {
        VillagerContext a = VillagerContext.create(UUID.fromString("00000000-0000-0000-0000-00000000000a"),
                "A", 12345, 0, PersonalityVector.zeros(), new IdeologyVector(), 70, null, null);
        VillagerContext b = VillagerContext.create(UUID.fromString("00000000-0000-0000-0000-00000000000b"),
                "B", 12345, 0, PersonalityVector.zeros(), new IdeologyVector(), 70, null, null);
        a.setAgeDays(60);
        b.setAgeDays(60);

        // 各自推进 40 天，比较序列是否不同（相同种子 + 相同 UUID 才会相同）
        List<Double> seqA = new ArrayList<>();
        List<Double> seqB = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            seqA.add(a.ideology().socialAxis());
            seqB.add(b.ideology().socialAxis());
            LifecycleEngine.advanceDay(a, VillageEnvironment.idle(), i);
            LifecycleEngine.advanceDay(b, VillageEnvironment.idle(), i);
        }
        assertTrue(!seqA.equals(seqB), "不同 UUID 应产生不同的漂移轨迹");
    }

    @Test
    @DisplayName("性能：1000 名村民推进 100 天的开销应远低于一个 tick 的预算（冒烟）")
    void advancePerformanceSmoke() {
        int n = 1000;
        List<VillagerContext> villagers = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            villagers.add(spawn(i));
        }
        long start = System.nanoTime();
        for (int day = 1; day <= 100; day++) {
            for (VillagerContext ctx : villagers) {
                if (!ctx.isDestroyed()) {
                    LifecycleEngine.advanceDay(ctx, VillageEnvironment.idle(), day);
                }
            }
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        // 1000 人 × 100 天 = 10 万次推进。属于"每游戏日一次"的开销，不是每 tick。
        assertTrue(elapsedMs < 5_000, "10 万次日推进耗时过长：" + elapsedMs + "ms");
        System.out.println("[perf] 1000 villagers x 100 game days = " + elapsedMs + " ms");
    }
}
