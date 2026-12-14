# Directory structure

> 每个文件一行说明。想知道"从哪读起"，跳到本文末的 [Suggested reading order](#suggested-reading-order)。

```
living-civilization/
├── README.md                     # 项目门面：定位、架构、验证结果、已知问题、路线图
├── LICENSE                       # MIT
├── CHANGELOG.md                  # 版本变更记录（0.1.0-phase0）
├── CONTRIBUTING.md               # 构建/测试/代码风格/PR 约定
├── .gitignore                    # Java + Minecraft + Python + IDE 忽略规则
├── settings.gradle               # 子项目声明：core、mod
├── build.gradle                  # 聚合构建 + ai-service 打包任务
├── gradle.properties             # 版本锁定：MC 1.21.1 / Yarn / Fabric / Gradle
├── gradlew, gradlew.bat          # Gradle Wrapper（固定 8.7，勿升级，见 design-notes §6.2）
├── gradle/wrapper/
│   ├── gradle-wrapper.jar
│   └── gradle-wrapper.properties
│
├── .github/
│   ├── workflows/build.yml       # CI：Java 构建 + 测试；Python 测试
│   └── ISSUE_TEMPLATE/
│       ├── bug_report.md         # 要求附 /civ status 输出与种子
│       └── feature_request.md
│
├── core/                         # 纯 Java 逻辑核心（没有 Loom、没有 Minecraft 依赖）
│   ├── build.gradle              # java 插件 + testPlain（绕开 Gradle argfile 的测试任务）
│   └── src/
│       ├── main/java/dev/civilization/core/
│       │   ├── rng/
│       │   │   └── DeterministicRandom.java      # SplitMix64；每个村民一条独立流（mix(seed, uuid)）
│       │   ├── personality/
│       │   │   ├── PersonalityVector.java        # 五维性格，[-1,1]，含 Trait 枚举与距离函数
│       │   │   ├── PersonalityFactory.java       # 出生生成、回归均值、一生漂移预算、孤儿创伤
│       │   │   └── IdeologyVector.java           # 三维意识形态 + 余弦相似度 + 每日漂移
│       │   ├── life/
│       │   │   ├── LifeStage.java                # 五阶段 + 模型权限 + 提名/投票年龄门槛
│       │   │   ├── AgingProfile.java             # 某一年龄的能力剖面（record）
│       │   │   ├── AgingCurve.java               # 分段平滑衰老曲线（体力/决策/经验/教学/声望抗衰减）
│       │   │   ├── LifespanModel.java            # 寿命生成、自然死亡概率、生育率、战斗阵亡率
│       │   │   ├── LifecycleEngine.java          # 推进一天：老化→漂移→衰减→死亡判定
│       │   │   ├── VillageEnvironment.java       # 生命周期引擎消费的世界快照（不碰 MC）
│       │   │   └── DeathInheritance.java         # 死亡传承：子女 20% 声望、学徒 30% 技能
│       │   ├── memory/
│       │   │   ├── MemoryEntry.java              # 一条一句话记忆（≤120 字，可渲染成 d42: ...）
│       │   │   └── MemoryStream.java             # 有界记忆流，按"重要度 - 年龄"淘汰
│       │   ├── social/
│       │   │   └── TrustTable.java               # 有向信任表，社会层唯一的原始数据
│       │   ├── context/
│       │   │   ├── VillagerContext.java          # 一个村民的心智：身份/状态/随机流/生死开关
│       │   │   ├── ContextRegistry.java          # 注册表：摘表→通知→擦除（防诈尸）
│       │   │   └── ModelTier.java                # NORMAL(14M) / LEADER(120M)
│       │   └── decision/
│       │       ├── DecisionKind.java             # 9 种决策类型，各自允许的层级与选项数
│       │       ├── DecisionOption.java           # 选项：id 白名单 + ABSTAIN
│       │       ├── DecisionRequest.java          # 构造期强制 3–8 个唯一合法 id
│       │       ├── DecisionResult.java           # 回程校验：requestId 一致 + optionId 合法
│       │       ├── DecisionService.java          # 异步决策接口（future，不许阻塞 tick）
│       │       ├── HeuristicDecisionService.java # 本地确定性策略：需求紧迫度 × 人格契合 × 噪声
│       │       ├── DecisionRouter.java           # 串行队列 + 超时 + 熔断 + 降级
│       │       └── VillagerSnapshot.java         # 送给模型的扁平档案（≤6 条记忆）
│       └── test/java/dev/civilization/
│           ├── core/personality/PersonalityFactoryTest.java   # 遗传/回归/漂移预算/孤儿创伤方向
│           ├── core/life/AgingCurveTest.java                  # 峰值位置、单调性、阶段边界
│           ├── core/life/LifespanModelTest.java               # 寿命区间、70/80/85 岁死亡锚点
│           ├── core/life/LifecycleEngineTest.java             # 跨阶段、自然死亡、已销毁免疫
│           ├── core/life/PopulationSimulationTest.java        # 500 人 130 天蒙特卡洛 + 性能冒烟
│           ├── core/context/ContextRegistryTest.java          # 销毁顺序、容量、上下文隔离
│           ├── core/decision/DecisionRequestTest.java         # 补齐 ABSTAIN、去重、裁剪、非法 id
│           ├── core/decision/HeuristicDecisionServiceTest.java# 永远合法、可复现、饥饿时倾向种地
│           ├── core/memory/MemoryStreamTest.java              # 淘汰策略、截断、清空
│           ├── core/social/TrustTableTest.java                # 钳制、衰减、上限、强关系查询
│           └── testkit/JUnitRunner.java                       # 自带 JUnit 启动器（绕开 Gradle worker）
│
├── mod/                          # Fabric 1.21.1（唯一看得见 Minecraft 的项目）
│   ├── build.gradle              # Loom 1.6.12；core 的 class 打进同一个 jar
│   └── src/main/
│       ├── resources/fabric.mod.json     # mod 元数据：id=livingcivilization，依赖 fabric-api
│       └── java/dev/civilization/
│           ├── CivilizationMod.java      # 入口：读配置、注册钩子与命令、绑定服务器生命周期
│           ├── CivRuntime.java           # 运行时：唯一同时看见 MC 与 core 的类（tick/决策/生死）
│           ├── ai/
│           │   ├── AiProtocol.java       # 协议 v1 编解码 + 严格校验（手写 JSON，不反射）
│           │   └── HttpDecisionService.java # java.net.http 异步客户端 + 健康探测 + 会话销毁
│           ├── config/CivConfig.java     # JSON 配置，自动生成，所有开关都可关
│           ├── mc/
│           │   ├── VillagerHooks.java    # ENTITY_LOAD / AFTER_DEATH —— 零 mixin
│           │   ├── DecisionComposer.java # 处境 → 3–8 个候选动作（按生命阶段收窄）
│           │   └── CivCommand.java       # /civ status|list|inspect|advise|fastforward
│           └── persistence/
│               └── IdentityStore.java    # 只存身份参数（年龄/性格/寿命），记忆永不落盘
│
├── ai-service/                   # Python 推理服务（协议 v1 的服务端实现）
│   ├── requirements.txt          # fastapi / uvicorn / pydantic / httpx / pytest（已锁版本）
│   ├── pytest.ini
│   ├── run.ps1                   # 一键启动，支持 -Backend ollama -Model qwen2.5:0.5b
│   ├── README.md                 # 启动、后端切换、协议实现细节与降级语义
│   ├── app/
│   │   ├── main.py               # 7 个端点：decision / context(CRUD) / migrate / healthz / stats
│   │   ├── settings.py           # 环境变量配置（超时、会话 TTL、队列、提示长度）
│   │   ├── schemas.py            # 协议 v1 的 pydantic 镜像（严格校验）
│   │   ├── sessions.py           # 每 UUID 一个会话；TTL + LRU；delete 后记忆不可检索
│   │   ├── prompt.py             # 提示构建：按"档案→记忆→事实"裁剪，保住选项与铁律
│   │   ├── engine.py             # 单线程串行推理 + 重试 + 确定性启发式降级 + 统计
│   │   └── backends/
│   │       ├── base.py           # 后端接口
│   │       ├── echo.py           # 确定性后端（无模型也能跑通协议）
│   │       ├── ollama.py         # POST /api/chat，format=json
│   │       └── openai.py         # POST /v1/chat/completions（llama.cpp server 兼容）
│   └── tests/                    # 54 个用例：API、会话、引擎、提示、后端、配置
│
├── scripts/
│   ├── smoke.ps1                 # 端到端冒烟：起服务→编译→运行→收尾
│   └── smoke/ProtocolSmoke.java  # 真实 HTTP 往返 + 死亡即焚验证（不需要启动游戏）
│
└── docs/
    ├── protocol.md               # 模组 ↔ 推理服务的 HTTP 契约 v1（逐字段约束、错误码、降级）
    ├── architecture.md           # 不变量、线程模型、数据流、性能预算、与方案的差异
    ├── roadmap.md                # 阶段 0–5 的验收清单与当前进度
    ├── design-notes.md           # 设计核对：哪里改了、为什么改、踩了哪些坑
    ├── design-philosophy.md      # 21 章设计哲学的工程摘要（含实现状态标注）
    └── directory-structure.md    # 本文件
```

## Suggested reading order

1. [`README.md`](../README.md) — what it is and why.
2. [`docs/architecture.md`](architecture.md) — the five invariants and the threading model.
3. [`core/.../VillagerContext.java`](../core/src/main/java/dev/civilization/core/context/VillagerContext.java)
   + [`ContextRegistry.java`](../core/src/main/java/dev/civilization/core/context/ContextRegistry.java) — the mind and its death.
4. [`core/.../LifecycleEngine.java`](../core/src/main/java/dev/civilization/core/life/LifecycleEngine.java)
   + [`LifespanModel.java`](../core/src/main/java/dev/civilization/core/life/LifespanModel.java) — one day of a life.
5. [`core/.../DecisionRouter.java`](../core/src/main/java/dev/civilization/core/decision/DecisionRouter.java)
   + [`docs/protocol.md`](protocol.md) — how a decision travels.
6. [`mod/.../CivRuntime.java`](../mod/src/main/java/dev/civilization/CivRuntime.java) — where the two worlds meet.
7. [`docs/roadmap.md`](roadmap.md) — what to build next (Phase 1 is the challenge).

## Conventions

- **core 只依赖 JDK**（日志用 `compileOnly` slf4j-api）。任何 `net.minecraft.*` 出现在 core 里都是 bug。
- **注释中文、命名英文**；注释解释"为什么"，不解释"是什么"。
- **协议改动同步三处**：`docs/protocol.md`、`mod/.../ai/AiProtocol.java`、`ai-service/app/schemas.py`。
- **不加 mixin**；一切通过 Fabric 事件钩子。
- **日志走 SLF4J**（`java.util.logging` 不会进 `logs/latest.log`）。
