# Testing ForgeMultipart Cable Compatibility

The optional ForgeMultipart 2.0.1 integration adds multipart cable and wired-modem parts through the isolated
`dan200.computercraft.compat.fmp` package. Block cables remain supported, and existing `CC-Cable` blocks convert lazily
when an FMP part is placed against or into their block space.

## Automated checks

### ForgeMultipart present (default)

```sh
./gradlew test --console=plain
./gradlew gameTestServer --console=plain
./gradlew check --console=plain
```

`dependencies.gradle` includes `com.github.GTNewHorizons:ForgeMultipart:2.0.1:dev` on the compile classpath and, by
default, on the dev/test runtime with its CodeChickenCore and Scala runtime dependencies. The server boot log should
contain:

```
[ComputerCraft] ForgeMultipart integration enabled (ForgeMultipart 2.0.1).
```

New coverage:

- `src/test/java/dan200/computercraft/compat/fmp/FmpVersionTest.java` — version gate parsing and 2.0.0+ comparison.
- `src/test/java/dan200/computercraft/compat/fmp/FmpPartTest.java` — part slot masks, geometry, NBT/desc round trips,
  item `newPart` direction/support rules and block fallback upgrade, converter metadata/state mapping (including
  metadata 12/14/15, missing tile, and wrong block), node lookup and removed/unloaded filtering, tick-flag pinning
  (`PartCable`/intermediate false, `PartModem` true), lifecycle cache/bridge cleanup, cover occlusion of cable
  connection/render/bounds/collision, mixed block/multipart multi-hop/cycle/distance-cap traversal, generalized
  `createWiredNetworkBridge` endpoints and packet forwarding, remote peripheral event timing, and `FmpItemCable`
  damage/unlocalized/fallback behavior. Skipped by JUnit assumption and Gradle wildcard exclusion when the FMP runtime
  is absent.
- `src/gameTest/java/dan200/computercraft/gametest/MultipartGameTests.java` and `FmpGameTestImpl.java` — FMP factory and
  converter registration, part placement, `BlockCable.isCable` and neighbor arms/bounds, peripheral provider side and
  types, drops/pick, block conversion for all three metadata families preserving label/access/id, intermediate split,
  `FmpItemCable.onItemUse` with a fake player (including rejected placement fallback and block wall modem upgrade),
  cable item damage/creative subitems, mixed block/multipart packets and peripheral discovery, local peripheral naming
  (`inventory_777`, `inventory_888`), removal/slot-conflict behavior, `PartModem` right-click activation with a
  recording fake player (chat keys/args, access toggle, local name persistence, remote wrapper
  `peripheral`/`peripheral_detach` events), two-multipart-tile and block-to-multipart bridges created through
  `ComputerCraftAPI.createWiredNetworkBridge` (validity, bidirectional packets with distance 3, remote visibility,
  detach, and part-removal auto-invalidation), and mixed bridge endpoints.

### ForgeMultipart absent

```sh
./gradlew test gameTestServer --console=plain -PwithoutForgeMultipart
```

This omits ForgeMultipart, CodeChickenCore, unimixins, and Scala from the dev/test runtime. Compilation still sees the
FMP API through `compileOnly`/`testCompileOnly`, so the compat classes compile, but `FmpCompat.isAvailable()` is false
and the block `ItemCable` is selected. `FmpPartTest*` (the class and its nested test helpers) is excluded from test
discovery by Gradle configuration because JUnit reflects over FMP-typed classes; `FmpVersionTest` still runs. The game
tests verify the gate is off, no FMP item class is selected, `WiredNodes` resolves only the block cable endpoint, and
normal block cable registration and the block-only wired bridge tests still pass.

If a dev world that previously loaded ForgeMultipart is reused, FML logs a normal "saved with mod ForgeMultipart which
appears to be missing" warning; use a fresh run world to avoid it.

## Residual gaps

- The intermediate `PartModemWithCableIntermediate` split is exercised directly through `scheduledTick()` in the
game test; the fixed server-thread phase at `FMLServerStartedEvent` does not run the real FMP `TickScheduler` world
post-tick loop. A tick-driven check would require handing the assertion to a later tick/worker phase, so the direct
split check remains the deterministic coverage for this path.
- Client-only rendering of multipart cable arms, modem icons, and breaking particles still needs a manual client pass;
geometry, occlusion, bounds, and collision boxes are covered headlessly/in-game on the server side.

## Manual checks in game

1. Install ComputerCraft with ForgeMultipart 2.0.1 in a 1.7.10 pack and confirm the server/client log reports the
   integration enabled. Set `peripheral.enableForgeMultipart=false` in `ComputerCraft.cfg` and confirm block cables
   remaining functional without the integration log line.
2. Place cable items to create multipart cables, including next to an existing block cable; confirm arms, bounds,
   collision, breaking particles, pick-block, and drops.
3. Place a wired modem item against a solid support next to a cable block or multipart cable; confirm the modem appears
   on the support face, converts the block cable when needed, and exposes `modem` + `peripheral_hub` only on that face.
4. Right-click the modem and confirm the chat messages and peripheral access toggle match a block wall modem.
5. Place a torch/cover or another slot-6 part; confirm occlusion suppresses cable arms appropriately and a second cable
   in the center slot is rejected.
6. Build a mixed block-cable and multipart-cable network with a chest and modems; verify `getNamesRemote`,
   `callRemote`, `modem.transmit`, and `rednet` messages, then remove parts and confirm remote entries detach.
7. Uninstall ForgeMultipart only after converting any multipart cables/modem parts back to blocks; multipart parts
   cannot load without FMP.
