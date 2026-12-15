# Implementation Recommendation Spike: Wired-Network Passthrough and ForgeMultipart Cables

Status: Spike complete — recommendations for review  
Date: 2026-12-15  
Branch: `spike/network-bridge-multipart` (cut from `main` at `020fcf2`)

Inspected inputs and external revisions:

| Source | Revision / scope |
|---|---|
| `docs/CC_NETWORK_BRIDGE.md` | 2026-12-07 proposal for Compact Machines passthrough |
| `docs/CC_API_EXPOSURE_PLAN.md` §4.3 | Prior decision to cancel the cable connectivity seam and remove ForgeMultipart |
| `migrate/CCTweaksSourceCode` | Read-only prior art; its multipart support used ASM patches against an older CC |
| `MrFuzzihead/CompactMachines-Legacy` | `main` at `d99fd648d467f5382533afc7985e19df1566ab73` |
| `GTNewHorizons/ForgeMultipart` | `master` at `6380087bab63c2c427e505418095155be7a2aefb` (tag `2.0.1`) |

Local line references are against this branch's base (`020fcf2`). Upstream references are by file and method at the revisions above.

---

## Executive summary

Both asks are feasible without mixins or unsafe reflection, but neither should be built as originally sketched.

| Ask | Verdict | Recommended approach | Rough effort | Main constraint |
|---|---|---|---|---|
| 1. Compact Machines wired-network passthrough | **Go** | Add a small public `IWiredNetworkBridge` handle that inserts a **virtual edge into the existing `TileCable` BFS traversal**. | Medium in CC-Legacy; small/medium in CompactMachines-Legacy | Server-thread lifecycle and chunk unload ordering; no packet buffering across unloaded endpoints |
| 2. Multipart-compatible CC cables | **Conditional go** | Extract a shared wired-node layer, then add an optional `compat.fmp` module with native `PartCable` / `PartModem` parts and lazy block conversion. | Large | FMP's center slot (slot 6) is exclusive: cables can share a block with covers and face/edge/corner microblocks, **not** with another center-slot cable part such as OpenComputers' cable |

The two asks share one architectural foundation: today the wired network is hard-coded to `TileCable` and `BlockCable.isCable`. Extracting `IWiredNode` / `WiredNetwork` / `WiredNodes` makes both features much smaller and less fragile:

1. The bridge becomes a peer edge traversed by `WiredNodes.searchNetwork`; packet routing, peripheral discovery, distance calculation, and loop prevention all work through one mechanism.
2. A ForgeMultipart cable part implements `IWiredNode` and joins the same network, so block cables and multipart cables interoperate automatically.

Recommended order: **shared node extraction → bridge API (ship and integrate with Compact Machines) → optional FMP compatibility** (only if the slot-6 limitation is acceptable).

Important policy note: `docs/CC_API_EXPOSURE_PLAN.md` §4.3 deliberately retired the earlier cable-connectivity seam and removed ForgeMultipart from the build because no maintained consumer remained. Ask 2 reverses that decision. It needs explicit sign-off and an amendment to that plan; it should not be slipped in as an implementation detail.

---

## 1. Verified baseline

### 1.1 ComputerCraft-Legacy wired network

Current model (`src/main/java/dan200/computercraft/shared/peripheral/modem/`):

- **No persistent network object or registry.** `TileCable extends TileModemBase implements INetwork` (`TileCable.java:49`). A "network" is the connected component found by on-demand BFS.
- **Traversal:** `TileCable.searchNetwork` (`TileCable.java:834-843`) allocates a unique search ID and calls `visitBlock` (`:778-832`), which visits each `TileCable` once per search, expands through six neighboring blocks accepted by `BlockCable.isCable`, and stops expanding once `distanceTravelled >= 256`. `enqueue` (`:765-776`) performs the cable check.
- **Recognized cable blocks:** `BlockCable.isCable` (`shared/peripheral/common/BlockCable.java:19-34`) accepts `CC-Cable` metadata types `Cable` (13) and `WiredModemWithCable` (6–11), plus `CC-WiredModemFull`. A bare `WiredModem` without cable is not part of a wired network.
- **Distance semantics:** the starting tile is enqueued at distance 1 and visitors receive `distanceTravelled + 1`, so the starting tile reports 2, each additional cable hop adds 1, and the maximum reported distance is 256. Wired transmit ignores `range` and coordinates; `TileCable.Packet` only carries `channel`, `replyChannel`, `payload`, and `senderObject` (`:850-858`).
- **Packet delivery:** `TileCable.transmit` (`:563-574`) enqueues on the transmitter tile. `updateEntity` (`:510-537`) runs only on the server and drains the queue through `dispatchPacket` (`:648-656`), which BFS-visits every tile and calls `receivePacket` (`:657-667`). Receivers are stored per channel in `m_receivers` (`:54`); `ModemPeripheral` registers one `SingleChannelReceiver` per open channel (`ModemPeripheral.java:65-84`) and skips the sender by object identity (`:247-250`).
- **Peripheral discovery:** `findPeripherals` (`TileCable.java:669-698`) runs on the server when `m_peripheralsKnown` is false, but only for nodes where `canExposePeripheral()` is true (`WiredModemWithCable`; `TileWiredModemFull` overrides it to true). It refreshes each visited node's adjacent local peripheral, collects names into `m_peripheralsByName`, and syncs attached modem peripherals. `TileCable.Peripheral` (`:872-1120`) exposes `modem` plus `peripheral_hub`, and `RemotePeripheralWrapper` (`:1121-1256`) manages attach/detach, remote calls, and merged availability.
- **Threading contract (pinned by recent work):** `refreshLocalPeripheral` (`:723-746`) reads the world and runs on the server thread. Worker-facing `attach`/`detach` and `getConnectedPeripheral*` read volatile cached fields and synchronized maps only (`TileCable.java:64-97`, `TileCable.Peripheral.attach/detach` `:1081-1103`). Any new network or bridge code must stay on the server thread.
- **Lifecycle gap:** `TileCable` only overrides `destroy()` (`:175-186`); it has no `invalidate()` or `onChunkUnload()` override. Also, `onNeighbourChange` (`:262-298`) calls `networkChanged()` only when `m_peripheralAccessAllowed`, so a plain cable split can leave peripheral maps stale until another trigger. Packet routing rescans every packet and is not stale.

