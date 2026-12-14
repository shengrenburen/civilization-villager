package dev.civilization.core.decision;

import dev.civilization.core.context.ModelTier;
import dev.civilization.core.life.LifeStage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 请求不变量。这些断言就是"模型永远只面对 3–8 个合法选项"的机器化保证。
 */
class DecisionRequestTest {

    private static VillagerSnapshot snapshot() {
        return new VillagerSnapshot("测试", LifeStage.ADULT, 30, 70, 0.5,
                new double[]{0, 0, 0, 0, 0}, new double[]{0, 0, 0},
                Map.of("food", 0.5), List.of(), Map.of());
    }

    private static DecisionRequest build(DecisionKind kind, List<DecisionOption> options) {
        return DecisionRequest.of(UUID.randomUUID(), 0, 1, ModelTier.NORMAL, kind, snapshot(), options, 42L);
    }

    @Test
    @DisplayName("选项不足 3 个时自动补弃权，凑到协议下限")
    void padsWithAbstain() {
        DecisionRequest request = build(DecisionKind.TOOL_CRAFT_ORDER,
                List.of(DecisionOption.of("MAKE_PICKAXE", "造镐"), DecisionOption.of("MAKE_SWORD", "造剑")));
        assertEquals(3, request.options().size());
        assertTrue(request.allows(DecisionOption.ABSTAIN.id()), "必须能存在一个合法的不作为选项");
    }

    @Test
    @DisplayName("重复 id 去重")
    void dedupes() {
        DecisionRequest request = build(DecisionKind.TASK_PRIORITY, List.of(
                DecisionOption.of("FARM", "种地"),
                DecisionOption.of("FARM", "种地（重复）"),
                DecisionOption.of("CHOP", "砍树")));
        List<String> ids = request.optionIds();
        assertEquals(ids.size(), ids.stream().distinct().count(), "选项 id 不得重复：" + ids);
        assertTrue(ids.contains("FARM") && ids.contains("CHOP"));
        assertEquals(3, request.options().size(), "去重后不足下限，应补弃权");
    }

    @Test
    @DisplayName("选项超过该类型上限时被裁剪")
    void capsAtWireMax() {
        List<DecisionOption> many = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            many.add(DecisionOption.of("OPT_" + i, "选项" + i));
        }
        DecisionRequest request = build(DecisionKind.TASK_PRIORITY, many);
        assertEquals(DecisionKind.TASK_PRIORITY.effectiveMaxOptions(), request.options().size());
        assertTrue(request.options().size() <= DecisionKind.WIRE_MAX_OPTIONS);
    }

    @Test
    @DisplayName("空选项直接抛异常（调用方 bug，不允许静默发送）")
    void rejectsEmpty() {
        assertThrows(IllegalArgumentException.class, () -> build(DecisionKind.TASK_PRIORITY, List.of()));
        assertThrows(IllegalArgumentException.class, () -> build(DecisionKind.TASK_PRIORITY, null));
    }

    @Test
    @DisplayName("非法 id 被拒绝（防止注入/空格/中文 id 混进执行层）")
    void rejectsIllegalId() {
        assertThrows(IllegalArgumentException.class, () -> DecisionOption.of("lower case", "x"));
        assertThrows(IllegalArgumentException.class, () -> DecisionOption.of("砍树", "x"));
        assertThrows(IllegalArgumentException.class, () -> DecisionOption.of("", "x"));
    }

    @Test
    @DisplayName("options 不可被外部修改（发送后不可变）")
    void optionsAreImmutable() {
        DecisionRequest request = build(DecisionKind.TASK_PRIORITY, List.of(
                DecisionOption.of("A", "a"), DecisionOption.of("B", "b"), DecisionOption.of("C", "c")));
        assertThrows(UnsupportedOperationException.class, () -> request.options().add(DecisionOption.of("D", "d")));
    }

    @Test
    @DisplayName("结果校验：选项越界 / requestId 不符 都判不合格")
    void resultValidation() {
        DecisionRequest request = build(DecisionKind.TASK_PRIORITY, List.of(
                DecisionOption.of("A", "a"), DecisionOption.of("B", "b"), DecisionOption.of("C", "c")));

        DecisionResult good = DecisionResult.model(request.requestId(), "B", 0.6, 10, "好");
        assertEquals(null, good.validateAgainst(request));

        DecisionResult bad = DecisionResult.model(request.requestId(), "D", 0.6, 10, null);
        assertTrue(bad.validateAgainst(request) != null);

        DecisionResult wrongId = DecisionResult.model(UUID.randomUUID(), "A", 0.6, 10, null);
        assertTrue(wrongId.validateAgainst(request) != null);

        assertTrue(good.isValidFor(request));
        assertFalse(bad.isValidFor(request), "越界选项不得被判为有效");
        assertFalse(good.isValidFor(null));
    }

    @Test
    @DisplayName("confidence 被钳制到 [0,1]")
    void confidenceClamped() {
        DecisionResult high = DecisionResult.model(UUID.randomUUID(), "A", 5.0, 1, null);
        DecisionResult low = DecisionResult.model(UUID.randomUUID(), "A", -3.0, 1, null);
        assertEquals(1.0, high.confidence(), 1e-12);
        assertEquals(0.0, low.confidence(), 1e-12);
    }
}
