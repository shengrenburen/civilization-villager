# 心智协议 v1（Java 模组 ↔ Python 推理服务）

阶段 0 的唯一跨进程契约。**任何一侧改动都必须同步本文件。**

- 传输：HTTP/1.1 + JSON（UTF-8），本地回环 `http://127.0.0.1:8765`
- 版本：`X-Protocol-Version: 1`（服务端在响应头回显；不匹配时 Java 侧直接走降级路径）
- 语义铁律：**服务端只允许在请求给出的 `options` 中选一个 `id` 返回**。服务端没有权限创造新选项、没有权限返回自由文本给执行层（自由文本只能放在 `flavor` 表现层字段，模组不据此行动）。
- 失败即降级：任何超时 / 非 2xx / 非法 `optionId` / 字段缺失，Java 侧一律使用确定性本地策略，不允许阻塞 tick。

---

## 1. `POST /v1/decision`

### 请求

```json
{
  "protocolVersion": 1,
  "requestId": "5f0c9d0e-6a4f-4a0f-9a2e-1c3b4d5e6f70",
  "entityId": "00000000-0000-0000-0000-000000000000",
  "tick": 128400,
  "gameDay": 42,
  "tier": "NORMAL",
  "kind": "TASK_PRIORITY",
  "seed": -8123423421,
  "context": {
    "name": "Alan",
    "stage": "ADULT",
    "ageDays": 31,
    "lifespanDays": 68,
    "mood": 0.62,
    "personality": {
      "openness": 0.12,
      "conscientiousness": 0.47,
      "extraversion": -0.05,
      "agreeableness": 0.33,
      "neuroticism": -0.21
    },
    "ideology": {
      "economicAxis": -0.18,
      "socialAxis": 0.22,
      "militaryAxis": 0.05
    },
    "needs": { "food": 0.31, "safety": 0.78, "belonging": 0.55 },
    "memories": [
      "day 39: 被一只僵尸追过",
      "day 41: 和 Mira 一起修好了东墙"
    ],
    "facts": {
      "village.foodRatio": "1.24",
      "village.threatLevel": "0.10"
    }
  },
  "options": [
    { "id": "CHOP_WOOD", "label": "去砍树", "description": "储备木材，为建造做准备" },
    { "id": "FARM", "label": "去种地", "description": "补充食物库存" },
    { "id": "BUILD_WALL", "label": "修城墙", "description": "提高防御，消耗石料" }
  ]
}
```

字段约束（服务端必须校验，违反 → `400`）：

| 字段 | 约束 |
|---|---|
| `protocolVersion` | 必须为 `1` |
| `requestId` / `entityId` | 非空字符串（UUID） |
| `tier` | `NORMAL` \| `LEADER` |
| `kind` | 见下表 |
| `context.stage` | `INFANT` \| `CHILD` \| `TEEN` \| `ADULT` \| `ELDER` |
| `context.personality.*` | `[-1, 1]` |
| `context.ideology.*` | `[-1, 1]` |
| `options` | **3–8 项**，`id` 非空且互不重复，`label` 非空 |
| `options[].id` | 仅 `[A-Z0-9_]{1,48}` |

`kind` 与允许的 `tier`、选项数量：

| kind | 语义 | 允许 tier | 选项数 |
|---|---|---|---|
| `TASK_PRIORITY` | 先干哪件活 | NORMAL | 3–5 |
| `TOOL_CRAFT_ORDER` | 先造什么工具 | NORMAL | 2–4 → 见注 |
| `LOCAL_TACTIC` | 局部战术 | NORMAL | 2–4 → 见注 |
| `STYLE_FORK` | 建筑风格岔路 | NORMAL | 2–3 → 见注 |
| `TRADE_ACTION` | 买 / 卖 / 观望 | NORMAL | 3 |
| `RESOURCE_DECREE` | 本季度建设优先级 | LEADER | 3–5 |
| `DIPLOMACY` | 外交动作 | LEADER | 3–5 |
| `INSTITUTION_VOTE` | 制度提案表决 | LEADER | 2–3 → 见注 |
| `WAR_COUNCIL` | 战争与和平 | LEADER | 3–4 |