### 1.2 CompactMachines-Legacy tunnel model

At `MrFuzzihead/CompactMachines-Legacy` commit `d99fd648d467f5382533afc7985e19df1566ab73`:

- **Tunnel identity is positional and persistent by mapping, not by a stored link.** `TileEntityTunnel` stores public `coords` (room ID) and `side` (0–5), persisted in NBT (`src/main/java/org/dave/CompactMachines/tileentity/TileEntityTunnel.java:65-66, 751-775`). `MachineSaveData.tunnels` maps `(roomId, side)` to a room-wall coordinate (`machines/MachineSaveData.java:47, 524-553`). `TileEntityMachine` stores `coords` and is registered in `EntangleRegistry`; `WorldCoords` carries dimension and coordinates.
- **Resolution is dynamic.** `TunnelLinkResolver` finds/validates the tunnel and resolves the opposite tiles: `findTunnel` (`machines/tools/TunnelLinkResolver.java:46-68`), `getInsideTile(machine, side)` (`:194-207`), `getOutsideTile(tunnel)` (`:209-225`), and private `findMachine` (`:373-403`). There is no persistent direct reference from tunnel tile to outside tile.
- **Existing passthrough integrations delegate to the opposite endpoint.** `TileEntityTunnel` implements inventory, fluid, RF, EU, AE2 grid host, gas, mana, bundled redstone, pneumatic, and essentia interfaces by forwarding through `TunnelLinkResolver`. AE2 is the closest precedent for cross-dimension networking: `AESharedStorage` creates grid nodes and joins them with `createGridConnection` (`integration/appeng/AESharedStorage.java:48-94, 117-137`).
- **Lifecycle hooks already exist:** `TileEntityTunnel.updateEntity` (`:136-160`), `validate` (`:127-134`), `onChunkUnload` (`:255-259`), `invalidate` (`:261-266`); `TileEntityMachine.initialize/deinitialize` (`TileEntityMachine.java:310-335`); `BlockMachine.removedByPlayer`/`breakBlock` (`:198-255`); tunnel placement/removal in `TunnelTools.placeTunnel`/`removeTunnel` (`machines/tools/TunnelTools.java:25-149`). Chunk loading mode is configurable (`ConfigurationHandler.java:115-121`), including "when machine is loaded" mode.
- **No current CC integration.** ComputerCraft is not in CompactMachines-Legacy's dependencies. An earlier peripheral proxy (commit `89b9aabf`, removed in `30bdbd38`) implemented `IPeripheralProvider` by resolving the opposite tile and returning a wrapper. It was only a single-peripheral wrapper, did **not** implement `IPeripheralTargeted` (so `pushItems`/`pullFluid` peer resolution could fail silently), and did not merge cable networks or forward modem packets. Removing it was justified; the replacement below is materially different.

### 1.3 GTNH ForgeMultipart 2.0.1

At `GTNewHorizons/ForgeMultipart` commit `6380087` (tag `2.0.1`):

- **Dependency and license:** Maven coordinate `com.github.GTNewHorizons:ForgeMultipart:2.0.1:dev`; mod ID `ForgeMultipart`; license LGPL-2.1-or-later (`LICENSE.txt`). Keep it compile-time optional and unbundled (`compileOnly`, plus a development-only runtime for tests); do not copy FMP source into CC-Legacy. Record the optional dependency in `NOTICE` and the `AGENTS.md` dependency table.
- **Java-first API since 2.0.0.** Upstream `docs/API.md` says Java consumers should depend on `2.0.0+` and declare `ForgeMultipart@[2.0.0,)`. The intended optional-integration pattern is: isolate all FMP-typed code in a compatibility class loaded only after a mod-presence and supported-version check, and test both absent and present loading. FMP itself still has Scala and unimixins runtime dependencies.
- **Core API:** `TMultiPart`, `TSlottedPart`, `JCuboidPart`, `JNormalOcclusion`, `JIconHitEffects`, `TItemMultiPart`/`JItemMultiPart`, `TileMultipart`, `MultiPartRegistry` (`IPartFactory2`, `IPartConverter`), and `MultipartGenerator`. Parts receive placement, neighbor, chunk load/unload, save/load, tick, render, hit, drop, and conversion callbacks.
- **Slot model is the key limitation.** FMP has 27 slots; face slots are 0–5, center is slot 6, then corner and edge slots. `TSlottedTile.canAddPart` rejects any two parts sharing an occupied slot. A CC cable needs the center/conduit slot 6, which is also where OpenComputers' `CablePart` lives (verified in OC's `CablePart.scala`). A CC cable part can coexist with covers, face/edge/corner microblocks, torches, and similar parts subject to occlusion, but **cannot** share a block space with another slot-6 cable part or center microblock.
- **Converters do not replace blocks.** `IPartConverter` is invoked when a part is placed against a convertible block and converts the tile in that space; converters are probed repeatedly before commit and must not mutate the source. `MultipartSaveLoad`'s tile converter only replaces the tile entity; it does not change the block ID. Automatic chunk-load migration of all existing `CC-Cable` blocks to the multipart block is therefore not safe or supported by FMP alone.
- **Prior CCTweaks implementation:** `migrate/CCTweaksSourceCode/.../integration/multipart/` contains `PartCable`, `PartModem`, `PartModemWithCableIntermediate`, `RegisterBlockPart`, and helpers. It targeted an older CC and depended on ASM patches (`ItemCable_Patch`, `TileCable_Patch`, `BlockCable_Patch`) and its own network node layer. The concepts (slot masks, occlusion probing, bounds/subparts, `FixedRenderBlocks`, transitional converter part) are useful prior art, but the code itself should not be ported. CC-Legacy now has additional classes and contracts (`TileWiredModemFull extends TileCable`, `TileCable.Peripheral`, `ModemState`, server-thread caches, public icon getters) that those patches do not model.

