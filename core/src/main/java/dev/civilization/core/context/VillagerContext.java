package dev.civilization.core.context;

import dev.civilization.core.life.AgingCurve;
import dev.civilization.core.life.AgingProfile;
import dev.civilization.core.life.LifeStage;
import dev.civilization.core.memory.MemoryEntry;
import dev.civilization.core.memory.MemoryStream;
import dev.civilization.core.personality.IdeologyVector;
import dev.civilization.core.personality.PersonalityVector;
import dev.civilization.core.rng.DeterministicRandom;
import dev.civilization.core.social.TrustTable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 一个村民的心智上下文。**权重共享、上下文独享** —— 不是"每人一个模型实例"，
 * 而是"每人一个推理会话 + 共享模型底座"。
 *
 * <p>生命周期铁律：
 * <ul>
 *   <li>出生创建（见 {@code VillagerHooks}），死亡销毁（{@link #destroy()}）；</li>
 *   <li>不写入存档、不跨会话恢复：死亡即从内存彻底消失，连同记忆与信任表；</li>
 *   <li>{@link #isDestroyed()} 之后任何异步回调都不得再修改它——这是防"诈尸"的唯一开关。</li>
 * </ul>
 *
 * <p>字段都故意保持"小"：几百字节量级，千名村民也只有几百 KB。
 */
public final class VillagerContext {

    /** 每维一生漂移额度的初值（0 表示还没漂移过）。 */
    private final double[] driftBudget = new double[PersonalityVector.COUNT];

    private final UUID id;
    private final long seed;
    private final DeterministicRandom rng;
    private final long bornTick;
    private final long createdAtMillis;

    private final MemoryStream memory;
    private final TrustTable trust;
    private final Map<String, Double> needs = new LinkedHashMap<>();
    private final Map<String, Double> skills = new LinkedHashMap<>();
    private final List<UUID> childIds = new ArrayList<>(2);

    private String name;
    private LifeStage stage;
    private int ageDays;
    private int baseLifespan;
    private PersonalityVector personality;
    private IdeologyVector ideology;
    private ModelTier tier;
    private UUID fatherId;
    private UUID motherId;
    private String groupId;
    private boolean leader;
    private boolean orphan;
    private double mood = 0.5;
    private double reputation;
    private boolean destroyed;

    // 最近一次决策（调试与"看得见的心智"用）
    private String lastDecisionKind;
    private String lastDecisionOption;
    private long lastDecisionTick = -1;
    private long lastDecisionAtMillis;

    private VillagerContext(UUID id, String name, long seed, long bornTick) {
        this.id = id;
        this.name = name == null ? "村民" : name;
        this.seed = seed;
        // 随机流由 (seed, uuid) 共同派生：即使调用方给两个人传了同一个 seed，
        // 也不可能出现"两个村民过着完全相同的人生"这种荒谬情况。
        this.rng = new DeterministicRandom(
                DeterministicRandom.mix(seed, DeterministicRandom.fromString(id.toString())));
        this.bornTick = bornTick;
        this.createdAtMillis = System.currentTimeMillis();
        this.memory = new MemoryStream();
        this.trust = new TrustTable();
        this.stage = LifeStage.atAge(0);
        this.tier = ModelTier.NORMAL;
        this.personality = PersonalityVector.zeros();
        this.ideology = new IdeologyVector();
    }

    /**
     * 出生：创建上下文。父母可为 null（自然生成或召唤出来的村民没有父母）。
     */
    public static VillagerContext create(UUID id, String name, long seed, long bornTick,
                                         PersonalityVector personality, IdeologyVector ideology,
                                         int baseLifespan, UUID fatherId, UUID motherId) {
        VillagerContext ctx = new VillagerContext(id, name, seed, bornTick);
        if (personality != null) {
            ctx.personality = PersonalityVector.copyOf(personality);
        }
        if (ideology != null) {
            ctx.ideology = IdeologyVector.copyOf(ideology);
        }
        ctx.baseLifespan = baseLifespan;
        ctx.fatherId = fatherId;
        ctx.motherId = motherId;
        ctx.needs.put("food", 0.5);
        ctx.needs.put("safety", 0.5);
        ctx.needs.put("belonging", 0.5);
        return ctx;
    }

    // ---------------------------------------------------------------- 身份

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public void setName(String name) {
        if (name != null && !name.isBlank()) {
            this.name = name;
        }
    }

    public long seed() {
        return seed;
    }

    public DeterministicRandom rng() {
        return rng;
    }

    public long bornTick() {
        return bornTick;
    }

    public long createdAtMillis() {
        return createdAtMillis;
    }

    // ---------------------------------------------------------------- 生命

    public int ageDays() {
        return ageDays;
    }

    /** 直接设定年龄（读档/调试用）。会同步阶段。 */
    public void setAgeDays(int ageDays) {
        this.ageDays = Math.max(0, ageDays);
        this.stage = LifeStage.atAge(this.ageDays);
    }

    public LifeStage stage() {
        return stage;
    }

    public int baseLifespan() {
        return baseLifespan;
    }

    public int remainingDays() {
        return Math.max(0, baseLifespan - ageDays);
    }

    public AgingProfile aging() {
        return AgingCurve.of(ageDays);
    }

    /** 年龄 +1 日；阶段变化时返回 true。 */
    public boolean advanceAge() {
        LifeStage before = stage;
        ageDays++;
        stage = LifeStage.atAge(ageDays);
        return stage != before;
    }

    // ---------------------------------------------------------------- 人格 / 意识形态

    public PersonalityVector personality() {
        return personality;
    }

    public IdeologyVector ideology() {
        return ideology;
    }

    /** 一生漂移额度（每维已用多少），由 PersonalityFactory 系列方法读写。 */
    public double[] driftBudget() {
        return driftBudget;
    }

    // ---------------------------------------------------------------- 社会

    public MemoryStream memory() {
        return memory;
    }

    public TrustTable trust() {
        return trust;
    }

    public Map<String, Double> needs() {
        return needs;
    }

    public double need(String key) {
        return needs.getOrDefault(key, 0.5);
    }

    public void setNeed(String key, double value) {
        needs.put(key, Math.max(0.0, Math.min(1.0, value)));
    }

    public Map<String, Double> skills() {
        return skills;
    }

    public double skill(String key) {
        return skills.getOrDefault(key, 0.0);
    }

    public void setSkill(String key, double value) {
        skills.put(key, Math.max(0.0, Math.min(1.0, value)));
    }

    public double reputation() {
        return reputation;
    }

    public void setReputation(double reputation) {
        this.reputation = Math.max(0.0, Math.min(1.0, reputation));
    }

    public void addReputation(double delta) {
        setReputation(this.reputation + delta);
    }

    public double mood() {
        return mood;
    }

    public void setMood(double mood) {
        this.mood = Math.max(0.0, Math.min(1.0, mood));
    }

    public String groupId() {
        return groupId;
    }

    public void setGroupId(String groupId) {
        this.groupId = groupId;
    }

    public boolean isLeader() {
        return leader;
    }

    public void setLeader(boolean leader) {
        this.leader = leader;
        this.tier = leader ? ModelTier.LEADER : ModelTier.NORMAL;
    }

    public ModelTier tier() {
        return tier;
    }

    public void setTier(ModelTier tier) {
        this.tier = tier;
    }

    public boolean isOrphan() {
        return orphan;
    }

    public void setOrphan(boolean orphan) {
        this.orphan = orphan;
    }

    public UUID fatherId() {
        return fatherId;
    }

    public UUID motherId() {
        return motherId;
    }

    public List<UUID> childIds() {
        return childIds;
    }

    public void addChild(UUID child) {
        if (child != null && !childIds.contains(child)) {
            childIds.add(child);
        }
    }

    // ---------------------------------------------------------------- 决策痕迹

    public void recordDecision(String kind, String optionId, long tick) {
        this.lastDecisionKind = kind;
        this.lastDecisionOption = optionId;
        this.lastDecisionTick = tick;
        this.lastDecisionAtMillis = System.currentTimeMillis();
    }

    public String lastDecisionKind() {
        return lastDecisionKind;
    }

    public String lastDecisionOption() {
        return lastDecisionOption;
    }

    public long lastDecisionTick() {
        return lastDecisionTick;
    }

    public long lastDecisionAtMillis() {
        return lastDecisionAtMillis;
    }

    // ---------------------------------------------------------------- 生死

    public boolean isDestroyed() {
        return destroyed;
    }

    /**
     * 死亡即焚：标记销毁、清空记忆与信任表。
     * 调用方必须**先**完成知识传承（继承需要读取声望与技能），再调用本方法。
     */
    public void destroy() {
        if (destroyed) {
            return;
        }
        destroyed = true;
        memory.clear();
        trust.clear();
        skills.clear();
        needs.clear();
        childIds.clear();
        fatherId = null;
        motherId = null;
        groupId = null;
    }

    // ---------------------------------------------------------------- 调试

    /** 多行摘要，给 {@code /civ inspect} 用。死亡后只保留不敏感字段。 */
    public String describe() {
        String[] traitNames = {"开放", "尽责", "外向", "宜人", "神经质"};
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "%s (%s)%n", name, id));
        sb.append(String.format(Locale.ROOT, "  阶段: %s  年龄: %d 日  预期寿命: %d 日  剩余: %d 日%n",
                stage.zhLabel(), ageDays, baseLifespan, remainingDays()));
        sb.append(String.format(Locale.ROOT, "  模型: %s  %s%n", tier.label(),
                leader ? "（领袖）" : ""));
        AgingProfile a = aging();
        sb.append(String.format(Locale.ROOT,
                "  体力 %.2f  工作 %.2f  生命 x%.2f  决策 %.2f  经验 %.2f  教学 %.2f%n",
                a.physicalStrength(), a.workSpeed(), a.maxHealthMultiplier(),
                a.decisionSpeed(), a.experienceBonus(), a.teachingAbility()));
        sb.append("  性格: ");
        for (PersonalityVector.Trait t : PersonalityVector.Trait.values()) {
            sb.append(String.format(Locale.ROOT, "%s%+.2f ", traitNames[t.ordinal()], personality.get(t)));
        }
        sb.append('\n');
        sb.append(String.format(Locale.ROOT, "  意识形态: 经济%+.2f 社会%+.2f 军事%+.2f%n",
                ideology.economicAxis(), ideology.socialAxis(), ideology.militaryAxis()));
        sb.append(String.format(Locale.ROOT, "  声望 %.2f  情绪 %.2f  记忆 %d/%d  信任 %d 人%s%n",
                reputation, mood, memory.size(), memory.capacity(), trust.size(),
                orphan ? "  【孤儿】" : ""));
        if (lastDecisionOption != null) {
            sb.append(String.format(Locale.ROOT, "  最近决策: %s → %s（tick %d）%n",
                    lastDecisionKind, lastDecisionOption, lastDecisionTick));
        }
        List<MemoryEntry> recent = memory.salient(3);
        for (MemoryEntry e : recent) {
            sb.append("  · ").append(e.render()).append('\n');
        }
        return sb.toString();
    }
}
