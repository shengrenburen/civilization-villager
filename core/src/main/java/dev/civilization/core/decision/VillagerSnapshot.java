package dev.civilization.core.decision;

import dev.civilization.core.context.VillagerContext;
import dev.civilization.core.life.LifeStage;
import dev.civilization.core.memory.MemoryEntry;
import dev.civilization.core.personality.IdeologyVector;
import dev.civilization.core.personality.PersonalityVector;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 送给模型的"村民档案"快照。刻意做成扁平结构：14M 模型的 256 token 窗口里，
 * 一个嵌套三层的 JSON 就是在浪费上下文。
 *
 * <p>所有字段都是**可安全外传的**：不含坐标、不含玩家名、不含任何能反推存档结构的东西。
 */
public record VillagerSnapshot(
        String name,
        LifeStage stage,
        int ageDays,
        int lifespanDays,
        double mood,
        double[] personality,
        double[] ideology,
        Map<String, Double> needs,
        List<String> memories,
        Map<String, String> facts) {

    /** 记忆条数上限：越少越快，且小模型看多了反而乱。 */
    public static final int MAX_MEMORIES = 6;

    /**
     * 从上下文构建快照。
     *
     * @param facts 由调用方提供的少量关键事实（村庄食物比、威胁度等），键用点号分隔
     */
    public static VillagerSnapshot from(VillagerContext ctx, Map<String, String> facts, int maxMemories) {
        PersonalityVector p = ctx.personality();
        IdeologyVector i = ctx.ideology();
        List<String> memories = new ArrayList<>();
        for (MemoryEntry e : ctx.memory().salient(maxMemories)) {
            memories.add(e.render());
        }
        Map<String, Double> needs = new LinkedHashMap<>(ctx.needs());
        return new VillagerSnapshot(
                ctx.name(),
                ctx.stage(),
                ctx.ageDays(),
                ctx.baseLifespan(),
                round(ctx.mood()),
                p.toArray(),
                new double[]{i.economicAxis(), i.socialAxis(), i.militaryAxis()},
                needs,
                memories,
                facts == null ? Map.of() : new LinkedHashMap<>(facts));
    }

    public static VillagerSnapshot from(VillagerContext ctx) {
        return from(ctx, Map.of(), MAX_MEMORIES);
    }

    private static double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