---

## 2. Ask 1 — Compact Machines wired-network passthrough

### 2.1 Verdict and requirement coverage

**Feasible and recommended, with a better design than any option in `docs/CC_NETWORK_BRIDGE.md`.** No mixins, reflection, or access transformers into Minecraft/CC internals are required: CC-Legacy can add a small public API and own the bridge edge internally.

A virtual edge inside the existing BFS satisfies all stated requirements:

| Requirement from `docs/CC_NETWORK_BRIDGE.md` | Outcome with a bridge edge |
|---|---|
| `rednet.send`, `modem.transmit`, ordinary modem messages across the bridge | Yes. One BFS from the transmitter crosses the bridge and calls `receivePacket` on both components; `rednet` is ROM-level on top of `modem.transmit`/`modem_message`. |
| `peripheral.getNamesRemote` / `getMethodsRemote` / `callRemote` across the bridge | Yes. `findPeripherals` uses the same traversal, so the remote component's local peripherals appear in the combined peripheral map and existing `RemotePeripheralWrapper` machinery handles attach/detach/calls. |
| Reply channels, sender identity, payloads, channel 0–65535 | Preserved. `Packet.channel`, `replyChannel`, `payload`, and `senderObject` pass through untouched; validation remains in `ModemPeripheral.parseChannel`. Sender skip still works because `senderObject` is the original transmitting modem. |
| Topology stays separate; bridge is an explicit virtual edge | Yes. Each side keeps its own cable graph; the bridge only adds one traversal edge between endpoints. |
| Removing the bridge, chunk unload, breaking a cable, splitting a network leaves no stale receivers/duplicates/loops | Detach removes the edge and calls `networkChanged()` on both valid sides. Packet routing is recomputed per packet, so no receiver map goes stale. Unloaded endpoints invalidate the bridge. |
| Multiple bridges must not create packet loops | Structurally loop-free. The existing per-search visited mark (`m_lastSearchID` / unique search ID) visits each tile once; parallel bridges collapse to one visit and chains are traversed transitively. No per-packet visited set is needed. |

Distance behavior: with a one-hop edge cost, the existing convention is preserved (start reports 2, each cable hop +1, maximum 256) and crossing a bridge adds 1. A zero-cost bridge is possible if the tunnel should be transparent for distance, but +1 is the simplest graph semantics and keeps remote distance intuitive. Wired `range`/position arguments remain ignored exactly as today.

### 2.2 Assessment of the options in `docs/CC_NETWORK_BRIDGE.md`

| Option | Assessment |
|---|---|
| **A — first-class bridge endpoint API** (`IWiredNetworkEndpoint.transmit` / `setReceiver`, attach/detach bridge) | Directionally right that CC owns lifecycle, but it over-exposes network mechanics. `INetwork` is a `shared` internal type; `IReceiver` is single-channel, and `setReceiver` invites the 65,536-receiver trap the document itself warns about. It also places forwarding/loop logic in each add-on and does not by itself solve peripheral-map merging. Salvageable only as the much smaller handle described below. |
| **B — wildcard packet observer/bridge** | Solves packet forwarding without per-channel receivers, but leaves peripheral discovery/remote calls unsolved unless a second hook is added, and pushes duplicate/loop handling onto add-ons. More public surface and more ways to be wrong. |
| **C — virtual modem/network node** | Conceptually closest, but defining a non-cable node requires new naming, ownership, and peripheral semantics. In the Compact Machines case both endpoints are ordinary `TileCable`s; only the edge between them is new. A full node is more than needed. |
| **D — peripheral hub proxy only** | Insufficient by construction: no cable graph merge, no packet forwarding, and only one adjacent peripheral. The removed CM implementation also lacked `IPeripheralTargeted`. Keep only as an unrelated fallback for machines with no cable. |
| **E — mixin/reflection into `TileCable`** | Reject. Fragile across versions, private traversal/dispatch methods, and the worker/server split makes duplicate and lost-packet bugs likely. Not a supportable cross-mod contract. |
| **F — virtual bridge edge inside existing BFS (recommended)** | Small API, exact current semantics, no per-channel receivers, no exposed internals. One BFS powers packets, peripheral discovery, and invalidation propagation. |

### 2.3 Recommended public API

New public package and interface (path `src/main/java/dan200/computercraft/api/network/`):

```java
package dan200.computercraft.api.network;

/**
 * A virtual wired-network edge between two loaded ComputerCraft cable nodes.
 * Server-thread only.
 */
public interface IWiredNetworkBridge {
    /** True while attached and both endpoint tiles remain loaded and valid. */
    boolean isValid();

    /** Removes the bridge; idempotent and safe after invalidation. */
    void detach();
}
```

Add one reflective entry point to `dan200.computercraft.api.ComputerCraftAPI`, following the existing `getPeripheralAt` pattern:

```java
/**
 * Creates a virtual wired-network bridge between two loaded cable blocks.
 * Server-thread only. Returns null if either argument is not a loaded server-side
 * ComputerCraft wired-network node, if both are the same tile, or if the API
 * implementation is unavailable.
 *
 * The caller owns the returned handle and must call detach() when the link is
 * removed. The bridge invalidates automatically when either endpoint tile is
 * destroyed, invalidated, or unloaded.
 */
public static IWiredNetworkBridge createWiredNetworkBridge(
        net.minecraft.tileentity.TileEntity a,
        net.minecraft.tileentity.TileEntity b)
```

Contract details:

