package dev.civilization.persistence;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import dev.civilization.core.context.VillagerContext;
import dev.civilization.core.personality.IdeologyVector;
import dev.civilization.core.personality.PersonalityVector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 身份参数的持久化：**只存"这个人是谁"，不存"这个人想过什么"**。
 *
 * <p>为什么需要它：上下文本身不写入存档（死亡即焚、重启即忘是设计），但如果连年龄和性格都重置，
 * 生命周期就变成了摆设——玩家每次重进游戏，全村人又变回同一天出生。
 *
 * <p>为什么只存这些：记忆、信任表、决策痕迹属于"心智内容"，它们必须随死亡消失。
 * 存下来会让"知识无法完整继承"这一核心机制失效，也会让存档无限膨胀。
 */
public final class IdentityStore {

    private static final Logger LOG = LoggerFactory.getLogger("civilization.identity");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** 一条身份的持久化形态。数组而不是嵌套对象，方便以后加维度时保持向后兼容。 */
    public record Identity(UUID id, long seed, int ageDays, int baseLifespan,
                           double[] personality, double[] ideology,
                           String father, String mother, boolean leader, boolean orphan) {
    }

    private final Map<UUID, Identity> identities = new HashMap<>();

    public void load(Path file) {
        if (file == null || !Files.exists(file)) {
            return;
        }
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Identity[] arr = GSON.fromJson(json, Identity[].class);
            if (arr == null) {
                return;
            }
            for (Identity id : arr) {
                if (id != null && id.id() != null) {
                    identities.put(id.id(), id);
                }
            }
            LOG.info("已载入 {} 份村民身份参数", identities.size());
        } catch (IOException | RuntimeException e) {
            LOG.warn("身份参数读取失败（忽略，按新世界处理）", e);
        }
    }

    public void save(Path file, Collection<VillagerContext> contexts) {
        if (file == null) {
            return;
        }
        try {
            Map<UUID, Identity> merged = new HashMap<>(identities);
            for (VillagerContext ctx : contexts) {
                if (ctx.isDestroyed()) {
                    continue;
                }
                merged.put(ctx.id(), new Identity(
                        ctx.id(), ctx.seed(), ctx.ageDays(), ctx.baseLifespan(),
                        ctx.personality().toArray(),
                        new double[]{ctx.ideology().economicAxis(), ctx.ideology().socialAxis(),
                                ctx.ideology().militaryAxis()},
                        ctx.fatherId() == null ? null : ctx.fatherId().toString(),
                        ctx.motherId() == null ? null : ctx.motherId().toString(),
                        ctx.isLeader(), ctx.isOrphan()));
            }
            this.identities.clear();
            this.identities.putAll(merged);
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(merged.values().toArray(new Identity[0])), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.warn("身份参数写入失败：{}", file, e);
        }
    }

    public Identity get(UUID id) {
        return identities.get(id);
    }

    public void remove(UUID id) {
        identities.remove(id);
    }

    /** 由持久化数据恢复一个上下文（不含记忆与信任——那些已经随上次会话消失）。 */
    public VillagerContext restore(Identity id, String name, long bornTick) {
        PersonalityVector p = PersonalityVector.zeros();
        if (id.personality() != null && id.personality().length >= PersonalityVector.COUNT) {
            for (PersonalityVector.Trait t : PersonalityVector.Trait.values()) {
                p.set(t, id.personality()[t.ordinal()]);
            }
        }
        IdeologyVector ideology = new IdeologyVector();
        if (id.ideology() != null && id.ideology().length >= 3) {
            ideology = new IdeologyVector(id.ideology()[0], id.ideology()[1], id.ideology()[2]);
        }
        VillagerContext ctx = VillagerContext.create(id.id(), name, id.seed(), bornTick,
                p, ideology, id.baseLifespan(),
                id.father() == null ? null : tryUuid(id.father()),
                id.mother() == null ? null : tryUuid(id.mother()));
        ctx.setAgeDays(id.ageDays());
        ctx.setLeader(id.leader());
        ctx.setOrphan(id.orphan());
        return ctx;
    }

    private static UUID tryUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public int size() {
        return identities.size();
    }
}
