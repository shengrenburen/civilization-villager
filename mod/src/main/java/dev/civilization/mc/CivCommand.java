package dev.civilization.mc;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.civilization.CivRuntime;
import dev.civilization.core.context.VillagerContext;
import dev.civilization.core.decision.DecisionRouter;
import dev.civilization.core.life.LifeStage;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 调试命令 {@code /civ ...}。阶段 0 的全部可观测性都在这里——没有 GUI，
 * 因为一个还没有稳定数据结构的模组不该先做界面。
 */
public final class CivCommand {

    private CivCommand() {
    }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> build(dispatcher));
    }

    private static void build(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(CommandManager.literal("civ")
                .requires(source -> source.hasPermissionLevel(2))
                .then(CommandManager.literal("status").executes(ctx -> status(ctx.getSource())))
                .then(CommandManager.literal("list").executes(ctx -> list(ctx.getSource())))
                .then(CommandManager.literal("inspect")
                        .then(CommandManager.argument("target", EntityArgumentType.entity())
                                .executes(ctx -> inspect(ctx.getSource(),
                                        EntityArgumentType.getEntity(ctx, "target")))))
                .then(CommandManager.literal("advise")
                        .then(CommandManager.argument("target", EntityArgumentType.entity())
                                .executes(ctx -> advise(ctx.getSource(),
                                        EntityArgumentType.getEntity(ctx, "target")))))
                .then(CommandManager.literal("fastforward")
                        .then(CommandManager.argument("days", IntegerArgumentType.integer(1, 10000))
                                .executes(ctx -> fastForward(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "days")))))
        );
    }

    // ---------------------------------------------------------------- status

    private static int status(ServerCommandSource source) {
        Optional<CivRuntime> maybe = CivRuntime.current();
        if (maybe.isEmpty()) {
            source.sendFeedback(() -> Text.literal("§c有智村民未启动（此世界没有运行时）"), false);
            return 0;
        }
        CivRuntime rt = maybe.get();
        DecisionRouter.Stats stats = rt.router().stats();
        source.sendFeedback(() -> Text.literal("§6=== 有智村民 · 自生长文明 ==="), false);
        source.sendFeedback(() -> Text.literal(String.format(Locale.ROOT,
                "§7游戏日§f %d   §7有心智的村民§f %d §7/ 上限§f %d   §7决策在途§f %d",
                rt.gameDay(), rt.registry().size(), rt.config().maxContexts, rt.inFlightDecisions())), false);
        source.sendFeedback(() -> Text.literal(String.format(Locale.ROOT,
                "§7时间倍率§f x%.1f   §7每天§f %d tick   §7决策间隔§f %d 秒",
                rt.config().lifespanTimeScale, rt.config().ticksPerDay, rt.config().decisionIntervalSeconds)), false);
        source.sendFeedback(() -> Text.literal(String.format(Locale.ROOT,
                "§7推理服务§f %s   §7熔断§f %s   §7队列积压§f %d",
                stats.modelAvailable() ? "§a在线" : "§c离线（走本地策略）",
                stats.breakerOpen() ? "§c已打开" : "§a关闭", stats.backlog())), false);
        source.sendFeedback(() -> Text.literal(String.format(Locale.ROOT,
                "§7决策总数§f %d   §7模型命中§f %d §7(%.0f%%)   §7降级§f %d   §7超时§f %d   §7上次延迟§f %dms",
                stats.total(), stats.modelHits(), stats.modelRate() * 100, stats.fallbacks(),
                stats.timeouts(), stats.lastLatencyMs())), false);
        return 1;
    }

    // ---------------------------------------------------------------- list

    private static int list(ServerCommandSource source) {
        Optional<CivRuntime> maybe = CivRuntime.current();
        if (maybe.isEmpty()) {
            return 0;
        }
        List<VillagerContext> all = maybe.get().registry().snapshot();
        if (all.isEmpty()) {
            source.sendFeedback(() -> Text.literal("§7目前没有任何村民拥有心智。"), false);
            return 0;
        }
        all.sort(Comparator.comparingInt(VillagerContext::ageDays).reversed());
        source.sendFeedback(() -> Text.literal("§6村民心智一览（共 " + all.size() + "）"), false);
        int shown = Math.min(all.size(), 30);
        for (int i = 0; i < shown; i++) {
            VillagerContext ctx = all.get(i);
            source.sendFeedback(() -> Text.literal(String.format(Locale.ROOT,
                    "§7- §f%s §8[%s %d日 声望%.2f %s]",
                    ctx.name(), ctx.stage().zhLabel(), ctx.ageDays(), ctx.reputation(),
                    ctx.tier().label())), false);
        }
        if (all.size() > shown) {
            source.sendFeedback(() -> Text.literal("§8…还有 " + (all.size() - shown) + " 人未显示"), false);
        }
        return 1;
    }

    // ---------------------------------------------------------------- inspect

    private static int inspect(ServerCommandSource source, Entity entity) {
        Optional<CivRuntime> maybe = CivRuntime.current();
        if (maybe.isEmpty()) {
            return 0;
        }
        if (!(entity instanceof VillagerEntity)) {
            source.sendError(Text.literal("目标必须是村民。"));
            return 0;
        }
        Optional<VillagerContext> ctx = maybe.get().registry().find(entity.getUuid());
        if (ctx.isEmpty()) {
            source.sendError(Text.literal("这个村民没有心智（可能超出上下文上限或尚未加载）。"));
            return 0;
        }
        for (String line : ctx.get().describe().split("\n")) {
            source.sendFeedback(() -> Text.literal(line), false);
        }
        return 1;
    }

    // ---------------------------------------------------------------- advise

    private static int advise(ServerCommandSource source, Entity entity) {
        Optional<CivRuntime> maybe = CivRuntime.current();
        if (maybe.isEmpty()) {
            return 0;
        }
        if (!(entity instanceof VillagerEntity)) {
            source.sendError(Text.literal("目标必须是村民。"));
            return 0;
        }
        CivRuntime rt = maybe.get();
        Optional<VillagerContext> found = rt.registry().find(entity.getUuid());
        if (found.isEmpty()) {
            source.sendError(Text.literal("这个村民没有心智。"));
            return 0;
        }
        VillagerContext ctx = found.get();
        if (!ctx.stage().permission().usesModel()) {
            source.sendError(Text.literal("§7" + ctx.name() + " 还是" + ctx.stage().zhLabel() + "，这个阶段不参与推理。"));
            return 0;
        }
        rt.requestTaskPriority(ctx);
        source.sendFeedback(() -> Text.literal("§7已向 §f" + ctx.name() + " §7发起一次决策，稍后看日志或 §f/civ inspect§7。"),
                false);
        return 1;
    }

    // ---------------------------------------------------------------- fastforward

    private static int fastForward(ServerCommandSource source, int days) {
        Optional<CivRuntime> maybe = CivRuntime.current();
        if (maybe.isEmpty()) {
            return 0;
        }
        CivRuntime rt = maybe.get();
        int before = rt.registry().size();
        rt.fastForward(days);
        int after = rt.registry().size();
        source.sendFeedback(() -> Text.literal(String.format(Locale.ROOT,
                "§7快进 §f%d §7个游戏日：现有心智 §f%d §7（死亡 §f%d§7），当前第 §f%d §7日",
                days, after, Math.max(0, before - after), rt.gameDay())), true);
        return 1;
    }

    /** 暴露给测试/工具：把 stage 名字转中文。 */
    public static String stageLabel(LifeStage stage) {
        return stage.zhLabel();
    }
}
