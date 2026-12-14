package dev.civilization.core.personality;

import dev.civilization.core.rng.DeterministicRandom;

/**
 * 五维性格向量（简化大五人格），每维落在 [-1, 1]。
 *
 * <p>这不是"角色卡"，是**统计偏置**：它不直接决定任何动作，只通过三条间接路径影响结果——
 * <ol>
 *   <li>行为→声望：尽责高则产出高，宜人高则互助多；</li>
 *   <li>意识形态漂移权重：开放高则更快转向进步主义；</li>
 *   <li>竞选表达：生成与其人格自洽的宣言（纯表现层）。</li>
 * </ol>
 * 任何"性格→行为"的硬映射都会让世界退化成查表，所以本类**不提供** {@code behavior()} 之类的接口。
 *
 * <p>可变对象：成年后仍会因重大事件漂移，但一生总漂移被 {@code driftBudget} 锁死在 ±0.3/维。
 */
public final class PersonalityVector {

    /** 五个维度。ordinal 顺序即序列化顺序，改动需同步协议文档。 */
    public enum Trait {
        OPENNESS("openness", "开放性"),
        CONSCIENTIOUSNESS("conscientiousness", "尽责性"),
        EXTRAVERSION("extraversion", "外向性"),
        AGREEABLENESS("agreeableness", "宜人性"),
        NEUROTICISM("neuroticism", "神经质");

        private final String key;
        private final String zh;

        Trait(String key, String zh) {
            this.key = key;
            this.zh = zh;
        }

        public String key() {
            return key;
        }

        public String zh() {
            return zh;
        }
    }

    public static final int COUNT = 5;

    /** 一生总漂移上限（每维）。超过之后重大事件也不再改变人格。 */
    public static final double MAX_LIFETIME_DRIFT = 0.3;

    private final double[] values = new double[COUNT];

    private PersonalityVector() {
    }

    public static PersonalityVector zeros() {
        return new PersonalityVector();
    }

    /** 由 5 个分量构造（顺序见 {@link Trait}），越界会被钳制。 */
    public static PersonalityVector of(double openness, double conscientiousness, double extraversion,
                                       double agreeableness, double neuroticism) {
        PersonalityVector p = new PersonalityVector();
        p.set(Trait.OPENNESS, openness);
        p.set(Trait.CONSCIENTIOUSNESS, conscientiousness);
        p.set(Trait.EXTRAVERSION, extraversion);
        p.set(Trait.AGREEABLENESS, agreeableness);
        p.set(Trait.NEUROTICISM, neuroticism);
        return p;
    }

    public static PersonalityVector copyOf(PersonalityVector other) {
        PersonalityVector p = new PersonalityVector();
        System.arraycopy(other.values, 0, p.values, 0, COUNT);
        return p;
    }

    public double get(Trait trait) {
        return values[trait.ordinal()];
    }

    public void set(Trait trait, double value) {
        values[trait.ordinal()] = clamp(value);
    }

    public double openness() {
        return values[0];
    }

    public double conscientiousness() {
        return values[1];
    }

    public double extraversion() {
        return values[2];
    }

    public double agreeableness() {
        return values[3];
    }

    public double neuroticism() {
        return values[4];
    }

    /** 逐维加性修改，结果钳制到 [-1, 1]。 */
    public void add(Trait trait, double delta) {
        set(trait, get(trait) + delta);
    }

    /** 叠加一整个扰动向量（重大生活事件用），逐维钳制。 */
    public void addAll(double[] delta) {
        for (int i = 0; i < COUNT; i++) {
            values[i] = clamp(values[i] + delta[i]);
        }
    }

    /** 各维加均匀噪声 ±amplitude（出生噪声用）。 */
    public void addNoise(DeterministicRandom rng, double amplitude) {
        for (int i = 0; i < COUNT; i++) {
            values[i] = clamp(values[i] + rng.range(-amplitude, amplitude));
        }
    }

    public void clamp() {
        for (int i = 0; i < COUNT; i++) {
            values[i] = clamp(values[i]);
        }
    }

    /** 欧氏距离，范围 [0, 2√5 ≈ 4.47]。用于"性格相似度"这类软判断。 */
    public double distanceTo(PersonalityVector other) {
        double sum = 0;
        for (int i = 0; i < COUNT; i++) {
            double d = values[i] - other.values[i];
            sum += d * d;
        }
        return Math.sqrt(sum);
    }

    /** 两父母的中点（遗传基线）。 */
    public static PersonalityVector mid(PersonalityVector a, PersonalityVector b) {
        PersonalityVector p = new PersonalityVector();
        for (int i = 0; i < COUNT; i++) {
            p.values[i] = clamp((a.values[i] + b.values[i]) * 0.5);
        }
        return p;
    }

    public double[] toArray() {
        return values.clone();
    }

    public static double clamp(double v) {
        if (Double.isNaN(v)) {
            return 0.0;
        }
        return Math.max(-1.0, Math.min(1.0, v));
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("P[");
        for (Trait t : Trait.values()) {
            if (t.ordinal() > 0) {
                sb.append(' ');
            }
            sb.append(String.format(java.util.Locale.ROOT, "%s=%+.2f", t.name().substring(0, 3), get(t)));
        }
        return sb.append(']').toString();
    }
}
