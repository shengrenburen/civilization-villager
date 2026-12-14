package dev.civilization;

import dev.civilization.ai.HttpDecisionService;
import dev.civilization.config.CivConfig;
import dev.civilization.core.context.ContextRegistry;
import dev.civilization.core.context.VillagerContext;
import dev.civilization.core.decision.DecisionKind;
import dev.civilization.core.decision.DecisionOption;
import dev.civilization.core.decision.DecisionRequest;
import dev.civilization.core.decision.DecisionResult;
import dev.civilization.core.decision.DecisionRouter;
import dev.civilization.core.decision.VillagerSnapshot;
import dev.civilization.core.life.DeathInheritance;
import dev.civilization.core.life.LifeStage;
import dev.civilization.core.life.LifecycleEngine;
import dev.civilization.core.life.LifespanModel;
import dev.civilization.core.life.VillageEnvironment;
import dev.civilization.core.personality.IdeologyVector;
import dev.civilization.core.personality.PersonalityFactory;
import dev.civilization.core.personality.PersonalityVector;
import dev.civilization.core.rng.DeterministicRandom;
import dev.civilization.mc.DecisionComposer;
import dev.civilization.persistence.IdentityStore;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Box;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 服务器级运行时：持有上下文注册表、决策调度器、身份存储，并驱动"一天"与"一次决策"。
 *
 * <p>生命周期（与服务器绑定，不与会话绑定）：
 * <pre>
 * SERVER_STARTED  → start()   建注册表、连推理服务、载入身份参数
 * 每 tick          → tick()    推进天、发决策、健康探测
 * SERVER_STOPPING → stop()    落身份参数、销毁全部上下文、关线程池
 * </pre>
 *
 * <p>这个类是**唯一**允许同时看见 Minecraft 与 core 的地方，两边的边界由它守住。
 */
public final class CivRuntime {

    private static final Logger LOG = LoggerFactory.getLogger("civilization");

    /** 推理服务连续失败后，多久再探测一次（毫秒）。 */
    private static final long HEALTH_PROBE_INTERVAL_MS = 30_000L;
    /** 身份参数自动落盘间隔（游戏日）。重启丢一代人是不可接受的，但也不必每天写盘。 */
    private static final int IDENTITY_FLUSH_DAYS = 5;

    private static CivRuntime instance;

    private final CivConfig config;
    private final ContextRegistry registry;
    private final DecisionRouter router;
    private final HttpDecisionService aiService;
    private final IdentityStore identities;
    private final Path identityFile;

    private final List<UUID> decisionRotation = new ArrayList<>();
    private final AtomicInteger inFlight = new AtomicInteger();

    private MinecraftServer server;
    private int gameDay;
    private double dayAccumulator;
    private int decisionAccumulator;
    private int rotationCursor;
    private long lastProbeMillis;
    private boolean stopped;

    private CivRuntime(MinecraftServer server, CivConfig config, Path identityFile) {
        this.server = server;
        this.config = config;
        this.identityFile = identityFile;
        this.identities = new IdentityStore();
        this.identities.load(identityFile);
        this.aiService = config.aiEnabled
                ? new HttpDecisionService(config.aiServiceUrl, config.aiTimeoutMs)
                : null;
        this.router = new DecisionRouter(aiService, config.aiTimeoutMs, config.inferenceQueueSize);
        this.registry = new ContextRegistry(config.maxContexts);
        this.registry.addListener(new ContextRegistry.Listener() {
            @Override
            public void onDestroying(VillagerContext context, String reason) {
                onContextDestroying(context, reason);
            }
        });
    }

    // ---------------------------------------------------------------- 启动 / 停止

    public static CivRuntime start(MinecraftServer server, CivConfig config, Path identityFile) {
        if (instance != null) {
            instance.stop("restart");
        }
        CivRuntime runtime = new CivRuntime(server, config, identityFile);
        instance = runtime;
        LOG.info("有智村民已启动：ai=" + (config.aiEnabled ? config.aiServiceUrl : "关闭")
                + "，时间倍率 x" + config.lifespanTimeScale
                + "，上下文上限 " + config.maxContexts);
        return runtime;
    }

    public static Optional<CivRuntime> current() {
        return Optional.ofNullable(instance);
    }

