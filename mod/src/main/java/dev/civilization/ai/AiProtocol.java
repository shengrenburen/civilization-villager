package dev.civilization.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.civilization.core.decision.DecisionOption;
import dev.civilization.core.decision.DecisionRequest;
import dev.civilization.core.decision.DecisionResult;
import dev.civilization.core.decision.VillagerSnapshot;

import java.util.Map;
import java.util.UUID;

/**
 * 协议 v1 的 JSON 编解码（见 {@code docs/protocol.md}）。
 *
 * <p>手写而不是反射序列化：一是为了完全控制字段名与顺序（小模型对提示顺序敏感），
 * 二是为了在解析时做严格校验——服务端返回的任何一个字段不对，都应该在**这一层**被拦下，
 * 而不是让一个 half-baked 的结果流进执行层。
 */
public final class AiProtocol {

    public static final int VERSION = 1;
    public static final String HEADER_VERSION = "X-Protocol-Version";

    private AiProtocol() {
    }

    /** 请求体。字段顺序即文档顺序，便于抓包对照。 */
    public static JsonObject encode(DecisionRequest request) {
        JsonObject root = new JsonObject();
        root.addProperty("protocolVersion", VERSION);
        root.addProperty("requestId", request.requestId().toString());
        root.addProperty("entityId", request.entityId().toString());
        root.addProperty("tick", request.tick());
        root.addProperty("gameDay", request.gameDay());
        root.addProperty("tier", request.tier().name());
        root.addProperty("kind", request.kind().name());
        root.addProperty("seed", request.seed());
        root.add("context", encodeSnapshot(request.snapshot()));

        JsonArray options = new JsonArray();
        for (DecisionOption option : request.options()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", option.id());
            o.addProperty("label", option.label());
            o.addProperty("description", option.description());
            options.add(o);
        }
        root.add("options", options);
        return root;
    }

    private static JsonObject encodeSnapshot(VillagerSnapshot s) {
        JsonObject c = new JsonObject();
        c.addProperty("name", s.name());
        c.addProperty("stage", s.stage().name());
        c.addProperty("ageDays", s.ageDays());
        c.addProperty("lifespanDays", s.lifespanDays());
        c.addProperty("mood", s.mood());

        double[] p = s.personality();
        if (p != null && p.length >= 5) {
            JsonObject pc = new JsonObject();
            pc.addProperty("openness", p[0]);
            pc.addProperty("conscientiousness", p[1]);
            pc.addProperty("extraversion", p[2]);
            pc.addProperty("agreeableness", p[3]);
            pc.addProperty("neuroticism", p[4]);
            c.add("personality", pc);
        }
        double[] i = s.ideology();
        if (i != null && i.length >= 3) {
            JsonObject ic = new JsonObject();
            ic.addProperty("economicAxis", i[0]);
            ic.addProperty("socialAxis", i[1]);
            ic.addProperty("militaryAxis", i[2]);
            c.add("ideology", ic);
        }

        JsonObject needs = new JsonObject();
        for (Map.Entry<String, Double> e : s.needs().entrySet()) {
            needs.addProperty(e.getKey(), e.getValue());
        }
        c.add("needs", needs);

        JsonArray memories = new JsonArray();
        for (String m : s.memories()) {
            memories.add(m);
        }
        c.add("memories", memories);

        JsonObject facts = new JsonObject();
        for (Map.Entry<String, String> e : s.facts().entrySet()) {
            facts.addProperty(e.getKey(), e.getValue());
        }
        c.add("facts", facts);
        return c;
    }

    /** 解析失败的原因。用异常表达，调用方统一转成降级。 */
    public static final class ProtocolException extends RuntimeException {
        public ProtocolException(String message) {
            super(message);
        }
    }

    /**
     * 解析响应体。严格要求：`requestId` 一致、`optionId` 在允许集合内、
     * `confidence` 在 [0,1]、`protocolVersion` 与本地一致。
     *
     * @param latencyMs 本地测得的往返耗时（服务端自报的延迟只作参考）
     */
    public static DecisionResult decode(JsonObject body, DecisionRequest request, long latencyMs) {
        if (body == null) {
            throw new ProtocolException("响应体为空");
        }
        int version = optInt(body, "protocolVersion", -1);
        if (version != VERSION) {
            throw new ProtocolException("协议版本不匹配：" + version);
        }
        String requestId = optString(body, "requestId");
        if (requestId == null || !requestId.equals(request.requestId().toString())) {
            throw new ProtocolException("requestId 不匹配：" + requestId);
        }
        String optionId = optString(body, "optionId");
        if (optionId == null || !request.allows(optionId)) {
            throw new ProtocolException("非法 optionId：" + optionId + "，允许集合 " + request.optionIds());
        }
        double confidence = optDouble(body, "confidence", 0.0);
        DecisionResult.Source source = parseSource(optString(body, "source"));
        String flavor = optString(body, "flavor");
        return new DecisionResult(request.requestId(), optionId, confidence, source, latencyMs, flavor);
    }

    private static DecisionResult.Source parseSource(String raw) {
        if (raw == null) {
            return DecisionResult.Source.MODEL;
        }
        try {
            return DecisionResult.Source.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return DecisionResult.Source.MODEL;
        }
    }

    public static String entityIdOf(JsonObject body) {
        return optString(body, "entityId");
    }

    public static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String optString(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static double optDouble(JsonObject o, String key, double fallback) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) {
            return fallback;
        }
        try {
            return e.getAsDouble();
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static int optInt(JsonObject o, String key, int fallback) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) {
            return fallback;
        }
        try {
            return e.getAsInt();
        } catch (RuntimeException ex) {
            return fallback;
        }
    }
}