> 注：协议层统一接受 **3–8 项**（`protocolVersion 1` 的硬边界）。上表里 2–4 项的场景在 Java 侧会补齐一个显式的 `ABSTAIN`（弃权）选项凑到 3 项，这样"弃权"永远是合法答案，模型不会因为选项太少被迫乱选。

### 响应

```json
{
  "protocolVersion": 1,
  "requestId": "5f0c9d0e-6a4f-4a0f-9a2e-1c3b4d5e6f70",
  "optionId": "FARM",
  "confidence": 0.71,
  "source": "MODEL",
  "latencyMs": 43,
  "flavor": "今天该先填饱肚子。"
}
```

| 字段 | 约束 |
|---|---|
| `requestId` | 必须与请求一致，否则 Java 侧判为不合格 |
| `optionId` | 必须 ∈ 请求 `options[].id`，否则判为不合格 |
| `confidence` | `[0, 1]`，仅用于日志与可选的平局打破，不参与硬决策 |
| `source` | `MODEL` \| `FALLBACK` \| `HEURISTIC` |
| `flavor` | 可选，纯表现层文本（≤120 字），执行层忽略 |

错误码：

| 状态码 | 含义 | Java 侧行为 |
|---|---|---|
| `400` | 请求不合法（校验失败） | 视为 bug，记日志，走降级 |
| `404` | 上下文不存在（仅 `GET`/`DELETE`） | 视为已销毁 |
| `409` | `requestId` 重复且结论不同 | 采用先到者结论，记日志 |
| `422` | 模型输出无法被约束成合法选项（重试后仍失败） | 走降级 |
| `503` | 模型后端不可用 / 队列已满 / 熔断中 | 走降级 |
| `504` | 推理超时 | 走降级 |

---

## 2. 上下文生命周期

| 方法 | 路径 | 说明 |
|---|---|---|
| `DELETE` | `/v1/context/{entityId}` | **死亡即焚**：删除该村民的会话（记忆、对话历史、缓存），返回 `204`；不存在也返回 `204`（幂等） |
| `GET` | `/v1/context/{entityId}` | 调试用：返回会话元信息（`exists`、`turns`、`createdAt`、`lastUsedAt`），**不含**原始记忆正文 |
| `GET` | `/v1/contexts` | 调试用：`{"count": n, "ids": [...]}` |
| `POST` | `/v1/context/{entityId}/migrate` | 领袖晋升/降级：`{"tier":"LEADER"}`，原地保留记忆，只切换后端路由。返回 `200` |

铁律：模组从不把上下文发给服务端做持久化；`DELETE` 之后服务端不得保留任何该 `entityId` 的可检索痕迹（只允许留一条不含记忆内容的审计计数）。

---

## 3. 运维端点

| 方法 | 路径 | 返回 |
|---|---|---|
| `GET` | `/healthz` | `{"status":"ok","backend":"echo","sessions":12,"queueDepth":0,"modelReady":false}` |
| `GET` | `/v1/stats` | 调用计数、降级计数、平均延迟、各 kind 命中分布（调试与性能预算核对用） |

---

## 4. 降级规则（两侧都必须实现）

1. 服务未启动 / 连接被拒 → Java 侧不重试超过 1 次，直接本地策略，指数退避最多 30s 后再探。
2. 单次请求超时（默认 800ms，可配）→ 本地策略；连续失败 3 次打开熔断 30s。
3. 服务端模型不可用 → 服务端自己先降级为"确定性启发式"，返回 `source:"HEURISTIC"`；只有连启发式都无法给出合法选项时才 `503`。
4. 模组侧关闭 `ai.enabled` → 不发起任何请求，全量本地策略；**游戏必须在完全没有模型的情况下完整可玩**（这是可回归的验收项）。
