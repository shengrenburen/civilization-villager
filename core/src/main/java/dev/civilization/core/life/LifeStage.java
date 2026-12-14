package dev.civilization.core.life;

/**
 * 五阶段生命周期。年龄单位是**游戏日**（1 游戏日 = 24000 tick = 20 分钟现实时间）。
 *
 * <p>模型权限随阶段变化，这是"心智随生命展开"的物理基础：
 * 婴儿没有推理会话（不占资源），儿童只能选极少数选项，成年全开，老年收缩但声望更稳。
 */
public enum LifeStage {

    INFANT(0, 2, "婴儿", ModelPermission.NONE),
    CHILD(3, 10, "儿童", ModelPermission.MINIMAL),
    TEEN(11, 20, "青少年", ModelPermission.EXTENDED),
    ADULT(21, 55, "成年", ModelPermission.FULL),
    ELDER(56, 75, "老年", ModelPermission.REDUCED);

    /** 模型可以参与的选项数量上限（服务端还会按 kind 再收窄）。 */
    public enum ModelPermission {
        NONE(0),
        MINIMAL(2),
        EXTENDED(4),
        FULL(8),
        REDUCED(3);

        private final int maxOptions;

        ModelPermission(int maxOptions) {
            this.maxOptions = maxOptions;
        }

        public int maxOptions() {
            return maxOptions;
        }

        public boolean usesModel() {
            return maxOptions > 0;
        }
    }

    private final int minDay;
    private final int maxDay;
    private final String zhLabel;
    private final ModelPermission permission;

    LifeStage(int minDay, int maxDay, String zhLabel, ModelPermission permission) {
        this.minDay = minDay;
        this.maxDay = maxDay;
        this.zhLabel = zhLabel;
        this.permission = permission;
    }

    public int minDay() {
        return minDay;
    }

    public int maxDay() {
        return maxDay;
    }

    public String zhLabel() {
        return zhLabel;
    }

    public ModelPermission permission() {
        return permission;
    }

    /** 按年龄取阶段；超过 75 岁仍是老年。 */
    public static LifeStage atAge(int ageDays) {
        if (ageDays <= 2) {
            return INFANT;
        }
        if (ageDays <= 10) {
            return CHILD;
        }
        if (ageDays <= 20) {
            return TEEN;
        }
        if (ageDays <= 55) {
            return ADULT;
        }
        return ELDER;
    }

    /** 提名资格：成年且未超过 65 岁（避免"临终领袖"占住领袖模型池）。 */
    public static boolean canBeNominated(int ageDays) {
        return ageDays >= 21 && ageDays <= 65;
    }

    /** 投票权：青少年起（16 岁以上）到死。故意比提名门槛低，制造"年轻人能投票但不能被选"的政治张力。 */
    public static boolean canVote(int ageDays) {
        return ageDays >= 16;
    }

    public boolean isAdultOrElder() {
        return this == ADULT || this == ELDER;
    }

    @Override
    public String toString() {
        return zhLabel;
    }
}
