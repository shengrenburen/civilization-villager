package dev.civilization.core.life;

/**
 * 特定年龄下的能力剖面，全部归一化到 0–1（{@code maxHealthMultiplier} 例外，是倍率）。
 *
 * <p>存在的理由：让"老年领袖经验丰富但体力衰退、年轻候选人精力充沛但声望不足"成为
 * 结构性现象，而不是靠脚本演出。代际冲突因此自然发生。
 */
public record AgingProfile(
        double physicalStrength,
        double workSpeed,
        double maxHealthMultiplier,
        double decisionSpeed,
        double experienceBonus,
        double reputationDecayResist,
        double teachingAbility,
        double personalityDriftRate) {

    /** 21 岁壮年基准。 */
    public static final AgingProfile PEAK = AgingCurve.of(21);
}