    public void stop(String reason) {
        if (stopped) {
            return;
        }
        stopped = true;
        try {
            identities.save(identityFile, registry.snapshot());
        } catch (RuntimeException e) {
            LOG.warn("停止时保存身份参数失败", e);
        }
        registry.destroyAll(reason);
        router.close();
        instance = null;
        LOG.info("有智村民已停止（" + reason + "），本次共产生 " + gameDay + " 个游戏日");
    }

    // ---------------------------------------------------------------- 每 tick

    public void tick(MinecraftServer server) {
        if (stopped || !config.enabled) {
            return;
        }
        this.server = server;
        probeHealthIfNeeded();

        double ticksPerDay = config.ticksPerDay / Math.max(0.01, config.lifespanTimeScale);
        dayAccumulator += 1.0;
        while (dayAccumulator >= ticksPerDay) {
            dayAccumulator -= ticksPerDay;
            advanceOneDay();
        }

        decisionAccumulator++;
        if (decisionAccumulator >= config.decisionIntervalTicks()) {
            decisionAccumulator = 0;
            dispatchDecisions();
        }
    }

    private void probeHealthIfNeeded() {
        if (aiService == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastProbeMillis < HEALTH_PROBE_INTERVAL_MS) {
            return;
        }
        lastProbeMillis = now;
        aiService.probeHealth();
    }

    /** 推进一个游戏日：全员老化、漂移、死亡判定。 */
    public void advanceOneDay() {
        gameDay++;
        VillageEnvironment env = VillageEnvironment.idle();
        for (VillagerContext ctx : registry.snapshot()) {
            if (ctx.isDestroyed()) {
                continue;
            }
            LifecycleEngine.DayResult result = LifecycleEngine.advanceDay(ctx, env, gameDay);
            if (result.died()) {
                LOG.info("自然死亡：{} 享年 {} 日（当日死亡概率 {}）", ctx.name(), result.ageDays(),
                        String.format(java.util.Locale.ROOT, "%.2f%%", result.deathChance() * 100));
                killVillagerEntity(ctx.id());
            }
        }
        if (gameDay % IDENTITY_FLUSH_DAYS == 0) {
            identities.save(identityFile, registry.snapshot());
        }
    }

    private void killVillagerEntity(UUID entityId) {
        if (server == null) {
            registry.destroy(entityId, "death");
            return;
        }
        for (ServerWorld world : server.getWorlds()) {
            for (Entity entity : world.iterateEntities()) {
                if (!entity.getUuid().equals(entityId)) {
                    continue;
                }
                if (entity instanceof LivingEntity living && living.isAlive()) {
                    // 走 damage → 死亡事件链，保证 AFTER_DEATH 钩子把上下文销毁、传承一起跑完
                    living.kill();
                }
                return;
            }
        }
        // 实体不在了（区块没加载 / 被外部移除）：直接销毁上下文，避免"留住一个不存在的人"
        registry.destroy(entityId, "death");
    }

    // ---------------------------------------------------------------- 决策

    private void dispatchDecisions() {
        List<VillagerContext> candidates = registry.snapshot();
        if (candidates.isEmpty()) {
            return;
        }
        int size = candidates.size();
        int sent = 0;
        for (int i = 0; i < size && sent < config.maxDecisionsPerCycle; i++) {
            int index = Math.floorMod(rotationCursor++, size);
            VillagerContext ctx = candidates.get(index);
            if (ctx.isDestroyed() || !ctx.stage().permission().usesModel()) {
                continue;
            }
            if (sentDecisionRecently(ctx)) {
                continue;
            }
            if (requestTaskPriority(ctx)) {
                sent++;
            }
        }
    }

    private boolean sentDecisionRecently(VillagerContext ctx) {
        if (ctx.lastDecisionTick() < 0 || server == null) {
            return false;
        }
        return server.getTicks() - ctx.lastDecisionTick() < config.decisionIntervalTicks();
    }