1. **Endpoints:** distinct `TileCable` instances (any subclass, including `TileWiredModemFull`) in loaded server-side worlds, recognized by the wired-node/cable check. Bare wall modems without cable are not network nodes and are rejected. Endpoints may be in different worlds/dimensions.
2. **Ownership:** the caller owns the handle; CC does not persist bridges in NBT. Compact Machines recreates bridges after unload/reload or machine replacement.
3. **Lifecycle:** `create` and `detach` call `networkChanged()` on both valid endpoint components while running on the server thread. Auto-detach happens on endpoint `destroy()`, `invalidate()`, and `onChunkUnload()`. Detach clears both sides before notifying to avoid re-entrancy loops.
4. **Graph semantics:** undirected edge; one-hop cost; parallel bridges are allowed and dedup naturally; bridges chain transitively (A–B–C). If tunnel isolation is ever required, that must be a separate scoping feature, not the default graph edge.
5. **Unloaded behavior:** no packet queue is added. If an endpoint or opposite component is unloaded, the bridge is invalid and packets are dropped, consistent with the existing next-tick wired queue. `isValid()` tells the consumer when to reconcile.
6. **Non-goals:** do not expose `INetwork`, `IReceiver`, `TileCable`, or `Packet` in the public API. Do not change `getAPIVersion()` for an additive hook; bump the mod release instead.

Alternative considered: passing world/coordinate pairs instead of `TileEntity`. Recommended signature is `TileEntity` because Compact Machines already resolves tiles through `TunnelLinkResolver`, and it avoids chunk lookups or mismatched coordinates at the API boundary. CC must still validate both tiles are loaded and server-side.

### 2.4 Where the bridge hooks into CC-Legacy

If the shared node layer from Ask 2 is built, these hooks live in `WiredNodes` and are shared by block and multipart nodes. If Ask 1 ships alone, they can live in `TileCable`.

- **New files:** `api/network/IWiredNetworkBridge.java`; package-private `shared/peripheral/modem/TileCableBridge.java` implementing the handle.
- **`TileCable` state:** add a server-thread-only bridge list next to the existing fields (`TileCable.java:53-63`). Helpers to add/remove bridges and check endpoint validity. Mark bridge list access as server-thread-only in comments.
- **Traversal:** in `visitBlock` (`TileCable.java:778-832`), after the six normal neighbor enqueues, enqueue the peer tile for each valid bridge with distance `distanceTravelled + 1`. The existing visited-ID check (`m_lastSearchID != searchID`) provides dedup and loop prevention across worlds and multiple bridges. Do not touch `transmit`, `dispatchPacket`, `receivePacket`, `findPeripherals`, or `syncPeripherals`; they all inherit bridge traversal through `searchNetwork`.
- **Lifecycle:** detach bridges in `destroy()` (`:175-186`) and add overrides for `invalidate()` and `onChunkUnload()` that detach before delegating to `super`. Detach must notify the surviving side so its peripheral map rebuilds.
- **Reflective target:** add `ComputerCraft.createWiredNetworkBridge(TileEntity, TileEntity)` next to `getPeripheralAt`, and add the method field/lookup/public wrapper in `ComputerCraftAPI`.
- **Recommended hardening while here:**
  - Guard `enqueue` and `refreshLocalPeripheral` with `world.blockExists(x, y, z)` before block/tile reads. `World.getBlock` can force chunk loads; cross-dimension bridges make that risk more visible.
  - Consider making `onNeighbourChange` mark `networkChanged()` for plain cable nodes as well as access-enabled modems. The current access-gated call is a pre-existing stale-peripheral map edge case that also matters for split/re-merge tests. Measure BFS cost before changing the common path.

Threading: API calls and all internal bridge code run on the server thread (`TileEntity.updateEntity`, neighbor callbacks, block removal). No world access is added to worker-facing `TileCable.Peripheral.attach/detach` or cached getters.

### 2.5 CompactMachines-Legacy integration contract

Compact Machines should consume only the public bridge API through an isolated optional integration package:

1. **Build/dependency:** add `compileOnly("com.github.MrFuzzihead:Computercraft-Legacy:<release-with-bridge>:dev")` (and test compile configuration), JitPack repository, and `after:ComputerCraft` in the mod dependency string when CC is present. Use a reflective/mod-isolated loader as the earlier CC proxy did, with `Reference.CC_AVAILABLE = Loader.isModLoaded("ComputerCraft")`, so CC classes are never loaded when CC is absent. No mixins are needed.
2. **Resolve endpoints:** for a tunnel tile, resolve the room-side tile at `tunnel + opposite(side)` and the overworld-side tile at `machine + side` using `TunnelLinkResolver`. `TileEntityTunnel` needs a small public/package path to `findMachine` (or a new `getOutsideTile(TileEntityTunnel)` helper); guard with `blockExists` before `getTileEntity`.
3. **One bridge per tunnel face:** create `ComputerCraftAPI.createWiredNetworkBridge(inside, outside)` only when both endpoints are valid cable nodes. Do not bridge unrelated faces. If a side lacks a cable, detach any bridge and retry when a neighbor changes.
4. **Reconcile:** store the bridge handle as a non-persistent field behind the isolated integration helper. In `TileEntityTunnel.updateEntity` (server side only), revalidate and recreate when invalid/missing; use a dirty flag set by neighbor changes rather than resolving every tick. Hook:
   - `TileEntityTunnel.onChunkUnload` and `invalidate` to detach;
   - `BlockTunnel.onNeighborBlockChange`/`onNeighborChange` and `BlockMachine` neighbor/removal paths (`BlockMachine.java:198-255, 386-393`) to mark tunnels dirty;
   - `TunnelTools.removeTunnel` and room/machine removal to detach promptly;
   - optional config flag matching Compact Machines' existing `enableIntegration*` pattern if packs need an opt-out.
5. **No proxy wrapper:** delete/keep deleted the old `TunnelPeripheralProvider`. Once the bridge exists, a tunnel with cables on both sides exposes all remote peripherals through the normal CC network map, including `IPeripheralTargeted`, and forwards modem/`rednet` traffic.

Open product choices for CC/CM owners: whether CC passthrough is enabled by default per tunnel, whether bridge distance cost is 1 or 0, and whether transitively crossing multiple tunnels is desired. The default graph edge is transitive; per-tunnel isolation would require explicit bridge scoping in the traversal.

