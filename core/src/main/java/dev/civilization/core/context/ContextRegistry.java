package dev.civilization.core.context;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 全部村民上下文的注册表。唯一持有者，唯一销毁者。
 *
 * <p>并发模型：服务器线程负责创建/销毁，异步决策回调只读 id 并检查 {@link VillagerContext#isDestroyed()}。
 * 销毁顺序被写死为"先摘出注册表 → 再通知监听器 → 最后擦除字段"，
 * 这样任何正在排队的决策请求都拿不到一个"半死"的上下文。
 */
public final class ContextRegistry {

    /** 上下文进出注册表的监听器（阶段 3 的村庄/选举层会挂在这里）。 */
    public interface Listener {
        default void onCreated(VillagerContext context) {
        }

        /** 在 {@link VillagerContext#destroy()} **之前**调用，此时声望/技能/子女仍可读。 */
        default void onDestroying(VillagerContext context, String reason) {
        }
    }

    private final Map<UUID, VillagerContext> contexts = new ConcurrentHashMap<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final int capacity;

    public ContextRegistry(int capacity) {
        this.capacity = capacity;
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    public int capacity() {
        return capacity;
    }

    /**
     * 注册一个新生上下文。
     *
     * @return false 表示已达容量上限（调用方应走"旧村民没有心智"的降级路径，而不是爆内存）
     */
    public boolean register(VillagerContext context) {
        if (contexts.size() >= capacity) {
            return false;
        }
        if (contexts.putIfAbsent(context.id(), context) != null) {
            return false;
        }
        for (Listener l : listeners) {
            l.onCreated(context);
        }
        return true;
    }

    public Optional<VillagerContext> find(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        VillagerContext ctx = contexts.get(id);
        if (ctx == null || ctx.isDestroyed()) {
            return Optional.empty();
        }
        return Optional.of(ctx);
    }

    public boolean contains(UUID id) {
        return find(id).isPresent();
    }

    public int size() {
        return contexts.size();
    }

    /**
     * 销毁：摘表 → 通知 → 擦除。返回被销毁的上下文（供调用方写日志），不存在则 empty。
     */
    public Optional<VillagerContext> destroy(UUID id, String reason) {
        if (id == null) {
            return Optional.empty();
        }
        VillagerContext removed = contexts.remove(id);
        if (removed == null) {
            return Optional.empty();
        }
        for (Listener l : listeners) {
            l.onDestroying(removed, reason == null ? "unknown" : reason);
        }
        removed.destroy();
        return Optional.of(removed);
    }

    public Collection<VillagerContext> all() {
        return contexts.values();
    }

    public List<VillagerContext> snapshot() {
        return new ArrayList<>(contexts.values());
    }

    /** 服务器停止：全部擦除。不做任何"保存"，因为上下文本来就不该持久化。 */
    public void destroyAll(String reason) {
        for (UUID id : new ArrayList<>(contexts.keySet())) {
            destroy(id, reason);
        }
    }
}
