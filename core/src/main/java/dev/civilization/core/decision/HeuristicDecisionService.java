package dev.civilization.core.decision;

import dev.civilization.core.rng.DeterministicRandom;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * 确定性本地策略：**没有模型也必须能玩**。
 *
 * <p>它不"聪明"，但它有原则：按需求紧迫度 × 人格倾向打分，加上稳定噪声打破平局。
 * 因为它只用 {@code entityId + kind + 日期} 做随机源，所以同一存档重放结果一致——
 * 关掉模型后，村民的行为应该像"一个讲道理但没什么想象力的人"，而不是乱走。
 *
 * <p>这个类同时是集成测试的对照组：如果模型版的行为和启发式版统计上没差别，说明模型在空转。
 */
public final class HeuristicDecisionService implements DecisionService {

    /** 标签 → 需求键的映射。id 的语义标签是执行层与模型共享的唯一"词汇表"。 */
    private static final List<TagRule> TAG_RULES = List.of(
            new TagRule(Set.of("FARM", "HARVEST", "FOOD", "COOK", "PLANT", "BREED"), "food"),
            new TagRule(Set.of("WALL", "GUARD", "PATROL", "FIGHT", "DEFEND", "RETREAT", "FLEE", "FORTIFY",
                    "BUILD", "REPAIR", "SHELTER"), "safety"),
            new TagRule(Set.of("SOCIAL", "CHAT", "GIFT", "HELP", "TRADE", "MEET", "TEACH"), "belonging"),
            new TagRule(Set.of("CHOP", "MINE", "CRAFT", "SMELT", "CARRY", "HAUL", "DIG", "FORAGE"), "work"));

    @Override
    public CompletableFuture<DecisionResult> decide(DecisionRequest request) {
        String chosen = choose(request);
        return CompletableFuture.completedFuture(
                new DecisionResult(request.requestId(), chosen, 0.0, DecisionResult.Source.FALLBACK, 0L, null));
    }

    @Override
    public String name() {
        return "heuristic";
    }

    /**
     * 选出得分最高的选项。得分 = 需求紧迫度 × 0.55 + 人格契合 × 0.30 + 稳定噪声 × 0.15。
     * 弃权（ABSTAIN）只有在所有选项需求都已被满足时才可能胜出。
     */
    public String choose(DecisionRequest request) {
        VillagerSnapshot s = request.snapshot();
        DeterministicRandom rng = new DeterministicRandom(
                DeterministicRandom.mix(request.seed(), DeterministicRandom.fromString(
                        request.entityId() + "|" + request.kind() + "|" + (request.gameDay() / 3))));

        List<DecisionOption> options = request.options();
        double[] scores = new double[options.size()];
        String best = options.get(0).id();
        double bestScore = Double.NEGATIVE_INFINITY;

        for (int i = 0; i < options.size(); i++) {
            DecisionOption option = options.get(i);
            double score = needsScore(option.id(), s) * 0.55
                    + personalityScore(option.id(), s) * 0.30
                    + rng.range(0.0, 1.0) * 0.15;
            scores[i] = score;
            if (score > bestScore) {
                bestScore = score;
                best = option.id();
            }
        }
        return best;
    }

    /** 需求紧迫度：需求满足度越低越紧迫；无法识别的标签给中性 0.45，避免"看不懂就乱选"。 */
    private static double needsScore(String optionId, VillagerSnapshot s) {
        String needKey = needFor(optionId);
        if (needKey == null) {
            return "ABSTAIN".equals(optionId) ? 0.25 : 0.45;
        }
        double satisfaction = s.needs().getOrDefault(needKey, 0.5);
        return Math.max(0.0, Math.min(1.0, 1.0 - satisfaction));
    }

    private static String needFor(String optionId) {
        String upper = optionId.toUpperCase(Locale.ROOT);
        if (upper.equals(DecisionOption.ABSTAIN.id())) {
            return null;
        }
        for (TagRule rule : TAG_RULES) {
            for (String tag : rule.tags()) {
                if (upper.contains(tag)) {
                    return rule.need();
                }
            }
        }
        return null;
    }

    /**
     * 人格契合度：尽责高的人倾向干活，外向高的人倾向社交，神经质高的人倾向求安全。
     * 全是线性小权重——人格只是"手会往哪边偏一点"，不是开关。
     */
    private static double personalityScore(String optionId, VillagerSnapshot s) {
        double[] p = s.personality();
        if (p == null || p.length < 5) {
            return 0.5;
        }
        double openness = p[0];
        double conscientiousness = p[1];
        double extraversion = p[2];
        double agreeableness = p[3];
        double neuroticism = p[4];

        String needKey = needFor(optionId);
        if (needKey == null) {
            return 0.5;
        }
        double raw = switch (needKey) {
            case "work" -> 0.5 + conscientiousness * 0.35 + openness * 0.1;
            case "belonging" -> 0.5 + extraversion * 0.4 + agreeableness * 0.2;
            case "safety" -> 0.5 + neuroticism * 0.3 + (1 - agreeableness) * 0.15;
            case "food" -> 0.5 + conscientiousness * 0.2 + neuroticism * 0.2;
            default -> 0.5;
        };
        return Math.max(0.0, Math.min(1.0, raw));
    }

    /** 调试：把打分表打印出来（{@code /civ heuristic} 用）。 */
    public String explain(DecisionRequest request) {
        List<String> lines = new ArrayList<>();
        for (DecisionOption o : request.options()) {
            lines.add(String.format(Locale.ROOT, "  %-16s need=%s urgency=%.2f fit=%.2f",
                    o.id(), String.valueOf(needFor(o.id())), needsScore(o.id(), request.snapshot()),
                    personalityScore(o.id(), request.snapshot())));
        }
        return String.join("\n", lines);
    }

    private record TagRule(Set<String> tags, String need) {
    }
}
