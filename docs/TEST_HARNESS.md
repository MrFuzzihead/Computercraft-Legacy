# Test Harness

How this mod is tested, what each layer is allowed to claim, and what it cannot. Written down because
the harness is deliberately four separate things: a green build with no tests looks exactly like a
green build with tests, and that has already happened once here (see the `verifyTestSuiteExecuted`
note in `addon.gradle.kts`).

| Layer | Command | What it proves |
|---|---|---|
| Unit tests (JUnit 5 + Mockito) | `./gradlew test` | Pure logic: Lua runtime, filesystem, HTTP, terminal, NBT, API contracts |
| Coverage (JaCoCo) | `./gradlew jacocoTestReport` | Which of those lines the suite actually reached; a floor stops it shrinking |
| In-game assertions (`gameTest` mod) | `./gradlew gameTestServer` | Registries, the peripheral provider chain, a booted computer's attach/detach contract |
| Boot smoke test | `./gradlew runServer25 -PsmokeTest` | FML loads the mod, a world exists, and the game exits cleanly |

Everything below the boot layer is fast and offline. The two bottom layers boot a real game and need
the dev runtime (lwjgl3ify, HodgePodge) — that is why they are separate tasks and separate CI jobs.

---

## 1. Unit tests

- `src/test/java`, JUnit 5 (`useJUnitPlatform()` is set globally in `addon.gradle.kts`).
- Dependencies are in `dependencies.gradle`: `junit-jupiter` (aggregate: api + params + engine),
  `mockito-core`, `mockito-junit-jupiter` (for `@ExtendWith(MockitoExtension.class)`), and
  `junit-platform-launcher` at test runtime.
- The suite runs against the **JVM Downgrader output**, not `build/classes/java/main`: the convention
  re-points `test` at the downgraded classes, so a test exercises the bytecode we ship.
- `verifyTestSuiteExecuted` fails `check` when the suite produced no XML results. This exists because
  `downgradeTestClasses` populates `test`'s source input *after* `@SkipWhenEmpty` is snapshotted, so a
  clean tree would otherwise run zero tests and report success.

What belongs here: anything that can be constructed without a `World`. If a test needs a
`TileEntity`, a block registry, or a computer that ticks, it belongs in the game test.

## 2. Coverage

```bash
./gradlew jacocoTestReport                 # build/reports/jacoco/test/html
./gradlew jacocoTestCoverageVerification   # the floor; `check` runs it
./gradlew verifyCoverageReported           # the report is not silently empty
```

Three details that are easy to get wrong:

1. **Class directories point at the downgraded output** (`build/tmp/downgradeMainClasses/main`).
   JaCoCo's class id is a CRC64 of the class file, so measuring `build/classes/java/main` instead
   produces a report with zero covered lines that still "succeeds". `verifyCoverageReported` fails
   the build when the report-level LINE counter has zero covered lines, which is exactly what a
   class-id mismatch looks like.
2. **`META-INF/versions/**` is excluded.** JvmDowngrader's multi-release overlay leaves a second
   copy of some classes in that directory and JaCoCo refuses a tree containing two classes with the
   same name. `addon.gradle.kts` strips the same overlay from the shipped jars.
3. **The floor is a regression guard, not a target.** Measured 2026-11-28 with the suite green:
   LINE 6530 / 19413 = **33.6%**, BRANCH 3106 / 10740 = **28.9%**. The floor is set at 32% / 27%.
   Raise it when coverage grows. Do not lower it to make a change pass — that quietly retires the
   guard.

The main reason the number is not higher is that most of the mod is game-coupled: rendering,
TESRs, GUIs, packet handlers, tile entities, turtle movement and the wired network all need a live
game. That is what the next layer is for.

## 3. In-game assertions

```bash
mkdir -p run/server && echo "eula=true" > run/server/eula.txt
./gradlew gameTestServer
```

`gameTestServer` boots `runServer25` with a test-only `@Mod`
(`computercraftgametest`, `src/gameTest/java`) on the classpath. The mod runs two phases and then
calls `FMLCommonHandler.exitJava` with the result:

| Marker | Meaning |
|---|---|
| `[CC-GAMETEST] ok   <check>` | one assertion passed |
| `[CC-GAMETEST] FAIL <check>` | one assertion failed |
| `[CC-GAMETEST] n/m checks passed` | summary |
| `CC_GAMETEST_OK` | every assertion passed; exit code 0 |
| `CC_GAMETEST_FAILED` | at least one failed, or the run threw; exit code 1 |

**Phase 1 — server thread, at `FMLServerStartedEvent`.** The overworld exists and block mutations
are legal. `ServerGameTests` checks registries, the turtle/pocket upgrade tables, and the peripheral
provider chain. The provider checks are the important ones:

- a chest resolves to `inventory` with **exactly** the six method names we expect — this pins the
  method surface against an accidental rename or an added helper;
- the resolved inventory peripheral is `IPeripheralTargeted` and its target is the chest tile —
  `pushItems`/`pullItems`/`pushFluid`/`pullFluid` find their peer through that, so losing it breaks
  transfer between peripherals with no error;