### 2.6 Test plan for Ask 1

Following `docs/TEST_HARNESS.md`:

- **Unit (JUnit 5 + Mockito, run against downgraded output):**
  - Pin `ComputerCraftAPI.createWiredNetworkBridge` and `IWiredNetworkBridge` in `AddonApiSurfaceTest`; test that the reflective hook returns null cleanly when endpoints are null/non-cables/remote.
  - Extract or expose a package-private traversal helper so headless tests can assert: distances with no bridges unchanged; bridge adds one hop; 256 cap; parallel bridges visit once; 3-node cycles terminate; invalid/unloaded endpoints are skipped without touching their worlds; `detach` calls `networkChanged()` once per valid side and is idempotent.
  - Worker-thread contract test (extend `TileCableLocalPeripheralCacheTest`): no new world reads from worker-facing `attach`/`detach` paths.
- **In-game (`./gradlew gameTestServer`, `src/gameTest`):**
  - Server-thread checks: create two separate cable runs, connect via bridge, assert `isValid()`, remote peripheral visibility (`getType`/`getMethods`/`callRemote`), packet forwarding with channel 0 and 65535, reply channel, payload, sender skip, and expected distance.
  - `rednet.send`/`rednet.receive` across the bridge, and `peripheral.getNamesRemote`/`callRemote` against a remote peripheral.
  - Parallel bridges deliver once; 3-network chain/cycle terminates; detach removes remote peripherals and invalidates handle; breaking an endpoint cable auto-invalidates and refreshes surviving side.
  - Cross-dimension test using a second loaded world (for example, the Nether) to reproduce the actual Compact Machines condition.
  - Chunk unload/reload of one endpoint and split/re-merge of a cable run with no stale receivers or peripheral wrappers.
  - Reuse `ComputerGameTests`' two-computer/modem setup to add the currently uncovered wired-network peripheral integration check.
- **Boot:** `./gradlew runServer25 -PsmokeTest` with no bridges remains the FML load guard.

### 2.7 Risks and open questions (Ask 1)

- **Chunk loading during BFS:** existing `BlockCable.isCable` calls can load chunks; cross-dimension traversal makes this more important. Add `blockExists` guards and test.
- **Pre-existing topology notification gap:** `TileCable.onNeighbourChange` only notifies when peripheral access is enabled. Decide whether to fix it as part of this work (recommended) or have Compact Machines mark tunnels dirty on neighbor change.
- **Tile lifecycle ordering:** confirm in game tests that `onChunkUnload`, `invalidate`, and `destroy` detach both sides and trigger the right peripheral detach events. `TileWiredModemFull` inherits `TileCable`, so verify bridge cleanup on full modems too.
- **API permanence:** `docs/CC_API_EXPOSURE_PLAN.md` cautions against one-consumer public seams. Keep the surface to one interface and one hook; do not expose network internals prematurely.
- **Distance change:** crossing a bridge adds 1 to wired distance (current start value 2, max 256). Confirm no consumer assumes distance only reflects physical cable hops.
- **CM development runtime:** Compact Machines cannot easily boot both CC and its required lwjgl3ify runtime in its own dev environment. Primary integration testing should live in CC-Legacy's game tests; Compact Machines should isolate/stub the integration and manually verify in a pack.
- **Decisions needed:** endpoint signature (`TileEntity` recommended), bridge hop cost, drop-vs-queue when an endpoint is unloaded, transitive vs isolated graph semantics, and whether CC passthrough is opt-in in Compact Machines.

---

## 3. Ask 2 — ForgeMultipart-compatible cables

### 3.1 Verdict and scope boundary

**Feasible with GTNH ForgeMultipart 2.0.1 as an optional compile-time integration, but it is a feature-sized refactor, not a small patch.** The reason is architectural: today cable topology is hard-coded to `BlockCable.isCable` and `TileCable` casts throughout `searchNetwork`, while FMP stores parts inside a generated `TileMultipart` tile.

Recommended verdict: **conditional go**, only after resolving that the desired coexistence is with covers and face/edge/corner microblocks. FMP cannot place a CC cable alongside another center-slot cable such as OpenComputers' `CablePart`. If the goal is "CC cables beside any other mod's cable in one block," FMP does not deliver it; do not take on the refactor for that goal.

If approved, use **dual-mode placement + shared wired-node layer + lazy conversion**:

- Existing `TileCable` blocks remain valid and network-interoperable in old and mixed worlds.
- When FMP is present and compatible, new placements create multipart parts.
- Both part cables and block cables implement/join the same shared wired node layer.
- Existing `CC-Cable` blocks are converted lazily when an FMP part is placeable in that space, not migrated globally on chunk load.
- Keep the full wired modem (`CC-WiredModemFull`) as a normal block initially.

### 3.2 Options assessed

| Option | Assessment |
|---|---|
| **(a) Multipart-native cable replaces the block whenever FMP is present** | Good long-term end state, but global replacement of existing blocks is not safe through FMP's tile converter (it leaves the block ID in place). Would require custom world migration and risks old worlds. Not recommended as the initial approach. |
| **(b) Dual-mode: keep blocks; new placements create parts; lazy conversion on touched blocks** | Best compatibility and deployability. Mixed block/part networks interoperate through the node layer. Turtles, commands, and existing worlds keep working. Recommended alongside (c). |
| **(c) Shared adapter/node layer between `TileCable` and parts** | Necessary for any native multipart integration and also the foundation for Ask 1. Extract the network core and generalize modem peripheral hosts. Recommended. |
| **(d) Separate add-on mod or ASM/mixin patch** | Not recommended. The prior cable seam was withdrawn in `docs/CC_API_EXPOSURE_PLAN.md` §4.3; CCTweaks' old multipart support relied on ASM patches against old CC internals and does not fit current `TileCable`/`TileWiredModemFull`. A separate add-on would duplicate network logic or reintroduce fragile patches. |

