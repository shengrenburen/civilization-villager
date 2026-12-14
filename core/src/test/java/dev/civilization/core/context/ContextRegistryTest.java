package dev.civilization.core.context;

import dev.civilization.core.personality.IdeologyVector;
import dev.civilization.core.personality.PersonalityVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 注册表的生死账。重点验证"销毁顺序"——死者的声望必须能被读到最后一刻，但之后必须彻底消失。
 */
class ContextRegistryTest {

    private static VillagerContext ctx(String name) {
        return VillagerContext.create(UUID.randomUUID(), name, 1, 0,
                PersonalityVector.zeros(), new IdeologyVector(), 70, null, null);
    }

    @Test
    @DisplayName("注册后可按 UUID 找到")
    void registerAndFind() {
        ContextRegistry registry = new ContextRegistry(10);
        VillagerContext c = ctx("阿蓝");
        assertTrue(registry.register(c));
        assertTrue(registry.find(c.id()).isPresent());
        assertEquals(1, registry.size());
    }

    @Test
    @DisplayName("容量上限：满了之后拒绝注册而不是崩溃")
    void capacityRejects() {
        ContextRegistry registry = new ContextRegistry(2);
        assertTrue(registry.register(ctx("A")));
        assertTrue(registry.register(ctx("B")));
        assertFalse(registry.register(ctx("C")));
        assertEquals(2, registry.size());
    }

    @Test
    @DisplayName("销毁顺序：监听器还能读到声望，之后记忆被清空")
    void destroyOrder() {
        ContextRegistry registry = new ContextRegistry(10);
        VillagerContext c = ctx("老王");
        c.setReputation(0.8);
        c.memory().remember(1, "我记得这件事");
        c.trust().adjust(UUID.randomUUID(), 0.5);
        registry.register(c);

        List<String> observed = new ArrayList<>();
        registry.addListener(new ContextRegistry.Listener() {
            @Override
            public void onDestroying(VillagerContext context, String reason) {
                observed.add("reputation=" + context.reputation() + ",reason=" + reason);
                observed.add("memory=" + context.memory().size());
            }
        });

        registry.destroy(c.id(), "death");

        assertEquals(List.of("reputation=0.8,reason=death", "memory=1"), observed,
                "监听器必须在擦除之前拿到完整状态");
        assertTrue(c.isDestroyed());
        assertEquals(0, c.memory().size(), "死者的记忆必须清空");
        assertEquals(0, c.trust().size(), "死者的信任表必须清空");
        assertTrue(registry.find(c.id()).isEmpty());
    }

    @Test
    @DisplayName("重复销毁是幂等的")
    void destroyTwice() {
        ContextRegistry registry = new ContextRegistry(10);
        VillagerContext c = ctx("小满");
        registry.register(c);
        assertTrue(registry.destroy(c.id(), "death").isPresent());
        assertTrue(registry.destroy(c.id(), "death").isEmpty());
    }

    @Test
    @DisplayName("destroyAll 会把所有人清掉")
    void destroyAll() {
        ContextRegistry registry = new ContextRegistry(10);
        for (int i = 0; i < 5; i++) {
            registry.register(ctx("V" + i));
        }
        registry.destroyAll("server_stop");
        assertEquals(0, registry.size());
    }

    @Test
    @DisplayName("上下文不共享状态：两个人格互不影响")
    void contextsAreIsolated() {
        ContextRegistry registry = new ContextRegistry(10);
        VillagerContext a = ctx("A");
        VillagerContext b = ctx("B");
        registry.register(a);
        registry.register(b);
        a.personality().set(PersonalityVector.Trait.OPENNESS, 0.9);
        assertEquals(0.0, b.personality().openness(), 1e-12);
        a.memory().remember(1, "只有我记得");
        assertEquals(0, b.memory().size());
    }
}
