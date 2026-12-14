package dev.civilization.core.decision;

import dev.civilization.core.context.ModelTier;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 一次决策请求：谁、什么时候、要选什么、能选什么。
 *
 * <p>不变量在构造时强制（而不是在发送时）：选项数落在 {@link DecisionKind} 的有效区间内，
 * id 唯一且合法。这样发出去的每一个请求都必然符合协议，模型侧不需要处理"畸形请求"。
 */
public record DecisionRequest(
        UUID requestId,
        UUID entityId,
        int tick,
        int gameDay,
        ModelTier tier,
        DecisionKind kind,
        VillagerSnapshot snapshot,
        List<DecisionOption> options,
        long seed) {

    public DecisionRequest {
        if (requestId == null || entityId == null) {
            throw new IllegalArgumentException("requestId/entityId 不能为空");
        }
        if (kind == null || tier == null || snapshot == null) {
            throw new IllegalArgumentException("kind/tier/snapshot 不能为空");
        }
        List<DecisionOption> normalized = normalize(kind, options);
        options = List.copyOf(normalized);
    }

    /**
     * 规范化选项：去重、裁剪到上限、不足下限时补 {@link DecisionOption#ABSTAIN}。
     *
     * <p>补弃权的理由很实际：没有"弃权"选项时，模型面对 2 选 1 会强行二选一，
     * 而它可能根本没有足够信息——强制选择会把不确定性变成噪声。
     */
    static List<DecisionOption> normalize(DecisionKind kind, List<DecisionOption> raw) {
        if (raw == null || raw.isEmpty()) {
            throw new IllegalArgumentException("选项不能为空");
        }
        List<DecisionOption> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (DecisionOption o : raw) {
            if (o == null || !seen.add(o.id())) {
                continue;
            }
            out.add(o);
            if (out.size() >= kind.effectiveMaxOptions()) {
                break;
            }
        }
        if (out.size() < kind.effectiveMinOptions()) {
            boolean hasAbstain = out.stream().anyMatch(o -> o.id().equals(DecisionOption.ABSTAIN.id()));
            if (!hasAbstain) {
                out.add(DecisionOption.ABSTAIN);
            }
            while (out.size() < kind.effectiveMinOptions()) {
                out.add(new DecisionOption("WAIT_" + out.size(), "再等等", "什么也不做，观察一下"));
            }
        }
        return out;
    }

    public static DecisionRequest of(UUID entityId, int tick, int gameDay, ModelTier tier,
                                     DecisionKind kind, VillagerSnapshot snapshot, List<DecisionOption> options,
                                     long seed) {
        UUID requestId = UUID.randomUUID();
        return new DecisionRequest(requestId, entityId, tick, gameDay, tier, kind, snapshot, options, seed);
    }

    public List<String> optionIds() {
        return options.stream().map(DecisionOption::id).toList();
    }

    public boolean allows(String optionId) {
        return options.stream().anyMatch(o -> o.id().equals(optionId));
    }
}
