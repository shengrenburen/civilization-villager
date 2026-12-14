package dev.civilization.core.decision;

import dev.civilization.core.context.ModelTier;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * 决策服务的统一入口。实现可以是本地启发式、HTTP 小模型服务、或未来的进程内 llama.cpp 绑定。
 *
 * <p>所有实现都必须是**非阻塞**的：一次决策可能花几十毫秒甚至几秒，
 * 绝不能占住服务器 tick。调用方拿 future，在主线程之外等结果，回到主线程再应用。
 */
public interface DecisionService {

    /** 提交一次决策。返回的 future 不得在服务器线程上 join。 */
    CompletableFuture<DecisionResult> decide(DecisionRequest request);

    /** 村民死亡：服务端应删除对应会话（死即焚）。默认什么也不做。 */
    default void onContextDestroyed(UUID entityId) {
    }

    /** 领袖晋升/降级：切换推理池，但保留记忆。默认什么也不做。 */
    default void onContextMigrated(UUID entityId, ModelTier tier) {
    }

    /** 用于日志的服务名。 */
    default String name() {
        return getClass().getSimpleName();
    }

    /** 可用性探测（不做网络阻塞调用）。 */
    default boolean isAvailable() {
        return true;
    }
}