### 3.3 Shared wired-node layer (core, no FMP imports)

Place in `src/main/java/dan200/computercraft/shared/peripheral/modem/`:

1. **`IWiredNode`** — implemented by `TileCable` and FMP node hosts. Suggested responsibilities:
   - location: world, x, y, z;
   - topology: `isNodeDestroyed()`, `canConnect(ForgeDirection dir)` (external cable arm allowed), `isConduit()` (`Cable`, `WiredModemWithCable`, full modem, `PartCable`; false for a bare wall modem);
   - same-block internal links are handled by the resolver (for example `PartCable` ↔ `PartModem` at cost 0), matching block behavior;
   - caches/peripherals: `markNetworkDirty()`, `canExposePeripheral()`, `refreshLocalPeripheral()`, `collectLocalPeripherals(map)`, `getLocalPeripheralNameForSide(side)`;
   - modem tracking: add/remove attached `WiredModemPeripheral`; `getNetworkPeripherals()`.
2. **`WiredNetwork`** — extracted from current `TileCable` network state and methods: receiver map, transmit queue, peripheral map, attached peripheral set, dirty flags; `addReceiver`/`removeReceiver`/`transmit`, `update(IWiredNode)`, `networkChanged(...)`, `dispatchPacket`, `findPeripherals`, `getNetworkPeripherals`. Preserve existing locking (`synchronized` on queues/maps), volatile semantics, and server-thread ownership.
3. **`WiredNodes`** — resolver and optional lookup SPI:
   - `getNodes(IBlockAccess world, x, y, z)`: returns nodes for `CC-Cable` and `CC-WiredModemFull` tiles, then consults an optional registered `IWiredNodeLookup` (the FMP compat module) for `TileMultipart` parts;
   - `isCable(IBlockAccess world, x, y, z)`: true if any node there is a conduit; `BlockCable.isCable` delegates here so existing block rendering, bounds, and neighbor checks see multipart cables automatically;
   - `registerLookup(IWiredNodeLookup)` / default absent means zero behavior change;
   - `searchNetwork(IWiredNode start, INodeVisitor visitor)`: BFS over nodes, internal same-block edges at cost 0, external edges via `canConnect` on both sides, visited-ID dedup, and the **exact** existing distance arithmetic (start enqueued at 1, visitor receives `distance + 1`, expand while `< 256`) so `modem_message` distances are byte-identical.
4. **Generalize the modem peripheral and local-peripheral state:**
   - Extract `TileCable.Peripheral` into a shared host-based modem peripheral (preserve `modem` + `peripheral_hub`, `IPeripheralTargeted`, `equals` by host identity, remote method/event behavior, and `ModemState`/receiver registration).
   - Share the wall-modem local-peripheral fields/NBT (`peripheralAccess`, `peripheralID`, `label`, `dir`, cached local peripheral/name/dirty) via a small helper so `PartModem` uses the same NBT keys, `IDAssigner` naming file, and server-thread cache semantics. Keep worker-facing getters pure cache reads.
   - `TileCable` delegates network state to `WiredNetwork` and implements `IWiredNode`, preserving all public/protected signatures and `TileWiredModemFull` behavior. Existing tests (`TileCableExposureTest`, `TileCableLocalPeripheralCacheTest`, `TileWiredModemFullTest`, `ModemStateTest`, `WiredModemTypesTest`, `WiredModemPeripheralTest`, `WiredModemLocalPeripheralTest`, `AddonApiSurfaceTest`) must pass unchanged in block mode.

### 3.4 Optional ForgeMultipart compatibility module

Isolate all `codechicken.*` imports in `src/main/java/dan200/computercraft/compat/fmp/`:

