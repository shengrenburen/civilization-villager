import dev.civilization.ai.HttpDecisionService;
import dev.civilization.core.context.ModelTier;
import dev.civilization.core.decision.DecisionKind;
import dev.civilization.core.decision.DecisionOption;
import dev.civilization.core.decision.DecisionRequest;
import dev.civilization.core.decision.DecisionResult;
import dev.civilization.core.decision.VillagerSnapshot;
import dev.civilization.core.life.LifeStage;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 端到端冒烟：Java 客户端 ↔ Python 推理服务，验证协议 v1 真的能互通。
 *
 * <p>它不启动 Minecraft：只用到 {@code AiProtocol} 与 {@code HttpDecisionService}，
 * 两者都不依赖 Minecraft。这正是把核心逻辑与 MC 解耦的收益之一。
 *
 * <p>用法见 {@code scripts/smoke.ps1}。
 */
public final class ProtocolSmoke {

    public static void main(String[] args) throws Exception {
        String baseUrl = args.length > 0 ? args[0] : "http://127.0.0.1:8765";
        UUID entityId = UUID.randomUUID();

        VillagerSnapshot snapshot = new VillagerSnapshot(
                "冒烟村民",
                LifeStage.ADULT,
                31,
                68,
                0.62,
                new double[]{0.12, 0.47, -0.05, 0.33, -0.21},
                new double[]{-0.18, 0.22, 0.05},
                Map.of("food", 0.31, "safety", 0.78, "belonging", 0.55),
                List.of("d39: 被一只僵尸追过", "d41: 和 Mira 一起修好了东墙"),
                Map.of("village.foodRatio", "1.24"));

        List<DecisionOption> options = List.of(
                DecisionOption.of("CHOP_WOOD", "去砍树", "储备木材，为建造做准备"),
                DecisionOption.of("FARM", "去种地", "补充食物库存"),
                DecisionOption.of("BUILD_WALL", "修城墙", "提高防御，消耗石料"),
                DecisionOption.of("SOCIALIZE", "去看望邻居", "和人待一会儿"));

        DecisionRequest request = DecisionRequest.of(entityId, 12_8400, 42, ModelTier.NORMAL,
                DecisionKind.TASK_PRIORITY, snapshot, options, 1234567L);

        HttpDecisionService service = new HttpDecisionService(baseUrl, 5000);
        System.out.println("[1] POST /v1/decision  → " + request.kind() + "，选项 " + request.optionIds());

        DecisionResult result = service.decide(request).get(8, TimeUnit.SECONDS);
        String problem = result.validateAgainst(request);
        System.out.println("[2] 收到结论：" + result.optionId()
                + " source=" + result.source()
                + " confidence=" + result.confidence()
                + " latency=" + result.latencyMs() + "ms"
                + (result.flavor() == null ? "" : " flavor=\"" + result.flavor() + "\""));

        if (problem != null) {
            System.err.println("[X] 结论不合格：" + problem);
            System.exit(1);
        }

        // 死亡即焚：删除会话并确认记忆不可再被检索
        service.onContextDestroyed(entityId);
        Thread.sleep(500);
        String body = get(baseUrl + "/v1/context/" + entityId);
        System.out.println("[3] DELETE 后 GET /v1/context/{id} → " + body);
        if (!body.contains("\"exists\":false")) {
            System.err.println("[X] 会话未被清除");
            System.exit(1);
        }

        System.out.println("[4] 健康检查 → " + get(baseUrl + "/healthz"));
        System.out.println("OK 协议 v1 互通，且死亡即焚生效");
    }

    private static String get(String url) throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        return response.statusCode() + " " + response.body();
    }
}