    /** 给一个村民发一次"今天先干什么"的决策请求。返回是否真的发出。 */
    public boolean requestTaskPriority(VillagerContext ctx) {
        List<DecisionOption> options = DecisionComposer.taskPriority(ctx);
        if (options.isEmpty() || ctx.isDestroyed()) {
            return false;
        }
        VillagerEntity entity = findVillager(ctx.id()).orElse(null);
        Map<String, String> facts = factsFor(entity);
        VillagerSnapshot snapshot = VillagerSnapshot.from(ctx, facts, VillagerSnapshot.MAX_MEMORIES);
        DecisionRequest request = DecisionRequest.of(
                ctx.id(),
                server == null ? 0 : server.getTicks(),
                gameDay,
                ctx.tier(),
                DecisionComposer.taskPriorityKind(),
                snapshot,
                options,
                ctx.seed());
        inFlight.incrementAndGet();
        router.decide(request).whenComplete((result, err) -> {
            inFlight.decrementAndGet();
            if (err != null || result == null) {
                return;
            }
            // 回到服务器线程再改世界状态
            MinecraftServer s = server;
            if (s == null) {
                return;
            }
            s.execute(() -> applyDecision(ctx, request, result));
        });
        return true;
    }

    private void applyDecision(VillagerContext ctx, DecisionRequest request, DecisionResult result) {
        if (ctx.isDestroyed() || stopped) {
            return;
        }
        ctx.recordDecision(request.kind().name(), result.optionId(), server == null ? 0 : server.getTicks());
        String label = request.options().stream()
                .filter(o -> o.id().equals(result.optionId()))
                .map(DecisionOption::label)
                .findFirst()
                .orElse(result.optionId());
        ctx.memory().rememberWithImportance(gameDay, "我决定" + label,
                result.source() == DecisionResult.Source.MODEL ? 0.55 : 0.4);
        if (result.source() == DecisionResult.Source.MODEL) {
            ctx.setMood(ctx.mood() + 0.02);
        }
        if (config.debugLog) {
            LOG.info("[决策] {}({}) {} → {} [{} {}ms]", ctx.name(), ctx.stage().zhLabel(),
                    request.kind(), result.optionId(), result.source(), result.latencyMs());
        }
    }

    private Map<String, String> factsFor(VillagerEntity entity) {
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("world.gameDay", String.valueOf(gameDay));
        if (entity != null && !entity.getWorld().isClient()) {
            Box box = entity.getBoundingBox().expand(64.0);
            int population = entity.getWorld().getEntitiesByClass(VillagerEntity.class, box, v -> true).size();
            facts.put("village.population", String.valueOf(population));
        }
        facts.put("mind.active", String.valueOf(registry.size()));
        return facts;
    }

    // ---------------------------------------------------------------- 村民进出

    /**
     * 实体进入世界：有身份参数就恢复，没有就当场生成一个"命中注定的"性格。
     * 婴儿会尝试在附近 16 格内找两名成年村民作为父母，从而真正继承性格与意识形态。
     */
    public void onVillagerLoaded(VillagerEntity villager, ServerWorld world) {
        UUID id = villager.getUuid();
        Optional<VillagerContext> existing = registry.find(id);
        if (existing.isPresent()) {
            existing.get().setName(villager.getName().getString());
            return;
        }
        if (registry.size() >= config.maxContexts) {
            return; // 容量满了：这个村民没有心智，保持原版行为
        }
        VillagerContext ctx = createContext(villager, world, true);
        if (ctx != null) {
            registry.register(ctx);
        }
    }

    private VillagerContext createContext(VillagerEntity villager, ServerWorld world, boolean allowParents) {
        UUID id = villager.getUuid();
        long seed = DeterministicRandom.mix(world.getSeed(), DeterministicRandom.fromString(id.toString()));
        long bornTick = server == null ? 0 : server.getTicks();
        IdentityStore.Identity persisted = identities.get(id);

        if (persisted != null) {
            VillagerContext restored = identities.restore(persisted, nameOf(villager), bornTick);
            LOG.debug("恢复村民心智：{}，{} 日", restored.name(), restored.ageDays());
            return restored;
        }

        DeterministicRandom rng = new DeterministicRandom(seed);
        boolean baby = villager.isBaby();
        VillagerContext father = null;
        VillagerContext mother = null;
        List<VillagerEntity> parents = allowParents && baby ? nearbyAdults(villager) : List.of();
        if (!parents.isEmpty()) {
            father = ensureContext(parents.get(0), world, false);
        }
        if (parents.size() > 1) {
            mother = ensureContext(parents.get(1), world, false);
        }

        PersonalityVector personality = PersonalityFactory.birth(
                father == null ? null : father.personality(),
                mother == null ? null : mother.personality(),
                PersonalityVector.zeros(), // 时代精神属于村庄层，阶段 3 接入
                rng);
        IdeologyVector ideology = IdeologyVector.birth(
                father == null ? new IdeologyVector() : father.ideology(),
                mother == null ? new IdeologyVector() : mother.ideology(),
                new IdeologyVector(),
                rng);

        int lifespan = LifespanModel.generateBaseLifespan(
                father == null ? 70 : father.baseLifespan(),
                mother == null ? 70 : mother.baseLifespan(),
                false, false, rng);

        VillagerContext ctx = VillagerContext.create(id, nameOf(villager), seed, bornTick,
                personality, ideology, lifespan,
                father == null ? null : father.id(),
                mother == null ? null : mother.id());

        if (!baby) {
            // 世界里本来就存在的大人：给一个合理的年龄，而不是让所有人从 0 岁开始
            ctx.setAgeDays(21 + rng.nextInt(30));
        }
        if (father != null) {
            father.addChild(id);
        }
        if (mother != null) {
            mother.addChild(id);
        }
        ctx.memory().rememberWithImportance(0, baby ? "我出生了" : "我醒来，发现自己站在这个村子里", 0.6);
        return ctx;
    }

