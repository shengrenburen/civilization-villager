# Changelog

All notable changes to this project are documented here.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Planned
- **Phase 1** — execution layer: FSM/behaviour tree, blueprint construction, remote material fetch,
  interruption semantics (the hard one; see [roadmap](docs/roadmap.md#阶段-1硬约束执行层3-4-周)).
- Fixes for the three open defects listed under [Known Issues](README.md#️-known-issues).

---

## [0.1.0-phase0] — 2026-12-10

First working prototype. Everything below was built and verified in a single agent session.

### Added

**Core (`core/`, Minecraft-free)**
- `VillagerContext` — per-villager mind: identity, personality, ideology, memory, trust, needs, RNG stream,
  lifecycle state, and a one-way `destroy()` gate.
- `ContextRegistry` — creation/destruction ordering guaranteeing a dead villager can never be read or written.
- Five-stage lifecycle with model permissions (`LifeStage`), capability aging curves (`AgingCurve`),
  lifespan + natural death + fertility + combat risk models (`LifespanModel`), and a daily tick engine
  (`LifecycleEngine`).
- Death knowledge transfer (`DeathInheritance`): 20% reputation → children, 30% top skill → apprentice,
  ideology deliberately not inherited.
- Big-Five-style personality with genetic baseline, zeitgeist bias, birth noise, per-generation mean
  reversion and a hard ±0.3 lifetime drift budget (`PersonalityFactory`).
- Three-axis ideology with cosine similarity, trust-driven interaction nudges and 8%/day drift
  (`IdeologyVector`).
- Bounded, importance-weighted memory stream (`MemoryStream`) and directed trust table (`TrustTable`).
- Decision protocol primitives: `DecisionKind` (9 types), `DecisionOption` (id whitelist + `ABSTAIN`),
  `DecisionRequest` (normalises to 3–8 unique options), `DecisionResult` (validated against its request).
- `DecisionRouter` — per-tier serial inference queues, 800 ms timeout, 3-failure circuit breaker,
  bounded backlog, and automatic fallback to `HeuristicDecisionService`.
- Deterministic per-villager RNG (`SplitMix64(mix(seed, uuid))`) so the same save replays identically.

**Mod (`mod/`, Fabric 1.21.1)**
- `CivilizationMod` entrypoint + `CivRuntime` server-scoped runtime; **zero mixins**, event hooks only.
- Villager birth detection (`ServerEntityEvents.ENTITY_LOAD`), death handling
  (`ServerLivingEntityEvents.AFTER_DEATH`), daily lifecycle ticking, and low-frequency decision dispatch.
- Parent detection: a newborn inherits from the two nearest adults within 16 blocks.
- `DecisionComposer` — situation → 3–8 candidate actions, narrowed by life stage.
- `/civ status|list|inspect|advise|fastforward` debug commands.
- JSON config (`config/living-civilization.json`) with every subsystem individually switchable.
- `IdentityStore` — persists identity parameters only (age, personality, ideology, lifespan) so lives
  survive restarts, while memory and trust are never saved.

**Inference service (`ai-service/`)**
- FastAPI service implementing protocol v1: `POST /v1/decision`, context CRUD, tier migration,
  `/healthz`, `/v1/stats`.
- Per-UUID sessions with TTL + LRU eviction and burn-on-delete semantics.
- Token-budgeted prompt builder tuned for 256-token tiny models.
- Three backends: deterministic `echo`, `ollama`, and OpenAI-compatible (llama.cpp server).
- Serial inference executor, retry, deterministic heuristic degradation, and request statistics.

**Tooling & docs**
- `scripts/smoke.ps1` + `ProtocolSmoke.java` — real end-to-end protocol check with no game required.
- `docs/protocol.md`, `docs/architecture.md`, `docs/roadmap.md`, `docs/design-notes.md`,
  `docs/design-philosophy.md`, `docs/directory-structure.md`.
- CI workflow: JDK 21 Java build + Python test job.

### Changed

- **Death-probability curve rewritten.** The original formula `((age-55)/10)^2.5 × 0.05` implied
  **13.8%/day at age 70** while its own comment claimed 0.5%. Replaced with an anchor-fitted
  `((age-55)/30)^3.5 × 0.079` (70 → 0.7%, 80 → 4%, 85 → 8%, 90 → 13%).
- **Persistence split into identity vs. mind.** Original design said "contexts are never persisted";
  that reset every villager to age 0 on restart, making the lifecycle unobservable. Identity parameters
  now persist; memory and trust still burn with the villager.
- **Option floor raised to 3.** Several designed decisions had only 2 options, which forces a tiny model
  to guess when it has no information. `DecisionRequest` now pads with an explicit `ABSTAIN`.
- **Project split into `core` and `mod`.** Making `core` its own Gradle project with no Loom turns
  "core must not depend on Minecraft" from a review guideline into a compiler error.
- **Logging moved from `java.util.logging` to SLF4J.** JUL output bypassed `logs/latest.log`, making the
  mod undebuggable in a real installation.
- **Toolchain pinned to Gradle 8.7 + Loom 1.6.12.** Gradle 8.8+ sends the test-worker classpath through a
  UTF-8 `@argfile`, which the `java` launcher decodes as the system ANSI code page — every test throws
  `ClassNotFoundException` on non-ASCII (e.g. Chinese) paths.

### Fixed

- Villagers sharing a seed produced identical lives; the RNG stream is now derived from `(seed, uuid)`.
- Option lists exceeding a decision type's maximum were silently truncated to the wrong bound.
- Duplicate option ids could reach the wire; they are now de-duplicated before the floor is applied.

### Known issues

Three defects are knowingly shipped — see [Known Issues](README.md#️-known-issues):

1. Parent→child links are not rebuilt after a restart, so reputation inheritance silently stops.
2. Age has no hard upper bound; death remains probabilistic, so immortals are possible in principle.
3. `/civ fastforward` runs synchronously on the server thread and can stall ticks.

### Verification

- Java: **61/61** tests (`./gradlew :core:testPlain`).
- Python: **54/54** tests (`pytest -q` in `ai-service/`).
- Population study: 500 villagers over 130 game-days — all dead, mean death age in 55–95,
  under 15% die before 55.
- Performance: 1000 villagers × 100 game-days = **32 ms** of day-advance work.
- Integration: mod loads in a real 1.21.1 dev server; protocol smoke passes end-to-end.

[Unreleased]: https://github.com/OWNER/living-civilization/compare/v0.1.0-phase0...HEAD
[0.1.0-phase0]: https://github.com/OWNER/living-civilization/releases/tag/v0.1.0-phase0
