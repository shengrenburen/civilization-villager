package dev.civilization.core.personality;

import dev.civilization.core.rng.DeterministicRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 性格生成与漂移的规则测试。这些断言就是设计文档第 8 节的"可执行版本"。
 */
class PersonalityFactoryTest {

    private static PersonalityVector p(double o, double c, double e, double a, double n) {
        return PersonalityVector.of(o, c, e, a, n);
    }

    @Test
    @DisplayName("出生：所有维度必须落在 [-1,1]")
    void birthStaysInRange() {
        DeterministicRandom rng = new DeterministicRandom(42);
        for (int i = 0; i < 500; i++) {
            PersonalityVector child = PersonalityFactory.birth(
                    p(1, 1, 1, 1, 1), p(-1, -1, -1, -1, -1), PersonalityVector.zeros(), rng);
            for (PersonalityVector.Trait t : PersonalityVector.Trait.values()) {
                assertTrue(child.get(t) >= -1.0 && child.get(t) <= 1.0, t + " 越界：" + child.get(t));
            }
        }
    }

    @Test
    @DisplayName("出生：子代应显著接近父母中点，而不是纯随机")
    void birthIsCenteredOnParents() {
        DeterministicRandom rng = new DeterministicRandom(7);
        PersonalityVector father = p(0.8, 0.6, 0.2, 0.1, -0.4);
        PersonalityVector mother = p(0.6, 0.4, 0.4, 0.3, -0.2);
        double sumOpenness = 0;
        int n = 400;
        for (int i = 0; i < n; i++) {
            sumOpenness += PersonalityFactory.birth(father, mother, PersonalityVector.zeros(), rng).openness();
        }
        double mean = sumOpenness / n;
        // 中点 0.7；允许 ±0.1 的统计偏差（噪声标准差 ~0.2/√400）
        assertEquals(0.7, mean, 0.1, "子代开放性均值应接近父母中点");
    }

    @Test
    @DisplayName("无父母时不能抛异常，且仍然合法")
    void birthWithoutParents() {
        DeterministicRandom rng = new DeterministicRandom(3);
        PersonalityVector child = PersonalityFactory.birth(null, null, PersonalityVector.zeros(), rng);
        for (PersonalityVector.Trait t : PersonalityVector.Trait.values()) {
            assertTrue(Math.abs(child.get(t)) <= 1.0);
        }
    }

    @Test
    @DisplayName("回归均值：连续 200 代后极端性格应向 0 靠拢")
    void meanReversionFadesExtremes() {
        DeterministicRandom rng = new DeterministicRandom(11);
        PersonalityVector pv = p(1, 1, 1, 1, 1);
        for (int gen = 0; gen < 200; gen++) {
            PersonalityFactory.applyMeanReversion(pv, rng);
        }
        for (PersonalityVector.Trait t : PersonalityVector.Trait.values()) {
            assertTrue(pv.get(t) < 0.9, t + " 应当被回归均值拉低，实际 " + pv.get(t));
        }
    }

    @Test
    @DisplayName("重大事件：一生每维漂移不超过 ±0.3")
    void lifetimeDriftIsCapped() {
        PersonalityVector pv = PersonalityVector.zeros();
        double[] budget = new double[PersonalityVector.COUNT];
        double[] delta = {0.5, 0.5, 0.5, 0.5, 0.5};
        for (int i = 0; i < 50; i++) {
            PersonalityFactory.applyLifeEvent(pv, delta, budget, PersonalityVector.MAX_LIFETIME_DRIFT);
        }
        for (PersonalityVector.Trait t : PersonalityVector.Trait.values()) {
            assertEquals(PersonalityVector.MAX_LIFETIME_DRIFT, pv.get(t), 1e-9,
                    t + " 应停在上限而不是无限增长");
        }
    }

    @Test
    @DisplayName("孤儿创伤：同一创伤，温暖抚养→宜人上升；冷漠抚养→宜人下降")
    void orphanTraumaDirectionDependsOnCare() {
        PersonalityVector warm = PersonalityVector.zeros();
        PersonalityVector cold = PersonalityVector.zeros();
        double[] warmBudget = new double[PersonalityVector.COUNT];
        double[] coldBudget = new double[PersonalityVector.COUNT];

        PersonalityFactory.applyOrphanTrauma(warm, 0.8, PersonalityFactory.FosterQuality.HIGH,
                warmBudget, PersonalityVector.MAX_LIFETIME_DRIFT);
        PersonalityFactory.applyOrphanTrauma(cold, 0.8, PersonalityFactory.FosterQuality.LOW,
                coldBudget, PersonalityVector.MAX_LIFETIME_DRIFT);

        assertTrue(warm.agreeableness() > 0, "温暖环境应让宜人性上升");
        assertTrue(cold.agreeableness() < 0, "冷漠环境应让宜人性下降");
        assertTrue(warm.neuroticism() > 0 && cold.neuroticism() > 0, "两者神经质都应上升");
        assertTrue(warm.conscientiousness() > 0, "被迫早熟：尽责性上升");
    }

    @Test
    @DisplayName("代际创伤：父母是孤儿则子代神经质略升，稀释后归零")
    void intergenerationalTraumaDilutes() {
        PersonalityVector child = PersonalityVector.zeros();
        double[] budget = new double[PersonalityVector.COUNT];
        PersonalityFactory.applyIntergenerationalTrauma(child, true, false, 0.0, budget,
                PersonalityVector.MAX_LIFETIME_DRIFT);
        assertTrue(child.neuroticism() > 0);

        PersonalityVector late = PersonalityVector.zeros();
        double[] lateBudget = new double[PersonalityVector.COUNT];
        PersonalityFactory.applyIntergenerationalTrauma(late, true, false, 1.0, lateBudget,
                PersonalityVector.MAX_LIFETIME_DRIFT);
        assertEquals(0.0, late.neuroticism(), 1e-12, "隔三代后应完全稀释");
    }
}
