package dev.civilization.core.decision;

import dev.civilization.core.context.ModelTier;

/**
 * 模型被允许参与的决策类型。**只有这些**。
 *
 * <p>每一种都对应"3–8 个预先收窄的选项"，模型的任务是挑一个，不是发明一个。
 * 任何不在此列表里的行为都属于执行层（FSM/行为树），模型无权过问。
 */
public enum DecisionKind {

    // ---- 普通池（14M） ----
    /** 先干哪件活。 */
    TASK_PRIORITY(ModelTier.NORMAL, 3, 5),
    /** 先造什么工具。 */
    TOOL_CRAFT_ORDER(ModelTier.NORMAL, 2, 4),
    /** 局部战术：迎战 / 求援 / 撤退。 */
    LOCAL_TACTIC(ModelTier.NORMAL, 2, 4),
    /** 建筑风格岔路（只选倾向，不选方块）。 */
    STYLE_FORK(ModelTier.NORMAL, 2, 3),
    /** 买 / 卖 / 观望。 */
    TRADE_ACTION(ModelTier.NORMAL, 3, 3),

    // ---- 领袖池（120M） ----
    /** 本季度建设优先级。 */
    RESOURCE_DECREE(ModelTier.LEADER, 3, 5),
    /** 外交动作：结盟 / 威胁 / 拖延 / 休战。 */
    DIPLOMACY(ModelTier.LEADER, 3, 5),
    /** 制度提案表决。 */
    INSTITUTION_VOTE(ModelTier.LEADER, 2, 3),
    /** 战争与和平。 */
    WAR_COUNCIL(ModelTier.LEADER, 3, 4);

    /** 协议层硬边界：线上传输的选项数必须落在 [3, 8]。 */
    public static final int WIRE_MIN_OPTIONS = 3;
    public static final int WIRE_MAX_OPTIONS = 8;

    private final ModelTier tier;
    private final int minOptions;
    private final int maxOptions;

    DecisionKind(ModelTier tier, int minOptions, int maxOptions) {
        this.tier = tier;
        this.minOptions = minOptions;
        this.maxOptions = maxOptions;
    }

    public ModelTier tier() {
        return tier;
    }

    public int minOptions() {
        return minOptions;
    }

    public int maxOptions() {
        return maxOptions;
    }

    /** 实际送给模型的选项区间：kind 自身区间与协议硬边界的交集。 */
    public int effectiveMinOptions() {
        return Math.max(minOptions, WIRE_MIN_OPTIONS);
    }

    public int effectiveMaxOptions() {
        return Math.min(maxOptions, WIRE_MAX_OPTIONS);
    }

    public boolean requiresLeaderPool() {
        return tier == ModelTier.LEADER;
    }
}
