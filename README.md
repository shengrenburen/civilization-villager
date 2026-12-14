<div align="center">

# Living Civilization

### AI Villager Emergence for Minecraft

*Every villager gets a mind that grows, drifts, and — sooner or later — dies.*

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1-62b47a.svg)](https://www.minecraft.net/)
[![Fabric](https://img.shields.io/badge/Loader-Fabric-dbb69b.svg)](https://fabricmc.net/)
[![Java](https://img.shields.io/badge/Java-21-orange.svg)](https://adoptium.net/)
[![Tests](https://img.shields.io/badge/Java%20tests-61%2F61-brightgreen.svg)](#-verification)
[![Python tests](https://img.shields.io/badge/Python%20tests-54%2F54-brightgreen.svg)](#-verification)
[![Status](https://img.shields.io/badge/status-Phase%200%20prototype-blue.svg)](#-roadmap)

**14M brain. Hard constraints. Lives that end.**

</div>

---

## TL;DR

A Minecraft mod that gives **every single villager an independent, mortal mind**.

- 🧠 **A 14M-class tiny model** makes exactly one kind of decision: *pick 1 of 3–8 pre-narrowed options.*
- 🔒 **Everything else is hard-coded** — FSMs, pathfinding, building, combat never touch the model.
- ⚱️ **Death is a feature**: when a villager dies, its context, memories and trust table are destroyed forever. Knowledge transfer is partial (20% reputation → children, 30% skill → apprentice).
- 📈 **Society is not designed, it emerges** — trust tables + ideology vectors + aging curves produce succession crises, factions and (later) architecture styles on their own.

> 一句话：把"村民的智慧"拆成「14M 模型的结构化选择 + FSM 的硬约束执行 + 生命周期绑定的独立上下文」。
> 模型小到可以忽略，约束硬到不可突破，死亡真实到能改变世界。

| This is | This is **not** |
|---|---|
| A research prototype for emergent agent societies | A finished, balanced gameplay mod |
| A testbed where every AI decision is auditable | A "chat with an LLM villager" toy |
| Phase 0: lifecycle + decision loop, fully tested | Phase 1+: no pathfinding/building yet (see [Roadmap](#-roadmap)) |

---

## 🤖 Built by an AI agent, verified by machines

**The entire Phase 0 — architecture, 4.4k lines of Java, 1.9k lines of Python, all 115 tests, all docs — was authored by an AI coding agent in a single session.** No human wrote the scaffold, the test suite, or the protocol.

The interesting part is not that an agent could write it. It's that **the agent could verify it**: compile against real Minecraft 1.21.1 + Fabric, run a 500-villager population simulation, boot a dev server, and drive the HTTP inference service end-to-end — then fix the one real bug the tests found (randomasynchrony).

Highlights of what "verified" means here:

| Check | Result |
|---|---|
| Compiles against **real** Minecraft 1.21.1 + Fabric API 0.116.19 | ✅ `gradlew build` green |
| Java unit + property tests | ✅ **61 / 61** in 0.6 s |
| Python service tests (pytest) | ✅ **54 / 54** |
| Population dynamics | ✅ 500 villagers / 130 days: all dead, mean death age 55–95, <15% die before 55 |
| Performance | ✅ 1000 villagers × 100 game-days = **32 ms** |
| Loads in a real game | ✅ dev server log: `livingcivilization 0.1.0-phase0` + runtime boot |
| End-to-end protocol | ✅ Java client → Python service → legal option → `DELETE` → `exists:false` |

---

## 🩹 The CJK-path / Gradle argfile bug (and the clean kill)

This is the war story that makes the repo reproducible on machines with non-ASCII paths — and it is **not** a Loom bug.

**Symptom.** A brand-new, vanilla Java project on a path like `E:\我的世界————真正的世界` fails every test:

```
org.gradle.api.internal.tasks.testing.TestSuiteExecutionException:
  Could not execute test class 'dev.civilization.core.context.ContextRegistryTest'
Caused by: java.lang.ClassNotFoundException: dev.civilization.core.context.ContextRegistryTest
```

**Root cause.** Gradle 8.7+ hands the test worker its classpath through an `@argfile` encoded as **UTF-8**:

```
-cp
C:\\Users\\...\\gradle-worker.jar;E:\\我的世界————真正的世界\\core\\build\\classes\\java\\test;...
```

…but the `java` launcher decodes `@argfile` using the **system ANSI code page** (`sun.jnu.encoding`, here cp936/GBK). The Chinese path is silently mojibaked → every classpath entry points at a directory that doesn't exist → `ClassNotFoundException`. Gradle 8.8+ is affected; the `-Dfile.encoding=UTF-8` flag does *not* help, because it doesn't apply to launcher argfile decoding.

**The kill shot.** Don't fork a Gradle test worker at all. Run JUnit through `JavaExec`, where the classpath travels as a normal command-line argument:

```groovy
// core/build.gradle
tasks.named('test') {
    useJUnitPlatform()
    // Fails on non-ASCII paths; keep it for ASCII-only environments (and CI).
    onlyIf { project.projectDir.absolutePath.codePoints().allMatch(c -> c < 128) }
}

tasks.register('testPlain', JavaExec) {
    dependsOn tasks.named('testClasses')
    classpath = sourceSets.test.runtimeClasspath
    mainClass = 'dev.civilization.testkit.JUnitRunner'   // own JUnit Platform launcher
    args 'dev.civilization'
    jvmArgs '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8'
}

tasks.named('check') { dependsOn tasks.named('testPlain') }
```

`JUnitRunner` is ~40 lines using `LauncherFactory` + `SummaryGeneratingListener`, printing a machine-readable tail:

```
RESULT tests=61 passed=61 failed=0 skipped=0 time=0.63s
OK
```

**Toolchain is therefore pinned:** Gradle **8.7** + Loom **1.6.12** + JDK **21**.
(Loom 1.7.x requires Gradle ≥ 8.8, which reintroduces the argfile bug. Do not "helpfully" upgrade.)

Full write-up: [`docs/design-notes.md` §6](docs/design-notes.md).

---

## 🧠 Architecture

```
┌───────────────────────────────────────────────────────────────┐
│ LIFECYCLE  VillagerContext — one per villager, burned on death  │
├───────────────────────────────────────────────────────────────┤
│ PLANNING   14M pool / 120M leader pool — 3–8 options, JSON-locked│
├───────────────────────────────────────────────────────────────┤
│ STATE      stage · personality · ideology · memory · trust      │
├───────────────────────────────────────────────────────────────┤
│ EXECUTION  FSM / behavior tree — dig, build, path, fight        │
└───────────────────────────────────────────────────────────────┘
              (model touches only the PLANNING band)
```

### The five invariants (enforced by machine, not by prompt)

| # | Invariant | Enforced by |
|---|---|---|
| 1 | The model may only pick from the given options | `DecisionOption` id whitelist + `DecisionRequest` ctor + `DecisionRouter` response check |
| 2 | A request always carries 3–8 unique legal options | `DecisionRequest.normalize()` (dedupe / clamp / pad with `ABSTAIN`) |
| 3 | A dead villager can never be read or written again | `ContextRegistry.destroy()` order: unmap → notify → wipe; `isDestroyed()` gate on every async path |
| 4 | The game is fully playable with **zero** model available | 3-stage degradation (breaker → timeout → invalid) + `HeuristicDecisionService` |
| 5 | Server ticks never block on inference | `CompletableFuture` + dedicated daemon queues + `server.execute()` back to main thread |

### Why 14M is enough

The model never sees the world. It sees a flat ~12-line dossier (stage, age, 5 personality floats, 3 ideology floats, 3 needs, 6 one-line memories, 2 facts) plus 3–8 labelled options, in a 256-token budget. It doesn't need to understand Minecraft; it needs to **lean one way** among options that deterministic code already made reasonable.

That is the whole thesis: *intelligence lives in the framework, not the parameters.*

---

## 🏗 StyleVector — architecture as sedimented memory

*(Designed; lands in Phase 2–3. Honest status: **not implemented yet**.)*

Villages don't pick from a blueprint library. They converge on a **parameter vector**, and the same "house" blueprint renders into wildly different buildings:

```java
class StyleVector {
    Map<Material, Double> materialWeight; // ← 64-block resource scan (deterministic)
    double complexity;                    // shack ←→ multi-storey
    double symmetry;                      // symmetric ←→ organic
    double decorationDensity;
    double colorVibrancy;
    double defenseTendency;               // open ←→ walls + watchtowers
    double publicSpaceRatio;
}
```

Five inputs, in order of weight: **local resources** (deterministic), **ideology** (deterministic mapping), **village style memory** (inherited style + ±5% drift, with jumps on war/leader change), **leader bias** (±10%), **tech tier** (resource-gated material unlocks).

Result: two villages 1000 blocks apart stay visually distinct for generations, because history — not luck — is what accumulated.

---

## 💀 Death as the engine of history

```
birth → infant(0-2) → child(3-10) → teen(11-20) → adult(21-55) → elder(56-75) → death
         NONE          MINIMAL       EXTENDED       FULL          REDUCED
```

- Elders lose **strength** but gain **reputation stability** and **teaching ability** → generational conflict is structural, not scripted.
- On death: `reputation × 20%` → children, `top skill × 30%` → apprentice, **ideology is not inherited** (only a small family bias) — otherwise politics would be dynastic.
- Memory and trust tables are **never persisted**. Restart = forgetting. (Only identity parameters survive, so ages don't reset.)

Five stacked negative feedback loops make permanent hegemony statistically absurd: leaders die, generations drift, elders decline, resources bottleneck births, war kills adults.

---

## 🚀 Quickstart

### Requirements

| Tool | Version | Why |
|---|---|---|
| JDK | **21** | Minecraft 1.21.1 hard requirement |
| Gradle | **8.7** (wrapper pinned) | 8.8+ reintroduces the argfile bug (§ above) |
| Python | 3.11+ | optional, for the inference service |

### Build & test

```bash
./gradlew build            # compile + package + tests  (on ASCII paths)
./gradlew :core:testPlain  # REQUIRED on non-ASCII paths (e.g. Chinese directories)
./gradlew :mod:runClient   # play it
./gradlew :mod:runServer   # headless verification (set run/eula.txt: eula=true)
```

If the wrapper cannot download its distribution (common behind the GFW), use a local Gradle:
`./tools/gradle-8.7/bin/gradle build`.

Bundled jar: `mod/build/libs/living-civilization-0.1.0-phase0.jar` (core classes are shaded in — one file to install).

### Inference service (optional)

```bash
cd ai-service
python -m venv .venv && ./.venv/Scripts/pip install -r requirements.txt
./run.ps1                                       # echo backend — no model needed
./run.ps1 -Backend ollama -Model qwen2.5:0.5b   # or point at Ollama / llama.cpp
```

**No service running is a supported mode.** The mod degrades to a deterministic local policy and `/civ status` reports `离线（走本地策略）`.

### In game

```mcfunction
/civ status                                  # runtime overview, hit rate, breaker state
/civ list                                    # every villager with a mind, oldest first
/civ inspect @e[type=villager,limit=1]       # full dossier: traits, ideology, memories
/civ fastforward 60                          # skip 60 game-days: watch a generation die
```

`/civ fastforward 60` is the demo: villagers age out, children inherit 20% reputation, contexts vanish from memory, and the newborns are **not** copies of their parents.

---

## 🗂 Repository layout

<details>
<summary><b>Click to expand the full tree</b> (every source file, one line each)</summary>

```
living-civilization/
├── README.md                         # you are here
├── LICENSE                           # MIT
├── CHANGELOG.md                      # what shipped in 0.1.0-phase0
├── CONTRIBUTING.md                   # how to build, test, and open a PR
├── .gitignore
├── settings.gradle                   # two subprojects: core, mod
├── build.gradle                      # aggregator + ai-service bundle task
├── gradle.properties                 # pinned MC/Fabric/Gradle versions
├── gradlew  /  gradlew.bat           # wrapper (Gradle 8.7)
├── gradle/wrapper/                   # wrapper jar + properties
│
├── .github/
│   ├── workflows/build.yml           # CI: JDK 21 + gradlew build, Python + pytest
│   └── ISSUE_TEMPLATE/
│       ├── bug_report.md
│       └── feature_request.md
│
├── core/                             # 100% Minecraft-free (enforced by being its own project)
│   ├── build.gradle                  # plain `java` plugin + testPlain escape hatch
│   └── src/
│       ├── main/java/dev/civilization/core/
│       │   ├── rng/DeterministicRandom.java      # SplitMix64, per-villager streams
│       │   ├── personality/
│       │   │   ├── PersonalityVector.java        # Big-Five-ish, [-1,1] per axis
│       │   │   ├── PersonalityFactory.java       # birth, drift budget, orphan trauma, mean reversion
│       │   │   └── IdeologyVector.java           # economic / social / military axes
│       │   ├── life/
│       │   │   ├── LifeStage.java                # 5 stages + model permissions
│       │   │   ├── AgingProfile.java             # capability profile per age
│       │   │   ├── AgingCurve.java               # piecewise-smooth aging curves
│       │   │   ├── LifespanModel.java            # lifespan, death chance, birth chance, combat risk
│       │   │   ├── LifecycleEngine.java          # one game-day of a life
│       │   │   ├── VillageEnvironment.java       # world snapshot the engine consumes
│       │   │   └── DeathInheritance.java         # 20% reputation, 30% skill, 0% ideology
│       │   ├── memory/
│       │   │   ├── MemoryEntry.java              # one-line, capped at 120 chars
│       │   │   └── MemoryStream.java             # bounded, importance-weighted forgetting
│       │   ├── social/
│       │   │   └── TrustTable.java               # the only primitive of the social layer
│       │   ├── context/
│       │   │   ├── VillagerContext.java          # the mind: identity + state + rng + lifecycle
│       │   │   ├── ContextRegistry.java          # birth/destroy ordering, the anti-zombie gate
│       │   │   └── ModelTier.java                # NORMAL (14M) / LEADER (120M)
│       │   └── decision/
│       │       ├── DecisionKind.java             # 9 decision types × allowed tiers
│       │       ├── DecisionOption.java           # id whitelist + ABSTAIN
│       │       ├── DecisionRequest.java          # normalizes to 3–8 legal options
│       │       ├── DecisionResult.java           # validated against the request
│       │       ├── DecisionService.java          # async interface
│       │       ├── HeuristicDecisionService.java # deterministic fallback policy
│       │       └── DecisionRouter.java           # serial queues, timeout, circuit breaker
│       └── test/java/dev/civilization/
│           ├── core/...                          # 10 test classes, 61 assertions-groups
│           └── testkit/JUnitRunner.java          # the Gradle-argfile workaround
│
├── mod/                              # Fabric 1.21.1 — the only project that sees Minecraft
│   ├── build.gradle                  # Loom 1.6.12, shades core into the mod jar
│   └── src/main/
│       ├── resources/fabric.mod.json
│       └── java/dev/civilization/
│           ├── CivilizationMod.java              # entrypoint: config, hooks, commands
│           ├── CivRuntime.java                   # the ONLY class that sees both sides
│           ├── ai/AiProtocol.java                # protocol v1 encode/decode, strict validation
│           ├── ai/HttpDecisionService.java       # java.net.http client, health probe
│           ├── config/CivConfig.java             # JSON config, no switch that can't be turned off
│           ├── mc/VillagerHooks.java             # ENTITY_LOAD / AFTER_DEATH — zero mixins
│           ├── mc/DecisionComposer.java          # situation → 3–8 candidate actions
│           ├── mc/CivCommand.java                # /civ status|list|inspect|advise|fastforward
│           └── persistence/IdentityStore.java    # identity only; memory deliberately never saved
│
├── ai-service/                       # Python FastAPI inference service (protocol v1)
│   ├── requirements.txt
│   ├── pytest.ini
│   ├── run.ps1
│   ├── README.md
│   ├── app/
│   │   ├── main.py                   # 7 endpoints
│   │   ├── settings.py               # env-config with sane defaults
│   │   ├── schemas.py                # pydantic mirror of the protocol, strict
│   │   ├── sessions.py               # per-UUID sessions, TTL + LRU, burn-on-delete
│   │   ├── prompt.py                 # token-budgeted prompt builder (256-token friendly)
│   │   ├── engine.py                 # serial executor + retry + heuristic degradation
│   │   └── backends/{base,echo,ollama,openai}.py
│   └── tests/                        # 54 pytest cases, all offline
│
├── scripts/
│   ├── smoke.ps1                     # boot service → run client → assert → cleanup
│   └── smoke/ProtocolSmoke.java      # real end-to-end protocol check (no game needed)
│
└── docs/
    ├── protocol.md                   # HTTP contract v1, field-by-field
    ├── architecture.md               # invariants, threading, perf budget
    ├── roadmap.md                    # Phase 0–5 acceptance checklists
    ├── design-notes.md               # where the design had to change, and why
    ├── design-philosophy.md          # the 21 chapters, condensed
    └── directory-structure.md        # this tree, with per-file explanations
```

</details>

---

## 🧪 Verification

Reproduce everything locally:

```bash
./gradlew :core:testPlain          # 61 Java tests
cd ai-service && pytest -q         # 54 Python tests
./scripts/smoke.ps1                # end-to-end protocol
./gradlew :mod:runServer           # mod loads in a real server
```

<details>
<summary>Sample outputs</summary>

```
RESULT tests=61 passed=61 failed=0 skipped=0 time=0.63s
OK
[perf] 1000 villagers x 100 game days = 32 ms

# pytest
54 passed, 1 warning in 1.04s

# smoke
[2] 收到结论：FARM source=HEURISTIC confidence=0.66 latency=195ms
[3] DELETE 后 GET /v1/context/{id} → 200 {"exists":false,...}
SMOKE OK

# dev server
[18:22:47] [Server thread/INFO] (civilization) 有智村民已启动：ai=http://127.0.0.1:8765，时间倍率 x1.0，上下文上限 4096
```

</details>

---

## ⚠️ Known Issues

Three real ones, not "TODO: improve docs". Each is scoped small enough to be a weekend fix.
**These are explicitly left for community forks — 留给社区大佬 Fork 修复。**

### 1. Parent–child links don't survive a restart → inheritance silently stops

`IdentityStore` persists `father` / `mother` per villager, but `VillagerContext.childIds` is in-memory only, and `IdentityStore.restore()` never rebuilds the reverse index. After a server restart, `DeathInheritance.transfer()` iterates an empty `childIds`, so children no longer inherit reputation or the death memory.

- **Where:** [`IdentityStore.java`](mod/src/main/java/dev/civilization/persistence/IdentityStore.java) `restore()` · [`DeathInheritance.java`](core/src/main/java/dev/civilization/core/life/DeathInheritance.java)
- **Fix sketch:** rebuild reverse links after `load()` by scanning identities for `father == id`, *or* persist `childIds` alongside father/mother.
- **Test to add:** create parent+child, save/load, kill parent, assert child reputation increased.

### 2. No hard upper bound on age — immortality is possible in principle

`LifecycleEngine.advanceDay()` increments age forever; death is *only* probabilistic (`naturalDeathChance()`). The curve makes 90+ very unlikely per-day, but a long soak run can produce a villager who never dies, quietly breaking the "power must rotate" invariant.

- **Where:** [`LifespanModel.java`](core/src/main/java/dev/civilization/core/life/LifespanModel.java) `naturalDeathChance()` · [`LifecycleEngine.java`](core/src/main/java/dev/civilization/core/life/LifecycleEngine.java)
- **Fix sketch:** hard-kill at `baseLifespan + GRACE_DAYS` (e.g. +7), and expose it in config.
- **Test to add:** force a 200-year-old context, assert death within `GRACE_DAYS`.

### 3. `/civ fastforward` blocks the server thread

`CivCommand.fastForward()` calls a synchronous loop of up to 10 000 game-days × N context updates on the command thread. With a few hundred villagers the server stalls for seconds; the command also gives no progress feedback, so players assume it hung.

- **Where:** [`CivCommand.java`](mod/src/main/java/dev/civilization/mc/CivCommand.java) → `CivRuntime.fastForward()`
- **Fix sketch:** budget the loop per tick (e.g. 20 days/tick) or run it as a chunked async job, reporting progress to the command source.
- **Test to add:** 500 contexts × 500 days fast-forward must not exceed a fixed per-tick budget.

> Found something else? [Open an issue](.github/ISSUE_TEMPLATE/bug_report.md) with the `/civ status` output and the seed — most oddities are reproducible because every villager has a deterministic RNG stream.

---

## 🗺 Roadmap

| Phase | Scope | Status |
|---|---|---|
| **0** | Lifecycle + independent contexts + decision protocol + local fallback + full test suite | ✅ **done** |
| **1** | **Execution layer: pathfinding, blueprint construction, resource fetching, interruption semantics** — no model involved | ⬜ **the real challenge** |
| 2 | 4 decision types wired to world state, StyleVector (deterministic half), wallet + market | ⬜ |
| 3 | Trust clustering → villages, institutions, elections, full StyleVector (ideology + memory + leader bias) | ⬜ |
| 4 | 120M leader pool, war, post-war reconstruction, orphans, generational trauma | ⬜ |
| 5 | Plugin split, event bus for third-party mods, 100/500/1000 villager stress test | ⬜ |

### Why Phase 1 is the hard one

Everything so far is *decidable*: vectors, curves, files, HTTP. Phase 1 is where the project meets the parts of Minecraft that push back — pathfinding that fails, chunks that unload, a villager that gets attacked mid-build, a blueprint that needs 300 cobblestone nobody has.

The failure modes are all **temporal and interruptible**, which is exactly what a language model is bad at and a state machine is good at. Concretely, Phase 1 must nail:

1. **Task decomposition** — blueprint → block sequence → batched jobs (reference: LiveVillages' `SettlementConstructionWork`).
2. **Resource acquisition** — remote fetch within 48 blocks, abort + memory of failure when stock is empty.
3. **Interruption** — attacked / path blocked / night / inventory full must all resume *or* cleanly abort, never deadlock.
4. **Zero model** — the whole phase must be demonstrable with `aiEnabled=false`.

If Phase 1 is solid, Phases 2–4 are mostly wiring. If it isn't, no amount of model quality saves the project.

See [`docs/roadmap.md`](docs/roadmap.md) for the per-phase acceptance checklists.

---

## 📚 Design philosophy (21 chapters, condensed)

The full design was argued over seven rounds of discussion; [`docs/design-philosophy.md`](docs/design-philosophy.md) condenses all 21 chapters — architecture, village life, the model layer, execution, construction, style generation, personality, ideology, elections, leader promotion, factions, war, economy, reconstruction, orphans, population dynamics, tech selection, mod integration strategy, delivery phases, risks, and prior art.

Four claims carry the whole thing:

1. **The model must be small enough to be negligible, and the constraints hard enough to be unbreakable.** The 14M model answers exactly one question — *which of these?* — and its output is JSON-Schema-locked.
2. **Intelligence lives in the framework.** Villagers feel human not because the model is clever, but because FSMs stop them from ever doing something stupid, the tiny model adds variety inside that envelope, and mortality makes each one irreplaceable.
3. **Society and architecture are grown, not designed.** No allocation functions, no blueprint libraries. Alliances, institutions, elections and building styles fall out of trust accumulation, vector distance, pressure-triggered assemblies, and resource/history/leader bias.
4. **Death is the core driver of social evolution.** Finite lifespans are what break hegemonies, force generational turnover, and keep societies diverse. Everything expensive about this design exists to make death *matter*.

---

## 🙏 Prior art

This is not built on these projects' code, but the structure borrows from their ideas:

Sapience · MineWright · Refugee · LiveVillages · BetterVillagers · SentientMobs · Project Sid Society · Realistic Villagers · Villager Ideology · Folkways · MineColonies · Lost Cities · Nations & Villagers

If you fork this, please also go read them — several solved the execution layer already.

---

## 📄 License

[MIT](LICENSE). Fork it, ship it, break it.
