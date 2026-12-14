# 架构

> 这份文档只写**不变量**与**为什么**。逐字段的接口约定在 [protocol.md](protocol.md)，
> 阶段与验收在 [roadmap.md](roadmap.md)。

## 1. 项目切分

```
living-civilization/
├── core/    纯 Java，零 Minecraft 依赖 —— 性格/意识形态/生命周期/记忆/信任/决策协议
├── mod/     Fabric 1.21.1 模组 —— 事件钩子、世界交互、命令、配置
└── ai-service/  Python FastAPI 推理服务 —— 会话、提示构建、模型后端、降级
```

`core` 是一个**独立的 Gradle 项目**，不是目录约定：它没有 Loom 插件、没有 Minecraft 依赖，
所以任何人往里面 `import net.minecraft...` 都会在编译期失败。这条墙是自动执行的，不靠自觉。

`mod` 把 `core` 的 class 直接打进自己的 jar（玩家只装一个文件）。

## 2. 六条不变量

| # | 不变量 | 机制（谁来保证） |
|---|---|---|
| 1 | 模型只能从给定选项中挑一个 | `DecisionOption` 的 id 白名单 + `DecisionRequest` 构造期校验 + `DecisionRouter` 回程校验 |
| 2 | 一个请求的选项数恒在 3–8 | `DecisionRequest.normalize()` 自动去重/裁剪/补 `ABSTAIN` |
| 3 | 村民死亡后其数据不可再被读写 | `ContextRegistry.destroy()` 先把上下文摘出注册表 → 通知监听器 → 擦除字段；`VillagerContext.isDestroyed()` 之后所有写入路径直接返回 |
| 4 | 模型不可用时系统完整可玩 | `DecisionRouter` 的三级降级（熔断 → 超时 → 非法输出）+ `HeuristicDecisionService` |
| 5 | 上下文不持久化记忆与信任 | `IdentityStore` 只写身份参数；`save()` 遍历 `VillagerContext` 时只取 seed/age/性格/意识形态/寿命 |
| 6 | 服务器 tick 上不做阻塞调用 | 决策走 `CompletableFuture` + 独立守护线程池；结果通过 `server.execute()` 回到主线程 |

## 3. 线程模型

```
[Server Thread]                       [civ-normal-infer]        [civ-leader-infer]
  tick()                                                         
   ├─ 每 1 游戏日：遍历上下文推进年龄     （不跨线程）
   ├─ 每 N tick：dispatchDecisions()
   │      └─ router.decide() ──提交──▶ 单线程串行执行 HTTP POST
   │                                        │  (orTimeout 800ms)
   └─ server.execute(applyDecision) ◀──回调──┘
```

- 两个池各**一个线程**：14M 与 120M 的推理本来就没有并行收益，串行还能天然限流。
- 队列有界（默认 256）：满了直接拒绝并降级，绝不把请求堆成内存泄漏。
- 熔断：连续 3 次失败（超时/非法/连接失败）打开 30 秒，期间不占用队列。
- 所有 `whenComplete` 回调都先检查 `ctx.isDestroyed()`：这是"死人不能说话"的唯一闸门。

## 4. 生命周期与数据流

```
ENTITY_LOAD ──▶ CivRuntime.onVillagerLoaded
                  ├─ 身份参数存在？ ──▶ IdentityStore.restore（年龄/性格延续，记忆清空）
                  └─ 否则新建：找 16 格内两名成年村民当父母（婴儿）→ 遗传 + 噪声
                                   非婴儿则给 21–50 岁的合理起始年龄

tick 每游戏日 ──▶ LifecycleEngine.advanceDay
                  ├─ 年龄+1，跨阶段写记忆
                  ├─ 意识形态漂移 / 信任衰减 / 情绪回归
                  └─ 自然死亡判定 → killVillagerEntity()

AFTER_DEATH ──▶ onVillagerDied → ContextRegistry.destroy(id, "death")
                  ├─ 监听器：DeathInheritance（子女得 20% 声望、学徒得 30% 技能）
                  ├─ IdentityStore.remove（死人不会被复活）
                  ├─ DecisionRouter.onContextDestroyed → DELETE /v1/context/{id}
                  └─ ctx.destroy()：清记忆/信任/技能/子女
```

## 5. 确定性

每个上下文持有一条 SplitMix64 流，种子 = `mix(worldSeed, hash(uuid))`。
这让"涌现"可复现：同一个存档重放，得到同样的性格、同样的漂移、同样的死亡日。
没有这条，任何"社会现象"都无法定位原因，只能归因于玄学。

`IdentityStore` 落盘的是**参数**（seed/age/personality/ideology/lifespan），不是随机流位置，
所以跨会话的后续漂移会从固定种子继续——这是有意的取舍：可复现 vs 跨会话精确续接，前者更重要。

## 6. 性能预算

| 项 | 实测/估算 | 说明 |
|---|---|---|
| 上下文内存 | ~1 KB/村民（含 24 条记忆、64 项信任） | 1000 人约 1 MB |
| 日推进 | 1000 人 × 100 日 ≈ 数毫秒（见 `PopulationSimulationTest` 的 `[perf]` 输出） | 每游戏日一次，不是每 tick |
| 决策调度 | 每 45 秒最多 3 个请求 | 串行队列，与人数无关 |
| 决策请求 JSON | ~1–2 KB | 服务端提示上限 1200 字符（可调） |
| tick 开销 | 每 tick 仅累加计数器 + 每次约 1 次整数比较 | 与村民数无关 |

规模的瓶颈不是 tick，而是**决策吞吐**：45 秒 3 个请求 ≈ 0.067 req/s。
1000 村民全轮一遍需要约 4 小时游戏时间——这恰好是"心智不该每 tick 都不一样"的设计意图，
也是为什么必须有本地启发式兜底（没轮到的村民照常靠规则行动）。

## 7. 与原始方案的差异

见 [design-notes.md](design-notes.md)。最重要的三条：

1. **死亡概率曲线**按锚点重写（原式的 70 岁是 13.8%/日，与它自己标注的 0.5% 矛盾）。
2. **身份参数持久化**：原方案说"上下文不持久化"，但那样每次重启全村归零，生命周期失去意义；
   现在拆成"身份持久化 / 心智不持久化"。
3. **纯逻辑核心拆成独立 Gradle 项目**：原方案没有明确这条边界，但它决定了这个项目能否被测试。
