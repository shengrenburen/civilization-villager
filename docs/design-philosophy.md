# Design Philosophy — the 21 chapters, condensed

> The full design was argued over seven rounds. This is the engineering digest: what each chapter
> claims, and **what exists in the repo today**.
>
> Status legend: ✅ implemented · 🟡 partially implemented · 📐 designed, not coded

---

## 1. Design philosophy ✅

1. **Model small enough to be negligible, constraints hard enough to be unbreakable.** The 14M model answers exactly one question: *which of these 3–8 options?* Its output is JSON-locked. Physical, social, survival and construction rules are deterministic code it cannot touch.
2. **Intelligence lives in the framework, not the parameters.** Villagers feel human because FSMs never let them do something stupid, the tiny model adds variety inside that envelope, and mortality makes each one irreplaceable.
3. **Society and architecture are grown, not designed.** No allocation functions, no blueprint libraries. Trust accumulation, vector distance, pressure-triggered assemblies, and resource/history/leader bias produce them statistically.
4. **Death is the core driver of social evolution.** Finite lifespans are the mechanism that breaks hegemonies, forces generational turnover and keeps societies diverse.

Implemented as the *five invariants* in [`architecture.md`](architecture.md#2-six-条不变量) — machine-checked, not prompt-enforced.

---

## 2. Architecture: four layers + one cross-cutting concern + two subsystems ✅

```
LIFECYCLE   per-villager context, burned on death
PLANNING    14M pool / 120M leader pool, finite options, JSON locked
STATE       profession · leader · faction · inventory · tools · style · economy · institutions
EXECUTION   FSM/BT: dig, build, pathfind, fetch, attack, trade — no model
            ── cross-cutting: event bus + plugin core ──
            ── subsystems: StyleVector generator · economy & reconstruction scheduler ──
```

Hard rule: **never override `VillagerEntity`.** Everything goes through event hooks
(`ServerEntityEvents`, `ServerLivingEntityEvents`, `ServerTickEvents`, `CommandRegistrationCallback`).
Zero mixins in the current build.

---

## 3. The villager and its lifecycle ✅

Each villager owns an independent context: personality, ideology vector, short memories, current goal,
trust table, group id, wallet. Created on spawn, **deleted from memory on death, never persisted**.

> Model weights are shared; contexts are not. Not "one model instance per villager" but
> "one inference session per villager, sharing one base model".

Five stages, unit = **game days** (1 day = 24 000 ticks):

| Stage | Days | Model permission | Social role |
|---|---|---|---|
| Infant | 0–2 | none | dependent; personality already generated but invisible |
| Child | 3–10 | minimal | learner, follows parents/mentors |
| Teen | 11–20 | extended | apprentice; nominate-able but rarely elected |
| Adult | 21–55 | full | everything: office, war, craft |
| Elder | 56–75 | reduced | advisor; strength down, reputation and teaching up |

Lifespan: parents' midpoint ± environmental ± 10, clamped to **55–90** game days.

Aging profile (all curves in [`AgingCurve.java`](../core/src/main/java/dev/civilization/core/life/AgingCurve.java)):
strength peaks at 21, declines after 60; decision speed drops after 55; **experience, reputation stability
and teaching ability peak in late life**. The tension between those two curves is what makes generational
conflict structural instead of scripted.

Death handling: context destroyed → 20% reputation to children → 30% of top skill to apprentice →
ideology **not** inherited → leader vacancy triggers succession.

Five stacked negative feedback loops against permanent hegemony: leaders die · generations drift ·
elders decline · resources bottleneck births · war kills adults.

> ⚠️ Corrected from the original draft: the death-probability formula contradicted its own anchors
> (it implied 13.8%/day at age 70 instead of 0.5%). See [`design-notes.md` §1](design-notes.md).

---

## 4. The small-model decision layer ✅

Two pools:

| Pool | Model | Role |
|---|---|---|
| normal | 14M-class (Needle 2 / Msh-Tiny-14M) | every ordinary villager, serial queue |
| leader | 120M-class (Qwen2.5-1.5B-INT4 / SmolLM2-360M) | single-digit leaders only |

Calling strategy: **not per tick.** One strategic decision per 30–60 s, FSM runs underneath at tick rate.
A single process serialises dozens of requests. Options are pre-narrowed to 3–8 before the model sees them.
On promotion, the *context* migrates — the person stays continuous, only the routing changes.

Degradation: no model ⇒ deterministic local policy. That path is tested
(`HeuristicDecisionServiceTest`) and is a supported mode of play, not a fallback hack.

Implemented: [`DecisionRouter`](../core/src/main/java/dev/civilization/core/decision/DecisionRouter.java),
[`AiProtocol`](../mod/src/main/java/dev/civilization/ai/AiProtocol.java),
[`ai-service/app/engine.py`](../ai-service/app/engine.py).

---

## 5. Hard-constraint execution layer 📐

Performance basis: simple FSM < 0.01 ms/tick, complex FSM 0.01–0.1 ms, a few hundred bytes to 2 KB of memory.
Replacing vanilla villager AI ticking can make large scenes *lighter* than vanilla.

Executor references: Refugee (tools drive jobs, blueprints importable, remote material pickup),
LiveVillages (`SettlementConstructionWork`: scan site → check stock → dispatch batches → 320-tick re-plan).

Principle: the model says *"prioritise the gate"*; fetching, pathfinding and block placement are pure rules.

Status: **Phase 1** — the current repo has the decision side only; nothing moves yet.

---

## 6. Town construction & division of labour 📐

Division of labour = **job binding + priority scheduling**. Tools are the licence: sword/bow → guard,
pickaxe/axe/hoe/shovel → the matching worker. Tool assignment is rules-driven, never model-generated.

Profession emergence follows BetterVillagers' pattern: behaviour weights, block whitelists, personality
parameters (bravery/greed), inheritance of parents' trade. The model only answers
*inherit / fill village gap / random* at adulthood.

Crafting is a recipe-driven subsystem with its own task queue. Worst case the model answers
"pickaxe or sword first?".

Plugin architecture follows Folkways: a tiny core (planning, pathing, panels) with agriculture,
construction and trade as separately mountable modules.

---

## 7. Building style generation 📐 (designed, Phase 2–3)

`StyleVector` — 7 numbers + a material map. One "house" blueprint, rendered by different vectors, yields
completely different buildings.

Five inputs, ordered by authority:

1. **Environment & resources** (deterministic): 64-block scan → material weights.
2. **Ideology vector** (deterministic mapping): `decorationDensity = socialAxis*0.7 + base`, etc.
3. **Village style memory**: inherited style + ±5% sampling noise; jumps on war / disaster / leader change.
4. **Leader personality**: ±10% bias (warlike → thicker walls, mercantile → market first, traditional → more ornament).
5. **Tech tier**: resource-gated materials and max complexity.

Model's only permitted involvement: expand-priority choice, style-fork tie-break, and **names/inscriptions**
(presentation only). The blueprint generator consumes `StyleVector` and emits block sequences; the model
never decides "which block".

Path-dependence lock-in — four mechanisms:
1. birth environment → first-generation material preference;
2. early events → permanent bias (raided ⇒ defence forever higher);
3. leader succession stamps → small per-generation offsets accumulate;
4. drift inertia → a single event never resets the style.

Result: two villages 1000 blocks apart stay distinguishable for generations even if resources converge.
**Architecture is the physical sediment of group memory, not a random skin.**

---

## 8. Personality system ✅

Five axes in `[-1, 1]` (simplified Big Five). Generated at birth:

```java
genetic   = midpoint(parents) ± 0.3
environment = village.zeitgeist × 0.15
noise     = ± 0.2
clamp to [-1, 1]
```

Personality → ideology is a **drift weight, not a hard mapping** (openness raises drift frequency and
progressive bias; low agreeableness biases toward hard-line foreign policy). Personality → election is
**indirect**, through three paths: behaviour → reputation, ideology → voter match, and campaign rhetoric
(presentation only).

Anti-determinism valve: each generation has a 10% chance per axis to regress 0.1 toward zero —
so no family can run the town for ten generations.

Lifetime drift is budgeted: every axis is capped at **±0.3 total**, so "getting more extreme with age"
is bounded.

Orphan trauma is the flagship case: **direction depends on care quality, not on trauma size.** Same trauma,
warm foster home → resilient leader (+agreeableness), cold one → antisocial (−agreeableness);
neuroticism rises in both; conscientiousness rises in both (forced maturity). Intergenerational transmission
(+0.1 neuroticism, +0.05 conscientiousness) dilutes to nothing after three peaceful generations.

---

## 9. Ideology and institutions 📐

Three axes: `economicAxis` (collective ↔ liberal), `socialAxis` (conservative ↔ progressive),
`militaryAxis` (peaceful ↔ hard-line). Initial value = parents + birth zeitgeist. Interaction nudges
toward/away from the interlocutor by trust value. **Vector updates are deterministic maths — the model is
only called to generate speech, never to move the vector.**

Institutions are mutable data objects (`ruleKey`, `currentValue`, `pending proposals`). Pressure accumulates
from conflicts (`conflictCount("tax") > threshold` ⇒ schedule assembly). Assembly passes the model
"treasury + role + proposals" and receives `{"vote":"approve"|"reject"}`. Everything else is a state machine.

References: Project Sid Society (treasury pressure → tax proposals → role-weighted vote → persistent),
Realistic Villagers (villagers and players vote for mayor).

---

## 10. Elections 📐 (Phase 3)

Four layers: trigger (hard) → nomination (hard) → preference expression (local scoring) →
aggregation (hard).

Meta-rules that are **hard-coded and non-negotiable** — without them an election can be legally abolished:

- leaders must be chosen collectively, never self-appointed;
- selection must have an explicit counting rule and a verifiable result;
- leaders have term limits (bounded by lifespan and age cap);
- leaders can be recalled.

Nomination filter: adult, 21–65, trust ≥ min, reputation ≥ min, skill ≥ min, not exiled, top 5.

Vote score (deterministic, no model):

```java
ideologyMatch*0.30 + trust*0.25 + competence*0.25 + interestMatch*0.15 + socialProof*0.05
```

Model's two permitted roles: tie-breaking when the gap is < 0.05, and writing campaign slogans
(presentation only).

Aggregation configurable: simple majority (default), two-round, contribution-weighted, or faction-coordinated.
Election rules are themselves `InstitutionRule`s with a 30–50 day reform cooldown to stop rule oscillation.

---

## 11. Leader promotion 📐 (Phase 4)

Migration order: move context → attach `LeaderFSM` + `LEADER_ACTIONS` → switch model tier → apply style bias →
broadcast `VillageLeaderChangeEvent`.

The 120M tier's value is **not being smarter**; it is holding more dimensions of context simultaneously while
keeping output format and logic coherent (decree / diplomacy / institution / war council).

Degradation: 120M fails to load → auto-fallback to 14M with a reduced action set. Demotion keeps the context
but unloads the leader FSM; style bias stays written into village memory. Death destroys the leader session,
keeps the style stamp, triggers `SUCCESSION_CRISIS`. Leader bias decays 30% per succession to prevent
style oscillation.

---

## 12. Group affiliation and alliances 📐

No allocation function. Local score:

```java
affiliation = trust*0.5 - cosineDistance(ideology)*0.3 + needMatch*0.2
```

"National" borders emerge from spatial adjacency + trust-network clustering. The model only chooses
*watch / lean A / lean B*.

Alliance/war data: `HashMap<String, Set<String>> alliances`, `HashSet<String> wars` (bidirectional marks);
declaring war adds the war pair and removes each other from alliances.

---

## 13. War 📐

Three stacked state machines: faction data → diplomacy FSM (PEACE → TENSION → CRISIS → ULTIMATUM → WAR →
TRUCE, grievance-driven) → war FSM (leader scheduling + squads + soldier AI).

Soldiers are hard-coded: find nearest enemy within 16, share resistance to allies. The model wakes only in the
DIPLOMATIC state to pick among 3–5 diplomatic actions.

Group behaviour: ring both towns' bells, gather villagers, recall those outside, front-line conflicts move a
0–100 military-strength score.

War exhaustion accrues from deaths and food shortage; above threshold the state machine proposes a truce.
No extra rules needed for economic damage — caravans simply get destroyed.

---

## 14. Economy 📐 (Phase 3)

Three flows:

1. **Individual** — wallet, `savingsRate` driven by conscientiousness, debts. Work output splits into
   tax / spendable / savings.
2. **Village** — public storage, market, tax. Stock pressure triggers assembly proposals
   (tax hike when food ratio < 0.5, tax cut when > 2.0, trade mission when materials < 100).
   Price = base × `((demand+1)/(supply+1))^0.5`, clamped 0.3–3.0. Model picks buy / sell / wait.
3. **Inter-village** — caravans with guards (~10% of population), expected profit, cargo loss risk on route.
   Model picks go / cancel.

---

## 15. Post-war reconstruction and orphans 📐 (Phase 4)

Rebuild priority is hard-coded survival logic: at war → DEFENCE; homeless → HOUSING; food short →
FOOD_PRODUCTION; else PUBLIC_BUILDING.

Labour reallocation: adult males → heavy labour, women/teens → light, elders → teaching.

Mourning period (5 days) doubles social interaction weight and pushes `militaryAxis` down — creating a
"post-war peace window" that self-reinforces if no new conflict starts.

Orphans: identified when both parents die while the child is infant/child. Adoption chain: kin → village
public care (2 food + 1 clothing per day; shortage ⇒ malnutrition ⇒ slower growth) → foreign adoption
(ally's model decides accept/reject).

Orphan trauma shapes politics: high neuroticism + low agreeableness → hardliners; high neuroticism +
high agreeableness → pacifists; high conscientiousness → more likely nominated. **War therefore redraws
the political map, not just the buildings.**

---

## 16. Population dynamics ✅ (partially — fertility landed, migration not)

```java
birthChance = 0.03 × foodRatio² × safety × (1 - density)
```

Three constraints multiply so that "hunger + war" drives fertility to ~0 rather than to some floor.
Combat deaths: ~5% base × armour × skill × age; ten soldiers over three battles ≈ 1.5 deaths, three
campaigns ≈ 30% of adult males gone.

Negative feedback against extinction: war exhaustion → auto truce; post-war fertility bonus;
emigration when population < 8; victor loots 60% food / 50% materials.

War → election → war positive feedback is damped at the voter level: high war exhaustion shifts voters'
`militaryAxis` left, which lowers hawkish candidates' ideology match.

---

## 17. Technical selection & performance budget ✅ (budgets verified for what exists)

| Item | Choice | Budget |
|---|---|---|
| Tiny model | Needle 2 / Msh-Tiny-14M | ~12–28 MB per process |
| Mid model | Qwen2.5-1.5B-INT4 / SmolLM2-360M | ~200 MB–1 GB (≤10 leaders) |
| Runtime | llama.cpp / Ollama | CPU-only acceptable |
| Behaviour | custom FSM/BT | < 0.1 ms/tick, ~KB per villager |
| Call rate | 30–60 s per strategic decision | one serial queue |
| Context | per-villager object, destroyed on death | few hundred bytes |
| Style | one StyleVector per village | ~100 bytes |
| Platform | Fabric 1.21.1 | — |

Measured today: **1000 villagers × 100 game-days = 32 ms** for the day-advance loop.

The real ceiling is decision throughput: 3 requests / 45 s ⇒ ~4 h to cycle 1000 villagers. That is
intentional (minds shouldn't change every tick) and it is why the local heuristic is mandatory.

---

## 18. Mod integration strategy ✅

1. No core-class overrides — event hooks + independent task registration only.
2. Plugin core (Folkways-style): digging/building/tools/combat/diplomacy/style/economy as separate plugins.
3. Layered reactions (BetterVillagers-style): reflex layer (dodge, lava escape) is pure local code;
   only the tactical layer may involve the model.
4. Do not combine mods that both replace villager AI (Sapience × MineColonies conflict); prefer projects
   designed around layering.

---

## 19. Delivery phases ✅ (Phase 0 of 6)

| Phase | Goal | Status |
|---|---|---|
| 0 | Prototype loop: birth → mind → death → data gone | ✅ |
| 1 | FSM/BT + blueprint build + remote fetch | ⬜ |
| 2 | 4 decision types + StyleVector deterministic half + wallet/market | ⬜ |
| 3 | Trust clustering, diplomacy/war FSMs, institutions, elections, full StyleVector | ⬜ |
| 4 | 120M leaders, reconstruction, orphans, population dynamics | ⬜ |
| 5 | Plugin split, stress test, third-party integration | ⬜ |

Acceptance criteria per phase live in [`roadmap.md`](roadmap.md).

---

## 20. Risks and open questions

| # | Risk | Mitigation |
|---|---|---|
| 1 | 14M instruction-following floor | hard structural choice only, JSON schema + pre-narrowed options |
| 2 | Hallucination | model cannot touch actions or blocks — architectural, not prompt-level |
| 3 | Ideology converges to all-extreme or all-centre | 8%/day drift baseline + mean reversion; needs tuning |
| 4 | Style drift runs away (walls, no houses) | damping + per-axis bounds |
| 5 | Assembly deadlock | timeout + leader fiat fallback |
| 6 | Rule oscillation | 30–50 day reform cooldown |
| 7 | Cross-mod compatibility | plugin core + event hooks |
| 8 | "Build a city from scratch" scope creep | honest goal: autonomous settlement expansion |
| 9 | Leader pool contention (20+ villages) | load on demand: only DIPLOMACY/WAR_COUNCIL hold a session |
| 10 | Context migration races | atomic queue switch |
| 11 | Style bias oscillation on frequent successions | 30% decay per succession |
| 12 | War → election → war feedback | war-exhaustion shifts voters' military axis |
| 13 | Personality determinism | 10% mean reversion per generation |
| 14 | Permanent orphan trauma | dilute over three peaceful generations |

Three concrete defects currently open are listed in the [README's Known Issues](../README.md#️-known-issues).

---

## 21. Prior art

Sapience (offline mind, death legacy) · MineWright (small local models, 30–60 s strategic cadence) ·
HermesCraft (per-entity context) · Refugee / LiveVillages (blueprint construction, remote fetch) ·
MineColonies / Lost Cities (style palettes, procedural look) · BetterVillagers (profession weights) ·
SentientMobs / Ancient Civs (leader state machine, squads, alliances) · Project Sid Society /
Realistic Villagers (assembly proposals, majority vote, persistence) · Villager Ideology / OpinioNet
(5-tier spectrum, 8% daily drift) · Folkways (minimal core + industry plugins) ·
Multi-Agent Civilization (Mineflayer + LangChain skeleton) · Needle 2 / Msh-Tiny-14M (structured tiny models).
