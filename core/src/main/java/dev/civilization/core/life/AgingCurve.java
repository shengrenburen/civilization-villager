package dev.civilization.core.life;

/**
 * 衰老曲线。所有曲线都是"分段 + 平滑"的显式函数，可单测、可调参、不依赖随机。
 *
 * <p>曲线形状的意图（不是精确数值，别对着数字调平衡，对着**体感**调）：
 * <ul>
 *   <li>体力/工作速度：21 岁见顶，60 岁后加速下滑——老领袖能指挥但搬不动石头；</li>
 *   <li>决策速度：55 岁后变慢（模型调用超时概率上升的自然来源）；</li>
 *   <li>经验加成 / 教学能力：老年最高，让"老人退而不休"有正收益；</li>
 *   <li>声望抗衰减：老年声望更稳固，与"体力下降"形成互相抵消的两股力；</li>
 *   <li>性格漂移率：越老越容易因事件改变——临终前的顿悟与偏执都可能发生。</li>
 * </ul>
 */
public final class AgingCurve {

    /** 体力峰值年龄。 */
    public static final int PEAK_AGE = 21;
    /** 体力开始加速下滑的年龄。 */
    public static final int DECLINE_AGE = 60;
    /** 寿命上限（用于把曲线右端归一化）。 */
    public static final int MAX_AGE = 75;

    private AgingCurve() {
    }

    public static AgingProfile of(int ageDays) {
        int age = Math.max(0, Math.min(MAX_AGE + 10, ageDays));

        double maturity = smoothstep(0, PEAK_AGE, age);          // 0 → 1（0–21 岁成长）
        double lateDecline = smoothstep(DECLINE_AGE, MAX_AGE, age); // 0 → 1（60–75 岁加速衰退）

        double physical = 0.55 + 0.45 * maturity;
        if (age > PEAK_AGE) {
            double mid = smoothstep(PEAK_AGE, DECLINE_AGE, age);
            physical -= 0.22 * mid;            // 21–60：缓降 0.22
            physical -= 0.37 * lateDecline;    // 60–75：陡降 0.37
        }
        physical = clamp01(physical);

        double workSpeed = clamp01(0.45 + 0.55 * physical);
        double maxHealth = 0.62 + 0.38 * physical; // 倍率：壮年 1.0（20 血），75 岁约 0.77

        double decisionSpeed = age <= 55
                ? 0.75 + 0.25 * maturity
                : 1.0 - 0.38 * smoothstep(55, MAX_AGE, age);

        double experience = clamp(0.5 + 0.62 * Math.sqrt((double) age / MAX_AGE), 0.5, 1.4);
        double reputationResist = clamp(0.12 + 0.58 * Math.pow((double) age / MAX_AGE, 1.6), 0.0, 0.75);
        double teaching = 0.42 + 0.53 * Math.exp(-Math.pow((age - 58.0) / 18.0, 2));
        double driftRate = 0.7 + 0.5 * ((double) age / MAX_AGE) + 0.35 * Math.max(0, (age - 55.0) / 20.0);

        return new AgingProfile(
                round(physical), round(workSpeed), round(maxHealth),
                round(clamp01(decisionSpeed)),
                round(Math.min(1.4, experience)),
                round(reputationResist), round(clamp01(teaching)),
                round(Math.min(2.0, driftRate)));
    }

    /**
     * 平滑插值：在 [edge0, edge1] 上从 0 平滑过渡到 1（3t²-2t³）。
     * 用平滑而不是线性，是为了让"60 岁突然变脆"不出现折角——折角会让玩家感受到"游戏在整人"。
     */
    public static double smoothstep(double edge0, double edge1, double x) {
        if (edge1 <= edge0) {
            return x >= edge1 ? 1.0 : 0.0;
        }
        double t = clamp01((x - edge0) / (edge1 - edge0));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double round(double v) {
        return Math.round(v * 10_000.0) / 10_000.0;
    }
}
