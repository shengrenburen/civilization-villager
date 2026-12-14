package dev.civilization.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 模组配置。首次启动自动写出带注释说明的默认文件，之后按字段读取（缺字段用默认值，不炸）。
 *
 * <p>设计取舍：**所有开关都必须能关掉**。任何一个"为了智能"而不可关闭的子系统，
 * 都会在玩家的整合包里变成不可调试的黑箱。{@code ai.enabled=false} 时必须完整可玩。
 */
public final class CivConfig {

    private static final Logger LOG = LoggerFactory.getLogger("civilization.config");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "living-civilization.json";

    // ---------------------------------------------------------------- 开关

    /** 总开关。关掉后不创建任何上下文（等于原版村民）。 */
    public boolean enabled = true;

    /** 是否允许调用外部推理服务。关掉后一切决策走本地确定性策略。 */
    public boolean aiEnabled = true;

    /** 详细日志（每次决策都打一行）。 */
    public boolean debugLog = false;

    // ---------------------------------------------------------------- 推理服务

    public String aiServiceUrl = "http://127.0.0.1:8765";
    /** 单次决策的客户端超时（毫秒）。服务器 tick 是 50ms，这里给 800ms 已经足够宽松。 */
    public int aiTimeoutMs = 800;
    /** 健康探测间隔（秒）。 */
    public int aiHealthProbeSeconds = 30;

    // ---------------------------------------------------------------- 时间

    /** 多少 tick 算一个游戏日。24000 = 原版一天的时长。 */
    public int ticksPerDay = 24000;
    /**
     * 生命周期时间倍率。1.0 = 正常；调试时设 20 可以一晚上看完一代人的生老病死。
     * 只影响"年龄推进"，不影响原版日夜。
     */
    public double lifespanTimeScale = 1.0;

    // ---------------------------------------------------------------- 规模

    /** 上下文容量上限。超过后新村民没有心智（降级为原版行为），而不是崩溃。 */
    public int maxContexts = 4096;
    /** 推理队列长度（每池）。 */
    public int inferenceQueueSize = 256;

    // ---------------------------------------------------------------- 决策节奏

    /** 每隔多少秒给一个村民发一次决策请求。参考 MineWright 的 30–60 秒。 */
    public int decisionIntervalSeconds = 45;
    /** 每轮最多发几个请求（避免一次性灌满队列）。 */
    public int maxDecisionsPerCycle = 3;

    // ---------------------------------------------------------------- 加载

    public static CivConfig load() {
        Path dir = FabricLoader.getInstance().getConfigDir();
        Path file = dir.resolve(FILE_NAME);
        if (!Files.exists(file)) {
            CivConfig fresh = new CivConfig();
            fresh.save(file);
            LOG.info("已生成默认配置：" + file);
            return fresh;
        }
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            CivConfig loaded = GSON.fromJson(json, CivConfig.class);
            if (loaded == null) {
                return new CivConfig();
            }
            loaded.clamp();
            return loaded;
        } catch (IOException | JsonSyntaxException e) {
            LOG.warn("配置读取失败，使用默认值：{}", file, e);
            return new CivConfig();
        }
    }

    public void save(Path file) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.warn("配置写入失败：{}", file, e);
        }
    }

    /** 把所有可能被手动改坏的值拉回安全区间。 */
    public void clamp() {
        aiTimeoutMs = Math.max(50, Math.min(30_000, aiTimeoutMs));
        aiHealthProbeSeconds = Math.max(5, Math.min(600, aiHealthProbeSeconds));
        ticksPerDay = Math.max(200, ticksPerDay);
        lifespanTimeScale = Math.max(0.1, Math.min(200.0, lifespanTimeScale));
        maxContexts = Math.max(16, Math.min(100_000, maxContexts));
        inferenceQueueSize = Math.max(8, Math.min(8192, inferenceQueueSize));
        decisionIntervalSeconds = Math.max(5, Math.min(3600, decisionIntervalSeconds));
        maxDecisionsPerCycle = Math.max(1, Math.min(64, maxDecisionsPerCycle));
        if (aiServiceUrl == null || aiServiceUrl.isBlank()) {
            aiServiceUrl = "http://127.0.0.1:8765";
        }
        if (aiServiceUrl.endsWith("/")) {
            aiServiceUrl = aiServiceUrl.substring(0, aiServiceUrl.length() - 1);
        }
    }

    public int decisionIntervalTicks() {
        return Math.max(20, decisionIntervalSeconds * 20);
    }
}