- **`FmpCompat`** (no FMP imports): checks `Loader.isModLoaded("ForgeMultipart")`, a config flag, and parsed FMP version `>= 2.0.0`; then initializes `FmpCompatImpl` and catches `Throwable`/`NoClassDefFoundError`, logging once and falling back to block mode.
- **`FmpCompatImpl`** (FMP imports): registers part factories, converters, peripheral provider, node lookup, and item selection.
- **`PartCable`** (`extends JCuboidPart`, implements `TSlottedPart`, `JNormalOcclusion`, `JIconHitEffects`, node host):
  - slot mask `1 << 6` (`PartMap.CENTER`);
  - center occlusion box plus temporary arm probe using `tile().canReplacePart(this, this)` to compute the six connection bits (CCTweaks' occlusion-probe concept);
  - bounds/subparts/raytrace layout for center and each connected arm; render via a `FixedRenderBlocks`-based static renderer using existing `TileCable` texture getters, or add public cable side/core texture getters if needed;
  - `save`/`load` for label and any state; `writeDesc`/`readDesc` for client-relevant state;
  - drops/pick return `PeripheralItemFactory.create(PeripheralType.Cable, ..., 1)`; hardness mirrors current cable behavior;
  - `doesTick()` initially true with server-side guard for simplicity; note that FMP puts ticking parts in the dynamic list and triggers TESR overhead for the whole multipart tile. If profiling shows a problem, introduce a shared server ticker registry and `doesTick() == false`.
- **`PartModem`** (`extends JCuboidPart`, implements `TSlottedPart`, `JNormalOcclusion`, `JIconHitEffects`, modem host):
  - direction 0–5; slot mask `1 << direction`; face occlusion/bounds matching current wall modem geometry;
  - returns peripheral only from its facing side (`getPeripheral(side)` when `side == direction`);
  - uses the shared modem peripheral host and local-peripheral state; `canExposePeripheral()` is true when a co-located `PartCable` exists (the equivalent of `WiredModemWithCable`);
  - `activate` toggles peripheral access on the server with the same chat feedback and desc update; drops/pick return the wired modem item with label; refreshes local peripheral on server thread; support-loss handling when the block behind the modem disappears.
- **`PartModemWithCableIntermediate`** (transitional converter part): slot mask combines cable center and modem face; on server `scheduledTick`, removes itself and adds `PartModem` plus `PartCable`, preserving NBT/state; drops return both items. This handles converting an existing `WiredModemWithCable` block cleanly.
- **`FmpItemCable extends ItemCable implements TItemMultiPart`** (or `JItemMultiPart` forwarding): selected in `ComputerCraftProxyCommon.registerItems()` when compat is active, preserving item IDs, metadata 0/1, recipes, and `PeripheralItemFactory` behavior. `onItemUse` tries FMP placement at the clicked/offset position, respecting `canPlacePart` and support rules; if rejected, falls back to `super.onItemUse` block behavior. `newPart` returns `PartCable` (cable) or `PartModem` (wired modem, direction determined from clicked face/support); `createPartForClientPreview` returns fresh preview parts.
- **`FmpNodeLookup implements IWiredNodeLookup`**: for `TileMultipart`, inspects `jPartList()` / `partMap(...)` and returns `PartCable`/`PartModem` nodes; exposes conduit status for `isCable`.
- **Peripheral provider:** register a `TileMultipart` `IPeripheralProvider` that returns the modem peripheral from `PartModem` only for the matching side, preserving `modem` + `peripheral_hub` and target behavior. Registering it adds no FMP dependency to core; if FMP is absent it is never registered.

Part factory IDs should be stable: `computercraft:cable`, `computercraft:wired_modem`, `computercraft:wired_modem_cable`. Register an `IPartConverter` for `CC-Cable` returning fresh parts for `Cable`, `WiredModem` (copy direction/access/id/label), and `WiredModemWithCable` (transitional part). Converters run repeatedly as probes and must not mutate the source; copy state only in returned part instances. On committed conversion, use `invalidateConvertedTile()` to prevent duplicate drops/network teardown and preserve modem identity where possible. FMP's `MultipartSaveLoad` converter must **not** be used for chunk-load block replacement.

Rendering and slot behavior: FMP renders parts through its multipart renderer; CC's existing block renderer needs no change once `BlockCable.isCable` delegates to `WiredNodes`. Part rendering, hit boxes, breaking particles, occlusion with covers/microblocks, and NEI/Schematica previews require a client pass.

Data loss warning: if FMP is later removed from a world containing multipart cable/modem parts, those multipart blocks cannot load. Provide clear docs and an optional admin command to convert multipart cable/modem blocks back to `CC-Cable` blocks before uninstalling; do not attempt automatic migration.

### 3.5 Build, licensing, gating, and prior-plan reconciliation

- `dependencies.gradle`: add
  `compileOnly("com.github.GTNewHorizons:ForgeMultipart:2.0.1:dev")` and, for game tests/dev runtime, an optional `runtimeOnlyNonPublishable("com.github.GTNewHorizons:ForgeMultipart:2.0.1:dev")` behind a Gradle property (for example `-PwithoutForgeMultipart`) so both present and absent modes can be exercised. CodeChickenCore comes transitively; pin it explicitly only if resolution requires. Verify Scala/unimixins/CodeChickenCore transitive versions against the convention's dev runtime (Hodgepodge, NEI).
- `ComputerCraft.java`: add `after:ForgeMultipart` to `@Mod(dependencies = ...)` (no hard version range, so packs with older FMP still load CC); perform the `>= 2.0.0` check at runtime before loading FMP classes. Add a config flag (for example `peripheral.enableForgeMultipart`, default enabled when compatible) in `preInit`.
- `NOTICE` and `AGENTS.md`: record ForgeMultipart 2.0.1 as an optional compile-time/dev-only dependency under LGPL-2.1-or-later, unbundled; no FMP source is copied. Upstream's optional-integration guidance is compile-only plus isolated compat classes.
- **Prior decision:** `docs/CC_API_EXPOSURE_PLAN.md` §4.3 canceled the cable connectivity seam and removed ForgeMultipart because no maintained consumer remained, and stated that no seam in that plan should assume multipart classes. This spike intentionally revisits that decision with a concrete consumer (multipart cable support). If approved, amend §4.3 with a link to this spike and keep the FMP module entirely optional/isolated; if rejected, ship only the neutral node seam and do not add FMP.

### 3.6 Test plan for Ask 2

- **Unit tests (`./gradlew test`):**
  - Shared node layer: BFS distances (including start convention and 256 cap), internal `PartCable`/`PartModem` cost-0 link, non-conduit modem exclusion, receiver dispatch order, `networkChanged` propagation, destroyed-neighbor handling, peripheral map collection and naming using fake nodes, plus all existing modem tests unchanged.
  - Gate/version parser and config selection without loading FMP classes.
- **Game tests (`./gradlew gameTestServer` with FMP runtime present, and with the absent-mode flag):**
  - FMP absent: no `codechicken.*` class loading; block placement, upgrade, drops, recipes, and all existing checks still pass; smoke boot passes.
  - FMP present: `FmpItemCable` selected; item IDs/recipes/creative items unchanged; part factory IDs registered; `TileMultipart.addPart` creates cable/modem parts; `BlockCable.isCable` sees multipart nodes; converter converts each `CC-Cable` metadata type preserving direction/access/id/label and drops once; face covers/microblocks coexist and occlude arm connections; another slot-6 part is rejected; peripheral provider exposes `modem` + `peripheral_hub` only on the modem face with correct target; a live computer attaches/detaches a multipart modem once with `computer_` local naming; mixed multipart/block network passes modem messages and `getNamesRemote`/`callRemote`; distances match an all-block network; removing parts splits the network with no stale receivers; chunk unload/reload leaves no stale state; NEI/preview part creation does not crash.
- **Client pass:** rendering of center/arms and modem textures, selection/collision boxes, hit particles, cover/microblock occlusion, and preview/item render.
- Keep the existing JaCoCo floor and coverage report guards.

### 3.7 Risks and open questions (Ask 2)

- **Slot-6 exclusivity** is the biggest scope risk: cables cannot share a block with OpenComputers' center-slot cable or center microblocks. Confirm this is acceptable before committing to the refactor.
- **Refactoring risk:** extracting `TileCable` network logic touches the most thread-sensitive recent code (server-thread cache, full modem subclass, transmit queues). Phase it behind unchanged behavior and existing tests.
- **Ticking/render cost:** a ticking part makes the whole multipart tile dynamic-rendered under FMP. Profile; a shared ticker registry is the fallback.
- **FMP API migration and runtime:** FMP 2.x is a rebuilt Java surface with explicit rules (extend `JCuboidPart`, explicit `TNormalOcclusion`/`TIconHitEffects`/`TItemMultiPart` forwarding, no `scalatraits`). It still needs Scala and unimixins at runtime; test dev-runtime dependency conflicts.
- **Placement and click semantics:** hit depth inside vs. adjacent, wall modem support checks, right-clicking the modem subpart rather than a cable arm, and turtle/FakePlayer placement need in-game checks.
- **Conversion lifecycle:** repeated converter probes, duplicate drops, preserving peripheral IDs/labels, and transitional part tick splitting are easy places to introduce bugs.
- **Data loss on FMP removal:** document the limitation and provide a downgrade command if this is enabled by default.
- **Decisions needed:** accept slot-6 limitation; built-in optional module vs. separate add-on; whether to convert old blocks lazily only; tick implementation; config default; whether `PartModem` should use the same local-peripheral cache or delegate to the block host.

---

## 4. Recommended sequencing and go/no-go

### 4.1 Shared roadmap

1. **Phase 0 — decision and contract freeze (this spike):**
   - Approve Ask 1 API shape (`IWiredNetworkBridge`, `TileEntity` endpoints, one-hop edge, server-thread-only, drop when unloaded).
   - Decide whether to reverse `docs/CC_API_EXPOSURE_PLAN.md` §4.3 for optional FMP support and accept the slot-6 limitation.
   - Record whether the bridge and FMP work ship together or bridge ships first. **Recommendation: bridge first; do not gate Compact Machines on the FMP refactor.**
2. **Phase 1 — shared wired-node layer (medium):**
   - Extract `IWiredNode`, `IWiredNodeLookup`, `WiredNetwork`, `WiredNodes` from `TileCable`; keep block behavior, distances, locks, names, and public API identical.
   - Add unit tests with fake nodes in block mode. This phase is useful even if only Ask 1 proceeds, because the bridge can then hook into `WiredNodes` instead of embedding another special case in `TileCable`.
3. **Phase 2 — Ask 1 bridge API and Compact Machines integration (medium):**
   - Add `IWiredNetworkBridge`, `TileCableBridge`/node bridge, `ComputerCraftAPI` hook, lifecycle hooks, `blockExists` guards, and the `onNeighbourChange` decision.
   - Add unit and game tests, including cross-dimension and chunk unload.
   - Tag/publish a CC-Legacy release containing the API.
   - Open a separate branch/PR in `MrFuzzihead/CompactMachines-Legacy` for optional CC integration and test in a pack.
4. **Phase 3 — Ask 2 optional ForgeMultipart compatibility (large, conditional):**
   - Add optional dependency/gate/config and `compat.fmp` parts, item, factories, converter, provider, and node lookup.
   - Run present/absent test modes, game tests, and client pass.
   - If slot-6 coexistence is unacceptable or no owner wants to maintain the compat module, stop after Phase 1/2; the shared node seam remains useful without FMP.

### 4.2 Recommendation summary

- **Ask 1:** implement. The virtual bridge edge is strictly better than the options in `docs/CC_NETWORK_BRIDGE.md`: smaller API, exact existing packet/peripheral semantics, loop-freedom by construction, no per-channel receivers, and no fragile reflection. Compact Machines only needs to resolve its two tunnel endpoints and manage one bridge per face.
- **Ask 2:** feasible but not a quick win. ForgeMultipart 2.0.1's Java API and converters support a native optional integration, but CC cables first need a shared network node layer, and FMP's slot-6 rule limits coexistence to covers and non-center parts. Treat it as a separate, later, explicitly approved feature; do not copy CCTweaks' ASM patches or use FMP's tile converter as a chunk-load migrator.
- **Shared outcome:** the node-layer extraction is the one design decision that makes both asks simpler and keeps block cables, bridge edges, and future multipart cables on a single traversal and peripheral model.

---

## 5. Key files and references

| Area | Path / reference |
|---|---|
| Bridge proposal being evaluated | `docs/CC_NETWORK_BRIDGE.md` |
| Prior cable/FMP decision | `docs/CC_API_EXPOSURE_PLAN.md` §4.3 (lines 301-337) |
| CC wired network core | `src/main/java/dan200/computercraft/shared/peripheral/modem/TileCable.java` |
| CC cable block/item | `shared/peripheral/common/BlockCable.java`, `ItemCable.java` |
| CC modem peripheral contract | `shared/peripheral/modem/ModemPeripheral.java`, `ModemState.java`, `WiredModemLocalPeripheral.java` |
| CC public API hook pattern | `api/ComputerCraftAPI.java`, `ComputerCraft.java` |
| CC test harness | `docs/TEST_HARNESS.md`, `src/test/java/...`, `src/gameTest/java/...` |
| CCTweaks multipart prior art (read-only) | `migrate/CCTweaksSourceCode/main/java/org/squiddev/cctweaks/integration/multipart/` |
| Compact Machines tunnel model | `MrFuzzihead/CompactMachines-Legacy@d99fd648`: `TileEntityTunnel.java`, `TunnelLinkResolver.java`, `MachineSaveData.java`, `TunnelTools.java`, `BlockTunnel.java`, `BlockMachine.java` |
| ForgeMultipart API guide | `GTNewHorizons/ForgeMultipart@6380087`: `docs/API.md`, `docs/RELEASE_NOTES.md`, `docs/api/CUSTOM_PARTS.md`, `docs/api/BLOCK_CONVERTERS.md`, `LICENSE.txt` |
