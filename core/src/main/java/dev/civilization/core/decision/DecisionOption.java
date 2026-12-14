package dev.civilization.core.decision;

import java.util.regex.Pattern;

/**
 * 一个候选动作。模型只能在这些里面选，执行层只认 {@link #id()}。
 *
 * <p>{@code label}/{@code description} 是给人看的（以及给模型理解语义用的），
 * 执行层**永远不解析**它们——所以模型写得多花哨都无所谓，它的选择权止于 id。
 */
public record DecisionOption(String id, String label, String description) {

    /** id 只允许大写字母、数字、下划线，长度 1–48（协议约定，执行层据此做白名单匹配）。 */
    public static final Pattern ID_PATTERN = Pattern.compile("[A-Z0-9_]{1,48}");

    /** 当候选不足 3 个时补上它——"弃权"永远是一个合法答案，模型不会被迫乱选。 */
    public static final DecisionOption ABSTAIN =
            new DecisionOption("ABSTAIN", "先不决定", "今天不采取行动，维持现状");

    public DecisionOption {
        if (id == null || !ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException("非法选项 id: " + id);
        }
        if (label == null || label.isBlank()) {
            throw new IllegalArgumentException("选项 " + id + " 缺少 label");
        }
        if (description == null) {
            description = "";
        }
    }

    public static DecisionOption of(String id, String label) {
        return new DecisionOption(id, label, "");
    }

    public static DecisionOption of(String id, String label, String description) {
        return new DecisionOption(id, label, description);
    }

    @Override
    public String toString() {
        return id + "(" + label + ")";
    }
}