- a furnace (which *is* an `IInventory`) is claimed by the game-test provider registered in
  `preInit` — proving that a `preInit` provider is consulted **before** ComputerCraft's generic
  `inventory` module. This is the mechanism the add-on work depends on;
- a provider registered *later* is consulted but does not displace `inventory` — proving the "first
  non-null wins, registration order decides" rule;
- two resolutions of the same chest are `equals` but are **not** the same instance — `Computer`
  builds a fresh peripheral per lookup and relies on `equals` to decide whether to re-attach;
- the wired modem reports `modem` + `peripheral_hub` through `IMultiTypePeripheral`, primary type
  first.

**Phase 2 — worker thread.** A computer can only boot and attach peripherals from the tick loop, so
blocking the server thread would deadlock. `ComputerGameTests` places a computer next to the probe
block and a chest, keeps the chunk forced, and waits for the attach. It then asserts attach-once, a
valid attachment name, that both the probe and the chest are visible through
`getAvailablePeripherals()` by side name, that the named lookup returns the same instance, and that
`shutdown()` detaches exactly once.

### Adding a check

- Server-thread checks go in `ServerGameTests.runAll` and use `check("description", condition)`.
- Anything that needs the tick loop goes in `ComputerGameTests.run`.
- Prefer asserting a **contract that would otherwise regress silently**: ordering, method names,
  identity/equality, target forwarding, registry names. Value-level assertions are better placed in
  a unit test.
- A failing check must never throw: one broken registry entry should not hide the rest.

### Build-time guards

- The `gameTest` source set compiles with `--release 8`. FML 1.7.10 scans every classpath entry with
  ASM 5.0.3, which cannot read class files above Java 8, and JvmDowngrader only covers the `main` and
  `test` source sets. Without the release flag the build succeeds and FML silently skips the entry —
  the game test would report success having run nothing. `verifyGameTestBytecode` asserts every
  game-test class is class file version ≤ 52 for the same reason.
- The source set is only on the run classpath for `-PgameTest`, `gameTestServer` or `-PsmokeTest`,
  so it never ships. `check` compiles it and runs the bytecode guard, but does not boot a game.

### Runtime notes

- The game-test mod claims **furnaces** so it can prove provider precedence. That is fine in a test
  run and would not be fine anywhere else — do not copy the pattern into `main`.
- A dedicated server with no players unloads every chunk it can, and a stale computer tile whose
  block has been discarded makes ComputerCraft's own `updateEntity` throw, which kills the server
  before the test can report. `ComputerGameTests.keepAlive` re-forces the chunk (both chunks — the
  computer sits on a boundary) and restores the block at the start of every tick. If a run hangs at
  the attach wait, check `block restores=` in the failure line: a large number means the chunk was
  not staying loaded.
- `fml.queryResult=confirm` is set for game-test runs so a reused dev world referencing removed mods
  does not block on an FML prompt.

## 4. Boot smoke test

```bash
./gradlew runServer25 -PsmokeTest          # dedicated server
xvfb-run -a ./gradlew runClient25 -PsmokeTest   # client, needs a display
```

`SmokeTestHook` (in `gameTest`, not `main`) waits for `WorldEvent.Load`, sleeps
`computercraft.smokeTest.delay` (default 2000 ms, `-PsmokeTestDelay` to change), prints
`CC_SMOKE_TEST_OK` and exits 0.

It exits at world load rather than at FML load-complete on purpose: exiting earlier races
spawn-chunk generation, so a broken world would still report success. A client boot additionally
depends on graphics drivers, which is why CI marks that job non-blocking.

## 5. CI

`.github/workflows/build-and-test.yml` runs the shared GTNH workflow (build + unit tests +
coverage floor). `.github/workflows/game-test.yml` adds the two game layers:

| Job | Command | Blocking |
|---|---|---|
| `game-test` | `./gradlew gameTestServer` | yes — grep for `CC_GAMETEST_OK`, fail on `CC_GAMETEST_FAILED` |
| `server-smoke` | `./gradlew runServer25 -PsmokeTest` | yes — grep for `CC_SMOKE_TEST_OK` |
| `client-smoke` | `xvfb-run -a ./gradlew runClient25 -PsmokeTest` | no (`continue-on-error`) |

Both log-checking steps grep **every** `run/server/logs/*.log`, not just `latest.log`: FML also
writes `fml-junk-earlystartup.log`, which sorts before it.

## 6. What is deliberately not covered

| Not covered | Why | Where it could go |
|---|---|---|
| Client rendering, GUIs, TESRs | Needs a GPU/display; a headless assertion would test a mock | Client smoke boot + manual pass |
| Peripheral behaviour over the wired network | Needs two computers and a cable network; timing-sensitive | A `gameTest` phase 3 with two computers |
| Turtle movement, digging, block protection | Needs a turtle tile, fuel and a tick loop | `gameTest` with a placed turtle |
| World migration (Postea) | Needs two mod versions in one instance | Manual pack test |
| The Lua ROM | Already covered headless through the real BIOS (`BiosBootTest`, `BiosBatch*HeadlessTest`) | — |

If a feature cannot be tested at any of these layers, say so in the PR rather than adding a test that
only asserts a mock.