    private VillagerContext ensureContext(VillagerEntity villager, ServerWorld world, boolean allowParents) {
        Optional<VillagerContext> existing = registry.find(villager.getUuid());
        if (existing.isPresent()) {
            return existing.get();
        }
        VillagerContext created = createContext(villager, world, allowParents);
        if (created != null) {
            registry.register(created);
        }
        return created;
    }

    private List<VillagerEntity> nearbyAdults(VillagerEntity baby) {
        Box box = baby.getBoundingBox().expand(16.0);
        return baby.getWorld().getEntitiesByClass(VillagerEntity.class, box,
                        v -> !v.isBaby() && v.isAlive() && !v.getUuid().equals(baby.getUuid()))
                .stream()
                .sorted(Comparator.comparingDouble(v -> v.squaredDistanceTo(baby)))
                .limit(2)
                .toList();
    }

    /** 实体死亡：销毁上下文（知识传承由监听器完成）。 */
    public void onVillagerDied(UUID entityId) {
        registry.destroy(entityId, "death");
    }

    private void onContextDestroying(VillagerContext context, String reason) {
        if ("death".equals(reason)) {
            DeathInheritance.Report report = DeathInheritance.transfer(context, registry, gameDay);
            if (!report.lines().isEmpty()) {
                LOG.debug("知识传承：{}", String.join("；", report.lines()));
            }
        }
        identities.remove(context.id());
        if (!"server_stop".equals(reason) && !"restart".equals(reason)) {
            router.onContextDestroyed(context.id());
        }
    }

    private Optional<VillagerEntity> findVillager(UUID id) {
        if (server == null) {
            return Optional.empty();
        }
        for (ServerWorld world : server.getWorlds()) {
            for (Entity entity : world.iterateEntities()) {
                if (entity.getUuid().equals(id) && entity instanceof VillagerEntity v) {
                    return Optional.of(v);
                }
            }
        }
        return Optional.empty();
    }

    private static String nameOf(VillagerEntity villager) {
        String name = villager.getName().getString();
        return name == null || name.isBlank() ? "村民" : name;
    }

    // ---------------------------------------------------------------- 调试入口

    public void fastForward(int days) {
        for (int i = 0; i < Math.max(0, Math.min(10_000, days)); i++) {
            advanceOneDay();
        }
    }

    public CivConfig config() {
        return config;
    }

    public ContextRegistry registry() {
        return registry;
    }

    public DecisionRouter router() {
        return router;
    }

    public IdentityStore identities() {
        return identities;
    }

    public int gameDay() {
        return gameDay;
    }

    public int inFlightDecisions() {
        return inFlight.get();
    }

    public boolean isStopped() {
        return stopped;
    }

    /** 领袖晋升（阶段 4 会调用）：换池但要保住记忆。 */
    public void promoteToLeader(VillagerContext ctx) {
        ctx.setLeader(true);
        router.onContextMigrated(ctx.id(), ctx.tier());
    }

    public void demoteFromLeader(VillagerContext ctx) {
        ctx.setLeader(false);
        router.onContextMigrated(ctx.id(), ctx.tier());
    }

    /** 供聊天栏使用的、当前村民阶段的中文名。 */
    public static String stageName(VillagerContext ctx) {
        LifeStage stage = ctx.stage();
        return stage == null ? "?" : stage.zhLabel();
    }
}
