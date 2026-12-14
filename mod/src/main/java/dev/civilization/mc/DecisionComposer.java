package dev.civilization.mc;

import dev.civilization.core.context.VillagerContext;
import dev.civilization.core.decision.DecisionKind;
import dev.civilization.core.decision.DecisionOption;
import dev.civilization.core.life.LifeStage;

import java.util.ArrayList;
import java.util.List;

/**
 * 把"当前处境"翻译成"3–8 个候选动作"。这是模型能看到的**世界边界**。
 *
 * <p>关键点：选项由确定性代码生成，模型只做减法（挑一个）。所以哪怕模型完全胡说，
 * 它也不可能让村民去挖一个不存在的方块、或者去攻击盟友——那些动作根本不在候选里。
 *
 * <p>阶段 2 会在这里接上真实资源与职业白名单；阶段 0 的选项集刻意保持最小，
 * 先证明"出生→有判断→死亡"的闭环能跑通。
 */
public final class DecisionComposer {

    private DecisionComposer() {
    }

    /** 日常任务优先级：所有村民每天都会遇到的那几个选择。 */
    public static List<DecisionOption> taskPriority(VillagerContext ctx) {
        List<DecisionOption> options = new ArrayList<>(5);
        LifeStage stage = ctx.stage();
        if (stage == LifeStage.INFANT) {
            return options; // 婴儿不推理
        }
        options.add(new DecisionOption("FARM", "去种地", "补充食物，保证全村不饿肚子"));
        if (stage != LifeStage.CHILD) {
            options.add(new DecisionOption("CHOP_WOOD", "去砍树", "储备木材，为建造做准备"));
            options.add(new DecisionOption("MINE_STONE", "去采石", "储备石料，修墙和造工具都要用"));
        }
        options.add(new DecisionOption("SOCIALIZE", "去看望邻居", "和人待一会儿，比干活更让人踏实"));
        if (stage.isAdultOrElder()) {
            options.add(new DecisionOption("BUILD_WALL", "去修墙", "提高防御，但今天就没空种地了"));
        }
        return options;
    }

    /** 这套选项属于哪种决策类型。 */
    public static DecisionKind taskPriorityKind() {
        return DecisionKind.TASK_PRIORITY;
    }
}
