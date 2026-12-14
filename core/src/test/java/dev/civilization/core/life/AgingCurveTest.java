package dev.civilization.core.life;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 衰老曲线。断言"形状"：峰值位置、衰退方向、以及代际张力的来源。
 */
class AgingCurveTest {

    @Test
    @DisplayName("体力在 21 岁见顶，之后单调下降")
    void strengthPeaksAt21() {
        double peak = AgingCurve.of(AgingCurve.PEAK_AGE).physicalStrength();
        for (int age = 0; age < AgingCurve.PEAK_AGE; age++) {
            assertTrue(AgingCurve.of(age).physicalStrength() <= peak + 1e-9, age + " 岁不应超过峰值");
        }
        double previous = peak;
        for (int age = AgingCurve.PEAK_AGE + 1; age <= AgingCurve.MAX_AGE; age++) {
            double current = AgingCurve.of(age).physicalStrength();
            assertTrue(current <= previous + 1e-9, age + " 岁体力不应反弹");
            previous = current;
        }
    }

    @Test
    @DisplayName("教学能力在 60 岁前后达到峰值——老人退而不休是有收益的")
    void teachingPeaksInLateLife() {
        double at58 = AgingCurve.of(58).teachingAbility();
        assertTrue(at58 > AgingCurve.of(21).teachingAbility());
        assertTrue(at58 > AgingCurve.of(75).teachingAbility());
        assertTrue(at58 > 0.85);
    }

    @Test
    @DisplayName("决策速度 55 岁后下降，但老年声望抗衰减更强")
    void lateLifeTradeoff() {
        double speed55 = AgingCurve.of(55).decisionSpeed();
        double speed75 = AgingCurve.of(75).decisionSpeed();
        assertTrue(speed75 < speed55, "老年决策应变慢");

        double resist21 = AgingCurve.of(21).reputationDecayResist();
        double resist75 = AgingCurve.of(75).reputationDecayResist();
        assertTrue(resist75 > resist21, "老年声望更稳固");
        assertTrue(resist75 > 0.5);
    }

    @Test
    @DisplayName("所有分量都在合理区间内，不出现 NaN / 负数 / 爆炸")
    void allFieldsSane() {
        for (int age = 0; age <= 100; age++) {
            AgingProfile a = AgingCurve.of(age);
            assertTrue(a.physicalStrength() >= 0 && a.physicalStrength() <= 1, "age " + age);
            assertTrue(a.workSpeed() >= 0 && a.workSpeed() <= 1, "age " + age);
            assertTrue(a.maxHealthMultiplier() > 0.5 && a.maxHealthMultiplier() <= 1.0, "age " + age);
            assertTrue(a.decisionSpeed() > 0.5 && a.decisionSpeed() <= 1.0, "age " + age);
            assertTrue(a.experienceBonus() >= 0.5 && a.experienceBonus() <= 1.4, "age " + age);
            assertTrue(a.teachingAbility() >= 0 && a.teachingAbility() <= 1, "age " + age);
            assertTrue(a.personalityDriftRate() > 0, "age " + age);
        }
    }

    @Test
    @DisplayName("平滑插值边界：smoothstep 在端点取 0 与 1")
    void smoothstepEdges() {
        assertEquals(0.0, AgingCurve.smoothstep(10, 20, 5), 1e-12);
        assertEquals(1.0, AgingCurve.smoothstep(10, 20, 25), 1e-12);
        assertEquals(0.5, AgingCurve.smoothstep(10, 20, 15), 1e-12);
    }

    @Test
    @DisplayName("生命阶段边界正确")
    void stageBoundaries() {
        assertEquals(LifeStage.INFANT, LifeStage.atAge(0));
        assertEquals(LifeStage.INFANT, LifeStage.atAge(2));
        assertEquals(LifeStage.CHILD, LifeStage.atAge(3));
        assertEquals(LifeStage.CHILD, LifeStage.atAge(10));
        assertEquals(LifeStage.TEEN, LifeStage.atAge(11));
        assertEquals(LifeStage.ADULT, LifeStage.atAge(21));
        assertEquals(LifeStage.ADULT, LifeStage.atAge(55));
        assertEquals(LifeStage.ELDER, LifeStage.atAge(56));
        assertEquals(LifeStage.ELDER, LifeStage.atAge(200));
    }

    @Test
    @DisplayName("提名门槛 21–65：既排除儿童也排除临终领袖")
    void nominationWindow() {
        assertTrue(!LifeStage.canBeNominated(20));
        assertTrue(LifeStage.canBeNominated(21));
        assertTrue(LifeStage.canBeNominated(65));
        assertTrue(!LifeStage.canBeNominated(66));
        assertTrue(LifeStage.canVote(16));
        assertTrue(!LifeStage.canVote(15));
    }
}
