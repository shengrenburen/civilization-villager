package dev.civilization.core.life;

import dev.civilization.core.rng.DeterministicRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 寿命与人口动力学。断言的是**锚点**而不是具体公式，这样以后调参不会把测试全部推翻。
 */
class LifespanModelTest {

    @Test
    @DisplayName("基础寿命恒定落在 [55, 90]")
    void lifespanClamped() {
        DeterministicRandom rng = new DeterministicRandom(1);
        for (int i = 0; i < 1000; i++) {
            int span = LifespanModel.generateBaseLifespan(
                    rng.nextInt(90) + 1, rng.nextInt(90) + 1, i % 2 == 0, i % 3 == 0, rng);
            assertTrue(span >= LifespanModel.MIN_LIFESPAN && span <= LifespanModel.MAX_LIFESPAN,
                    "越界：" + span);
        }
    }

    @Test
    @DisplayName("战乱环境应显著缩短预期寿命")
    void warShortensLifespan() {
        int peace = 0;
        int war = 0;
        int n = 2000;
        for (int i = 0; i < n; i++) {
            DeterministicRandom r1 = new DeterministicRandom(i);
            DeterministicRandom r2 = new DeterministicRandom(i);
            peace += LifespanModel.generateBaseLifespan(70, 70, false, false, r1);
            war += LifespanModel.generateBaseLifespan(70, 70, true, false, r2);
        }
        assertTrue(war / (double) n < peace / (double) n, "战乱平均寿命应更低");
    }

    @Test
    @DisplayName("自然死亡概率：55 岁前很低，70 / 80 / 85 岁落在设计锚点附近，且单调递增")
    void naturalDeathAnchors() {
        assertEquals(0.001, LifespanModel.naturalDeathChance(30), 1e-9);
        double d70 = LifespanModel.naturalDeathChance(70);
        double d80 = LifespanModel.naturalDeathChance(80);
        double d85 = LifespanModel.naturalDeathChance(85);
        assertTrue(d70 > 0.003 && d70 < 0.015, "70 岁应约 0.7%/日，实际 " + d70);
        assertTrue(d80 > 0.025 && d80 < 0.06, "80 岁应约 4%/日，实际 " + d80);
        assertTrue(d85 > 0.06 && d85 < 0.11, "85 岁应约 8%/日，实际 " + d85);
        assertTrue(d70 < d80 && d80 < d85);
    }

    @Test
    @DisplayName("生育率三约束：食物充足时最高，战争 + 缺粮时趋近于 0")
    void birthChanceIsMultiplicative() {
        double good = LifespanModel.birthChance(1.0, false, false, 0.2);
        double hungry = LifespanModel.birthChance(0.3, false, false, 0.2);
        double war = LifespanModel.birthChance(1.0, true, true, 0.2);
        double starvingWar = LifespanModel.birthChance(0.05, true, true, 0.7);

        assertTrue(good > 0.02, "繁荣期应约 3%/日，实际 " + good);
        assertTrue(hungry < good * 0.2, "缺粮应让生育率塌陷");
        assertTrue(war < good, "战争应降低生育率");
        assertTrue(starvingWar < 0.001, "缺粮 + 战争应趋近 0，实际 " + starvingWar);
    }

    @Test
    @DisplayName("人口接近承载上限时生育率下降")
    void densitySuppressesBirths() {
        double roomy = LifespanModel.birthChance(1.0, false, false, 0.1);
        double crowded = LifespanModel.birthChance(1.0, false, false, 0.8);
        assertTrue(crowded < roomy * 0.4, "拥挤时生育率应显著下降");
    }

    @Test
    @DisplayName("战斗阵亡率：护甲与技艺降低阵亡率，年过五十上升")
    void combatDeathFactors() {
        double bare = LifespanModel.combatDeathChance(0, 0.0, 30);
        double armored = LifespanModel.combatDeathChance(2, 0.8, 30);
        double old = LifespanModel.combatDeathChance(0, 0.0, 60);
        assertTrue(armored < bare, "护甲 + 技艺应降低阵亡率");
        assertTrue(old > bare, "50 岁以上阵亡率应上升");
        assertTrue(bare > 0 && bare < 0.1, "裸装阵亡率应在合理区间，实际 " + bare);
    }
}
