package dev.civilization.core.life;

import dev.civilization.core.context.ContextRegistry;
import dev.civilization.core.context.VillagerContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 死亡的知识传承。规则是硬编码的，因为这里**必须**确定：
 * 谁继承多少声望、知识怎么流失，决定了"死亡是否真的造成损失"。
 *
 * <ul>
 *   <li>子女继承死者声望的 20%（父母的名声是遗产的一部分）；</li>
 *   <li>学徒继承职业技能的 30%（师徒制的全部意义）；</li>
 *   <li>意识形态**不继承**：子女的立场只受"家庭环境偏置"影响，主要靠噪声——否则政治会世袭；</li>
 *   <li>风格记忆归村庄（阶段 3），不归个人，死亡不回滚。</li>
 * </ul>
 */
public final class DeathInheritance {

    public static final double REPUTATION_TO_CHILD = 0.20;
    public static final double SKILL_TO_APPRENTICE = 0.30;
    /** 记忆里"村里死了个人"这件事的传播半径与重要度。 */
    public static final double DEATH_WITNESS_RADIUS = 48.0;
    public static final double DEATH_MEMORY_IMPORTANCE = 0.8;

    private DeathInheritance() {
    }

    /** 传承结果，用于日志与调试命令展示。 */
    public record Report(List<String> lines) {
        public static Report empty() {
            return new Report(List.of());
        }
    }

    /**
     * 执行传承。**必须在 {@link VillagerContext#destroy()} 之前调用**。
     *
     * @param dead     死者（此时字段仍可读）
     * @param registry 活人注册表
     * @param gameDay  当前游戏日
     */
    public static Report transfer(VillagerContext dead, ContextRegistry registry, int gameDay) {
        List<String> lines = new ArrayList<>();
        double reputation = dead.reputation();

        // 1) 子女继承声望
        if (reputation > 0 && !dead.childIds().isEmpty()) {
            double share = reputation * REPUTATION_TO_CHILD;
            for (UUID childId : dead.childIds()) {
                Optional<VillagerContext> child = registry.find(childId);
                if (child.isEmpty()) {
                    continue;
                }
                child.get().addReputation(share);
                child.get().memory().rememberWithImportance(gameDay,
                        dead.name() + " 去世了，我会记得他/她", DEATH_MEMORY_IMPORTANCE);
                lines.add(String.format("%s 继承声望 +%.2f", child.get().name(), share));
            }
        }

        // 2) 学徒继承技能：取死者最擅长的一项，传给信任最高且非子女的年轻人（简化版师徒关系）
        String topSkill = dead.skills().entrySet().stream()
                .max(java.util.Map.Entry.comparingByValue())
                .map(java.util.Map.Entry::getKey)
                .orElse(null);
        if (topSkill != null) {
            double skillValue = dead.skill(topSkill);
            Optional<VillagerContext> apprentice = dead.trust().snapshot().entrySet().stream()
                    .filter(e -> e.getValue() > 0.4)
                    .map(e -> registry.find(e.getKey()))
                    .flatMap(Optional::stream)
                    .filter(a -> a.ageDays() < dead.ageDays() && !dead.childIds().contains(a.id()))
                    .findFirst();
            if (apprentice.isPresent() && skillValue > 0) {
                VillagerContext a = apprentice.get();
                double gain = skillValue * SKILL_TO_APPRENTICE;
                a.setSkill(topSkill, a.skill(topSkill) + gain);
                a.memory().rememberWithImportance(gameDay,
                        "师父 " + dead.name() + " 教我的 " + topSkill + " 我一辈子记得", 0.85);
                lines.add(String.format("%s 继承 %s 技能 +%.2f", a.name(), topSkill, gain));
            }
        }

        return new Report(lines);
    }
}
