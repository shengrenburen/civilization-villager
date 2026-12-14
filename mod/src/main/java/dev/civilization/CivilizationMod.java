package dev.civilization;

import dev.civilization.config.CivConfig;
import dev.civilization.mc.CivCommand;
import dev.civilization.mc.VillagerHooks;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/**
 * 模组入口。只做三件事：读配置、挂事件、注册命令。
 *
 * <p>刻意保持极薄：一切逻辑在 {@link CivRuntime} 里，这样未来要把它拆成
 * "核心 + 行业插件"（Folkways 式架构）时，入口不需要动。
 */
public final class CivilizationMod implements ModInitializer {

    public static final String MOD_ID = "livingcivilization";
    private static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        CivConfig config = CivConfig.load();
        Path identityFile = FabricLoader.getInstance().getConfigDir().resolve("living-civilization-identities.json");

        VillagerHooks.register();
        CivCommand.register();

        ServerLifecycleEvents.SERVER_STARTED.register(server -> CivRuntime.start(server, config, identityFile));
        ServerTickEvents.END_SERVER_TICK.register(server ->
                CivRuntime.current().ifPresent(runtime -> runtime.tick(server)));
        ServerLifecycleEvents.SERVER_STOPPING.register(server ->
                CivRuntime.current().ifPresent(runtime -> runtime.stop("server_stop")));

        LOG.info("有智村民 · 自生长文明 已载入（阶段 0：生命周期 + 有限决策闭环）");
    }
}
