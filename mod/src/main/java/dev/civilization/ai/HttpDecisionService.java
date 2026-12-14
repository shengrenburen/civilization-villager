package dev.civilization.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.civilization.core.context.ModelTier;
import dev.civilization.core.decision.DecisionRequest;
import dev.civilization.core.decision.DecisionResult;
import dev.civilization.core.decision.DecisionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * 通过 HTTP 调用本地小模型服务（协议 v1）。
 *
 * <p>这里只做**传输**与**校验**，不做任何降级决策——降级是 {@code DecisionRouter} 的事。
 * 这样的分工让"模型坏了"这一个事实只有一处判断逻辑。
 *
 * <p>线程模型：所有调用都是异步的（{@code HttpClient.sendAsync}），绝不在服务器线程上阻塞。
 */
public final class HttpDecisionService implements DecisionService {

    private static final Logger LOG = LoggerFactory.getLogger("civilization.ai");
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(500))
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    private final String baseUrl;
    private final long requestTimeoutMs;
    private volatile boolean available = true;
    private volatile long lastProbeMillis;

    public HttpDecisionService(String baseUrl, long requestTimeoutMs) {
        this.baseUrl = baseUrl;
        this.requestTimeoutMs = requestTimeoutMs;
    }

    @Override
    public String name() {
        return "http:" + baseUrl;
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    @Override
    public CompletableFuture<DecisionResult> decide(DecisionRequest request) {
        long started = System.nanoTime();
        HttpRequest http;
        try {
            http = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/decision"))
                    .timeout(Duration.ofMillis(requestTimeoutMs))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header(AiProtocol.HEADER_VERSION, String.valueOf(AiProtocol.VERSION))
                    .POST(HttpRequest.BodyPublishers.ofString(
                            AiProtocol.encode(request).toString(), StandardCharsets.UTF_8))
                    .build();
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }

        return CLIENT.sendAsync(http, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenApply(response -> {
                    long latency = (System.nanoTime() - started) / 1_000_000L;
                    int status = response.statusCode();
                    if (status != 200) {
                        throw new AiProtocol.ProtocolException("HTTP " + status + "：" + abbreviate(response.body()));
                    }
                    available = true;
                    JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
                    return AiProtocol.decode(body, request, latency);
                })
                .exceptionallyCompose(err -> {
                    Throwable cause = unwrap(err);
                    if (cause instanceof java.net.ConnectException
                            || cause instanceof java.net.http.HttpConnectTimeoutException) {
                        available = false;
                    }
                    LOG.debug("决策请求失败", cause);
                    return CompletableFuture.failedFuture(cause);
                });
    }

    /** 死亡即焚：删除远端会话。失败无所谓——会话有 TTL 兜底。 */
    @Override
    public void onContextDestroyed(UUID entityId) {
        HttpRequest http;
        try {
            http = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/context/" + entityId))
                    .timeout(Duration.ofSeconds(3))
                    .DELETE()
                    .build();
        } catch (RuntimeException e) {
            return;
        }
        CLIENT.sendAsync(http, HttpResponse.BodyHandlers.discarding())
                .exceptionally(err -> {
                    LOG.debug("删除远端会话失败（忽略）：{}", entityId, unwrap(err));
                    return null;
                });
    }

    @Override
    public void onContextMigrated(UUID entityId, ModelTier tier) {
        JsonObject payload = new JsonObject();
        payload.addProperty("tier", tier.name());
        HttpRequest http;
        try {
            http = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/context/" + entityId + "/migrate"))
                    .timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                    .build();
        } catch (RuntimeException e) {
            return;
        }
        CLIENT.sendAsync(http, HttpResponse.BodyHandlers.discarding())
                .exceptionally(err -> {
                    LOG.debug("迁移远端会话失败（忽略）：{}", entityId, unwrap(err));
                    return null;
                });
    }

    /** 异步健康探测。由 ticker 每隔 N 秒调一次，绝不阻塞。 */
    public void probeHealth() {
        long now = System.currentTimeMillis();
        if (now - lastProbeMillis < 5_000L) {
            return;
        }
        lastProbeMillis = now;
        HttpRequest http;
        try {
            http = HttpRequest.newBuilder(URI.create(baseUrl + "/healthz"))
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
        } catch (RuntimeException e) {
            available = false;
            return;
        }
        CLIENT.sendAsync(http, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .whenComplete((response, err) -> {
                    boolean ok = err == null && response.statusCode() == 200;
                    if (ok != available) {
                        available = ok;
                        LOG.info("推理服务{}：{}", ok ? "已连接" : "不可达，全部走本地策略", baseUrl);
                    }
                });
    }

    public String baseUrl() {
        return baseUrl;
    }

    private static Throwable unwrap(Throwable t) {
        Throwable cur = t;
        while ((cur instanceof CompletionException || cur instanceof java.util.concurrent.ExecutionException)
                && cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur;
    }

    private static String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= 200 ? s : s.substring(0, 200) + "...";
    }
}
