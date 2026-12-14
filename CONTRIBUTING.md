# Contributing

Thanks for looking. This project is at **Phase 0** — the skeleton is solid and tested, the content is not
built yet. That makes it a good moment to shape the design (see the [Known Issues](../README.md#️-known-issues)
and the [Roadmap](docs/roadmap.md)).

## 1. Set up

```bash
git clone <your fork>
cd living-civilization

# JDK 21 is required (Minecraft 1.21.1)
export JAVA_HOME=/path/to/jdk-21      # Windows: $env:JAVA_HOME = '...'
```

### Build & test

```bash
./gradlew build              # compile + package + tests
./gradlew :core:testPlain    # REQUIRED if your path contains non-ASCII characters
./gradlew :mod:runClient     # play
./gradlew :mod:runServer     # headless load check (run/eula.txt must say eula=true)
```

> **Do not upgrade Gradle past 8.7, and do not upgrade Loom past 1.6.x.**
> Gradle 8.8+ passes the test-worker classpath via a UTF-8 `@argfile`, which the `java` launcher decodes
> with the system ANSI code page. Any repository path containing non-ASCII characters (very common for
> Chinese users) then fails with `ClassNotFoundException` for every test class.
> Loom 1.7+ requires Gradle ≥ 8.8, so the two are locked together.
> Background and the escape hatch: [`docs/design-notes.md` §6](docs/design-notes.md).

### Inference service (optional)

```bash
cd ai-service
python -m venv .venv
.venv/Scripts/pip install -r requirements.txt   # POSIX: .venv/bin/pip
pytest -q
./run.ps1                                       # echo backend, no model needed
```

## 2. Repo rules (these are enforced, not preferences)

| Rule | Why |
|---|---|
| `core/` must not import `net.minecraft.*` | It is a separate Gradle project with no Loom. A stray import fails the build — that's intentional |
| No mixins | Mod compatibility. All injection goes through Fabric events |
| Every subsystem has an off switch | "Works with the model disabled" is a testable requirement |
| Protocol changes touch three files | `docs/protocol.md`, `mod/.../ai/AiProtocol.java`, `ai-service/app/schemas.py` |
| Logging via SLF4J | `java.util.logging` output does not reach `logs/latest.log` |
| Comments in Chinese, identifiers in English | Comments explain *why*, not *what* |
| Determinism | A villager's RNG is `SplitMix64(mix(seed, uuid))`; never introduce `Math.random()` in `core/` |

## 3. Tests

- **`core/`** — JUnit 5. Every rule that appears in the design docs should have a test that would fail if
  someone quietly changed it (e.g. `LifespanModelTest.naturalDeathAnchors` pins the 70/80/85-year
  mortality anchors).
- **`ai-service/`** — pytest, fully offline (echo backend). No network in tests.
- **Integration** — `scripts/smoke.ps1` boots the service and drives it through the real Java client.

When you fix one of the three known defects, please add the regression test described in the issue.

## 4. Pull requests

1. One logical change per PR; if it touches the protocol, say so in the title.
2. Run `./gradlew build` and `pytest -q` before pushing.
3. Describe **the failure mode** you observed, not just the diff — this codebase is judged on
   "what happens when it goes wrong".
4. If you change a design decision, add an entry to `docs/design-notes.md` explaining why
   (that file is the project's memory of *why* things are the way they are).

## 5. Good first issues

- The three defects in [Known Issues](../README.md#️-known-issues) — each is scoped for a weekend.
- Wire one more `DecisionKind` into `DecisionComposer` with a sensible option set.
- Add a GameTest covering "villager born → context exists → villager killed → context gone".
- Port `scripts/smoke.ps1` to a POSIX shell script.
- Translate `docs/design-philosophy.md` sections into English prose (they are currently a
  Chinese/English mix).

## 6. Code of conduct

Be decent. Critique designs, not people. Reproducibility beats opinion: bring a seed, a log, or a test.
