package dev.civilization.core.context;

/**
 * 模型池层级。普通村民与领袖用不同规模的模型，但**上下文是同一个人**——
 * 晋升只切换推理路由，不切换记忆、性格或意识形态。
 */
public enum ModelTier {

    /** 普通池：14M 级，串行处理所有普通村民的决策请求。 */
    NORMAL("14M", 14_000_000),
    /** 领袖池：120M 级，数量不超过两位数，只处理领袖请求。 */
    LEADER("120M", 120_000_000);

    private final String label;
    private final long parameterCount;

    ModelTier(String label, long parameterCount) {
        this.label = label;
        this.parameterCount = parameterCount;
    }

    public String label() {
        return label;
    }

    public long parameterCount() {
        return parameterCount;
    }

    public ModelTier promote() {
        return LEADER;
    }

    public ModelTier demote() {
        return NORMAL;
    }
}
