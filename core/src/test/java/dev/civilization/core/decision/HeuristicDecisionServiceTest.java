package dev.civilization.core.decision;

import dev.civilization.core.context.ModelTier;
import dev.civilization.core.life.LifeStage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本地确定性策略：没有模型时世界也必须合理运转。
 */
class HeuristicDecisionServiceTest {

    private final HeuristicDecisionService service = new HeuristicDecisionService();

    private static VillagerSnapshot snapshot(double food, double[] personality) {
        return new VillagerSnapshot("测试", LifeStage.ADULT, 30, 70, 0.5,
                personality, new double[]{0, 0, 0},
                Map.of("food", food, "safety", 0.8, "belonging", 0.6), List.of(), Map.of());
    }

    private static DecisionRequest request(VillagerSnapshot s, long seed, String... ids) {
        List<DecisionOption> options = java.util.Arrays.stream(ids)
                .map(id -> DecisionOption.of(id, id))
                .toList();
        return DecisionRequest.of(UUID.randomUUID(), 0, 1, ModelTier.NORMAL,
                DecisionKind.TASK_PRIORITY, s, options, seed);
    }

    @Test
    @DisplayName("永远返回给定选项之一")
    void alwaysReturnsAllowedOption() {
        VillagerSnapshot s = snapshot(0.5, new double[]{0.2, 0.2, 0.2, 0.2, 0.2});
        for (int i = 0; i < 200; i++) {
            DecisionRequest req = request(s, i, "FARM", "CHOP_WOOD", "SOCIALIZE", "BUILD_WALL");
            String chosen = service.choose(req);
            assertTrue(req.allows(chosen), "选择了不在集合里的项：" + chosen);
        }
    }

    @Test
    @DisplayName("同样的输入必然得到同样的结论（可复现）")
    void deterministic() {
        VillagerSnapshot s = snapshot(0.5, new double[]{0.1, 0.3, -0.2, 0.4, 0.0});
        for (int i = 0; i < 20; i++) {
            DecisionRequest req = DecisionRequest.of(UUID.fromString("00000000-0000-0000-0000-000000000001"),
                    0, 7, ModelTier.NORMAL, DecisionKind.TASK_PRIORITY, s,
                    List.of(DecisionOption.of("FARM", "种地"), DecisionOption.of("CHOP_WOOD", "砍树"),
                            DecisionOption.of("SOCIALIZE", "社交")), 99L);
            assertEquals(service.choose(req), service.choose(req));
        }
    }

    @Test
    @DisplayName("饥饿时明显更倾向种地")
    void hungryVillagerFarms() {
        VillagerSnapshot starving = snapshot(0.02, new double[]{0, 0.5, 0, 0, 0});
        int farm = 0;
        for (int i = 0; i < 100; i++) {
            DecisionRequest req = request(starving, i, "FARM", "CHOP_WOOD", "SOCIALIZE", "BUILD_WALL");
            if ("FARM".equals(service.choose(req))) {
                farm++;
            }
        }
        assertTrue(farm > 55, "饥饿时种地应是多数选择，实际 " + farm + "/100");
    }

    @Test
    @DisplayName("吃饱且安全时不会一直选同一件苦力活")
    void wellFedVillagerVaries() {
        VillagerSnapshot full = snapshot(1.0, new double[]{0.3, 0.1, 0.5, 0.5, 0.0});
        java.util.Set<String> chosen = new java.util.HashSet<>();
        for (int i = 0; i < 60; i++) {
            DecisionRequest req = request(full, i, "FARM", "CHOP_WOOD", "SOCIALIZE", "BUILD_WALL");
            chosen.add(service.choose(req));
        }
        assertTrue(chosen.size() > 1, "不该退化成单一动作：" + chosen);
    }

    @Test
    @DisplayName("不同 seed 会带来不同结论（不是常数函数）")
    void differentSeedsDiffer() {
        VillagerSnapshot s = snapshot(0.5, new double[]{0, 0, 0, 0, 0});
        java.util.Set<String> chosen = new java.util.HashSet<>();
        for (int i = 0; i < 50; i++) {
            chosen.add(service.choose(request(s, i * 7919L, "FARM", "CHOP_WOOD", "SOCIALIZE", "BUILD_WALL")));
        }
        assertNotEquals(1, chosen.size());
    }

    @Test
    @DisplayName("null 人格也不能崩")
    void toleratesNullPersonality() {
        VillagerSnapshot s = new VillagerSnapshot("x", LifeStage.CHILD, 5, 70, 0.5,
                null, null, Map.of(), List.of(), Map.of());
        String chosen = service.choose(request(s, 1L, "FARM", "SOCIALIZE", "ABSTAIN"));
        assertTrue(List.of("FARM", "SOCIALIZE", "ABSTAIN").contains(chosen));
    }
}
