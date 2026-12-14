package dev.civilization.core.decision;

import dev.civilization.core.context.ModelTier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 决策调度器：把请求送进"串行推理队列"，带上超时、熔断和降级。
 *
 * <p>为什么串行：一个 14M 模型进程同时处理几十个请求只会互相拖慢，且小模型的上下文切换没有意义。
 * 串行队列 + 30–60 秒的决策间隔（由 {@code LifecycleTicker} 控制）才是这个规模的正确形状。
 *
 * <p>熔断规则：连续 3 次失败 → 打开 30 秒，期间直接走本地策略，不再占用队列。
 * 这一步很关键：模型服务挂掉时，玩家不该因为"每个请求都在等超时"而掉 TPS。
 */
public final class DecisionRouter implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger("civilization.router");

    /** 连续失败多少次后熔断。 */
    public static final int BREAKER_THRESHOLD = 3;
    /** 熔断持续时长（毫秒）。 */
    public static final long BREAKER_OPEN_MS = 30_000L;

    private final DecisionService modelService;
    private final HeuristicDecisionService localPolicy;
    private final ThreadPoolExecutor normalQueue;
    private final ThreadPoolExecutor leaderQueue;
    private final long timeoutMs;

    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private final AtomicLong breakerOpenUntil = new AtomicLong();
    private final AtomicLong total = new AtomicLong();
    private final AtomicLong modelHits = new AtomicLong();
    private final AtomicLong fallbacks = new AtomicLong();
    private final AtomicLong timeouts = new AtomicLong();
    private final AtomicLong lastLatencyMs = new AtomicLong();

    public DecisionRouter(DecisionService modelService, long timeoutMs, int queueCapacity) {
        this.modelService = modelService;
        this.localPolicy = new HeuristicDecisionService();
        this.timeoutMs = Math.max(1, timeoutMs);
        int capacity = Math.max(4, queueCapacity);
        // 每池一个线程 = 串行推理；有界队列 = 绝不把请求堆成内存泄漏；拒绝时立刻降级
        this.normalQueue = newQueue("civ-normal-infer", capacity);
        this.leaderQueue = newQueue("civ-leader-infer", capacity);
    }

    private static ThreadPoolExecutor newQueue(String threadName, int capacity) {
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(capacity),
                r -> {
                    Thread t = new Thread(r, threadName);
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    /** 统计快照（{@code /civ status} 用）。 */
    public record Stats(long total, long modelHits, long fallbacks, long timeouts,
                        boolean breakerOpen, boolean modelAvailable, long backlog, long lastLatencyMs) {
        public double modelRate() {
            return total == 0 ? 0.0 : (double) modelHits / total;
        }
    }

    /** 提交决策；永远返回一个会成功的 future（失败已内部降级）。 */
    public CompletableFuture<DecisionResult> decide(DecisionRequest request) {
        total.incrementAndGet();

        if (modelService == null || !modelService.isAvailable()) {
            fallbacks.incrementAndGet();
            return local(request);
        }
        if (isBreakerOpen()) {
            fallbacks.incrementAndGet();
            return local(request);
        }

        ThreadPoolExecutor queue = request.kind().requiresLeaderPool() ? leaderQueue : normalQueue;
        CompletableFuture<DecisionResult> result = new CompletableFuture<>();
        try {
            queue.execute(() -> {
                CompletableFuture<DecisionResult> call;
                try {
                    call = modelService.decide(request);
                } catch (RuntimeException e) {
                    LOG.debug("模型调用同步抛出异常", e);
                    call = CompletableFuture.failedFuture(e);
                }
                call.orTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                        .whenComplete((res, err) -> {
                            if (err != null) {
                                if (err instanceof java.util.concurrent.TimeoutException) {
                                    timeouts.incrementAndGet();
                                }
                                fail();
                                fallbacks.incrementAndGet();
                                result.complete(localChoice(request));
                                return;
                            }
                            String problem = res.validateAgainst(request);
                            if (problem != null) {
                                LOG.warn("模型返回不合格：{}，改走本地策略", problem);
                                fail();
                                fallbacks.incrementAndGet();
                                result.complete(localChoice(request));
                                return;
                            }
                            succeed();
                            modelHits.incrementAndGet();
                            lastLatencyMs.set(res.latencyMs());
                            result.complete(res);
                        });
            });
        } catch (RejectedExecutionException e) {
            fallbacks.incrementAndGet();
            result.complete(localChoice(request));
        }
        return result;
    }

    private CompletableFuture<DecisionResult> local(DecisionRequest request) {
        return CompletableFuture.completedFuture(localChoice(request));
    }

    private DecisionResult localChoice(DecisionRequest request) {
        return new DecisionResult(request.requestId(), localPolicy.choose(request),
                0.0, DecisionResult.Source.FALLBACK, 0L, null);
    }

    public boolean isBreakerOpen() {
        long until = breakerOpenUntil.get();
        return until > 0 && System.currentTimeMillis() < until;
    }

    private void fail() {
        int failures = consecutiveFailures.incrementAndGet();
        if (failures >= BREAKER_THRESHOLD && !isBreakerOpen()) {
            breakerOpenUntil.set(System.currentTimeMillis() + BREAKER_OPEN_MS);
            LOG.warn("模型连续失败 {} 次，熔断 {} 秒，期间全部走本地策略", failures, BREAKER_OPEN_MS / 1000);
        }
    }

    private void succeed() {
        consecutiveFailures.set(0);
        breakerOpenUntil.set(0);
    }

    public void onContextDestroyed(UUID entityId) {
        if (modelService == null) {
            return;
        }
        try {
            modelService.onContextDestroyed(entityId);
        } catch (RuntimeException e) {
            LOG.debug("销毁远端会话失败（忽略）", e);
        }
    }

    public void onContextMigrated(UUID entityId, ModelTier tier) {
        if (modelService == null) {
            return;
        }
        try {
            modelService.onContextMigrated(entityId, tier);
        } catch (RuntimeException e) {
            LOG.debug("迁移远端会话失败（忽略）", e);
        }
    }

    public Stats stats() {
        return new Stats(total.get(), modelHits.get(), fallbacks.get(), timeouts.get(),
                isBreakerOpen(), modelService != null && modelService.isAvailable(),
                normalQueue.getQueue().size() + leaderQueue.getQueue().size(),
                lastLatencyMs.get());
    }

    public HeuristicDecisionService localPolicy() {
        return localPolicy;
    }

    @Override
    public void close() {
        normalQueue.shutdownNow();
        leaderQueue.shutdownNow();
    }
}
