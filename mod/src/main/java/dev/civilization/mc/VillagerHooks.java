package dev.civilization.mc;

import dev.civilization.CivRuntime;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.entity.passive.VillagerEntity;

/**
 * 事件钩子。**不 mixin、不覆盖任何原版方法**——全部通过 Fabric 事件注入。
 *
 * <p>为什么坚持这一点：覆盖 {@code VillagerEntity.tick()} 之类的核心方法是模组冲突的头号来源，
 * 而且一旦和别的村民 AI 模组同装，两边的覆盖顺序不可控。用事件钩子意味着
 * "别人不装我就独大，别人装了我最多是失效"，而不是"两边一起崩"。
 */
public final class VillagerHooks {

    private VillagerHooks() {
    }

    public static void register() {
        // 进入世界：出生（含幼崽）或区块重新加载都会走这里
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof VillagerEntity villager && !world.isClient()) {
                CivRuntime.current().ifPresent(runtime -> runtime.onVillagerLoaded(villager, world));
            }
        });

        // 死亡：销毁上下文。此时刻意"先摘表再擦除"，所以还能读到死者的声望与子女
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> {
            if (entity instanceof VillagerEntity villager) {
                CivRuntime.current().ifPresent(runtime -> runtime.onVillagerDied(villager.getUuid()));
            }
        });
    }
}
