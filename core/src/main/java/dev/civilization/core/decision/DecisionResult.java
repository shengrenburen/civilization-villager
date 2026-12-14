package dev.civilization.core.decision;

import java.util.UUID;

/**
 * 决策结论。{@code optionId} 必须属于请求给出的选项集合，否则 {@link #validateAgainst} 判不合格。
 */
public record DecisionResult(
        UUID requestId,
        String optionId,
        double confidence,
        Source source,
        long latencyMs,
        String flavor) {

    /** 结论来源。降级是可观测的，不允许悄悄发生。 */
    public enum Source {
        /** 模型真的做出了选择。 */
        MODEL,
        /** 模型不可用/超时/输出不合格，改由服务端或客户端的确定性策略决定。 */
        FALLBACK,
        /** 服务端的本地启发式（模型加载失败时的第一道降级）。 */
        HEURISTIC
    }

    public DecisionResult {
        if (requestId == null) {
            throw new IllegalArgumentException("requestId 不能为空");
        }
        if (optionId == null || optionId.isBlank()) {
            throw new IllegalArgumentException("optionId 不能为空");
        }
        confidence = Math.max(0.0, Math.min(1.0, confidence));
        if (source == null) {
            source = Source.MODEL;
        }
        latencyMs = Math.max(0L, latencyMs);
        if (flavor != null && flavor.length() > 120) {
            flavor = flavor.substring(0, 117) + "...";
        }
    }

    public static DecisionResult model(UUID requestId, String optionId, double confidence, long latencyMs,
                                       String flavor) {
        return new DecisionResult(requestId, optionId, confidence, Source.MODEL, latencyMs, flavor);
    }

    public static DecisionResult fallback(UUID requestId, String optionId) {
        return new DecisionResult(requestId, optionId, 0.0, Source.FALLBACK, 0L, null);
    }

    public boolean isValidFor(DecisionRequest request) {
        return request != null
                && request.requestId().equals(requestId)
                && request.allows(optionId);
    }

    /** 返回不合格原因；合格则返回 null。 */
    public String validateAgainst(DecisionRequest request) {
        if (request == null) {
            return "请求为空";
        }
        if (!request.requestId().equals(requestId)) {
            return "requestId 不匹配";
        }
        if (!request.allows(optionId)) {
            return "选项 " + optionId + " 不在允许集合 " + request.optionIds() + " 中";
        }
        return null;
    }
}
