# Testing the Wired-Network Bridge

This guide covers the Compact Machines wired-network passthrough work on:

- ComputerCraft-Legacy branch `feat/cc-wired-network-bridge` (branched from `spike/network-bridge-multipart`)
- CompactMachines-Legacy branch `feat/cc-wired-network-bridge` (branched from `main`)

The CC-Legacy side adds `IWiredNetworkBridge` and `ComputerCraftAPI.createWiredNetworkBridge(TileEntity, TileEntity)`. Each endpoint tile may be a loaded server-side `TileCable` block or a `TileMultipart` with a valid conduit `PartCable` node (`WiredNodes.findBridgeEndpoint` resolves it). The Compact Machines side reconciles one bridge per tunnel face and uses reflection only, so it does not require a compile-time ComputerCraft dependency.

---

## 1. Automated checks

Run these before manual testing. Expected results are from the implementation branch.

### ComputerCraft-Legacy

```sh
cd Computercraft-Legacy
./gradlew check --console=plain
./gradlew gameTestServer --console=plain
```

Expected (with ForgeMultipart present):

- `./gradlew check`: `BUILD SUCCESSFUL` (unit tests, JaCoCo coverage floor, Spotless, Checkstyle).
- `./gradlew gameTestServer`: `272/272 checks passed` and `CC_GAMETEST_OK`.
- With `-PwithoutForgeMultipart`: unit tests exclude `FmpPartTest*`; game tests pass `126/126 checks` and `CC_GAMETEST_OK`.

New coverage:

- `src/test/java/dan200/computercraft/shared/peripheral/modem/TileCableBridgeTest.java` — creation validation (including same-world/different-world and same-position rules), idempotent detach/cache invalidation, packet forwarding and exact distance arithmetic, parallel-bridge/cycle deduplication, channel 0/65535 and reply/payload/sender preservation, `networkChanged()` across the bridge, and detach on `destroy()`, `invalidate()`, and `onChunkUnload()`.
- `src/test/java/dan200/computercraft/compat/fmp/FmpPartTest.java` — generalized bridge endpoints (`PartCable` and block `TileCable`), multipart packet forwarding/detachment, chunk unload/rejoin re-registration without a stale bridge, surviving-side cache notification, and removal invalidation.
- `src/gameTest/java/dan200/computercraft/gametest/WiredBridgeGameTests.java` — live two-network server assertions: remote inventory discovery through a full wired modem hub before/after bridging, bidirectional packets across the bridge with distance 3, and no delivery/discovery after detach.
- `src/gameTest/java/dan200/computercraft/gametest/FmpGameTestImpl.java` — live two-multipart-tile and block-to-multipart bridges created through `ComputerCraftAPI.createWiredNetworkBridge`, including remote peripheral visibility/events, bidirectional packets with distance 3, detach, and part-removal auto-invalidation.
- `src/test/java/dan200/computercraft/AddonApiSurfaceTest.java` — pins the public API signature and bridge interface methods.

### CompactMachines-Legacy

```sh
cd CompactMachines-Legacy
./gradlew check --console=plain
./gradlew gameTestServer --console=plain
```

Expected:

- `./gradlew check`: `BUILD SUCCESSFUL`.
- `./gradlew gameTestServer`: `304/304 server checks passed` and `CM_GAMETEST_OK`.

New coverage:

- `src/test/java/org/dave/CompactMachines/integration/computercraft/ComputerCraftIntegrationTest.java` — no-op when CC is absent, old-API/incompatible-contract rejection, reflection lookup caching, create/reuse/replace reconciliation, retry timing, and config-disable detach.
- `src/test/java/org/dave/CompactMachines/handler/ConfigurationHandlerComputerCraftTest.java` — `Integration.ComputerCraft` default and disabled config path.

The automated Compact Machines checks use a reflection fixture because the new CC-Legacy release is not published to JitPack yet. They do not boot ComputerCraft; the cross-mod manual pass below covers that link.

---

## 2. Build the jars for an in-game test

Both builds produce a normal mod jar and a `-dev` jar. Install the **non-`-dev`** jar from each `build/libs/` directory.

```sh
cd Computercraft-Legacy
./gradlew build --console=plain
# install build/libs/ComputerCraft-<version>-<branch>...-dirty.jar

cd ../CompactMachines-Legacy
./gradlew build --console=plain
# install build/libs/CompactMachines-<version>-<branch>...-dirty.jar
```

Use a disposable 1.7.10 GTNH-compatible instance or the usual dev pack with:

- Minecraft 1.7.10 / Forge 10.13.4.1614
- `lwjgl3ify` (ComputerCraft-Legacy requires it at runtime)
- both jars above
- optional Compact Machines integrations only if you are testing the broader pack

If the two jars are swapped in while a world is already running, restart the client/server rather than hot-swapping.

---

## 3. Manual cross-mod setup

1. Place a **Compact Machine** in the overworld. Choose one face to use for the test.
2. Enter the machine room with a Personal Shrinking Device.
3. Place a **Tunnel** on the room wall face that corresponds to the chosen machine face.
4. Place a ComputerCraft **cable network directly against the tunnel on the inside** (the block adjacent to the tunnel on the room side must be a cable node — plain `Cable` metadata 13, a `WiredModemWithCable`, or a full wired modem).
5. Place a **second ComputerCraft cable network directly against the matching outside machine face** (again, the block directly adjacent to the machine face must be a cable node).
6. Attach a Computer and a wired modem to each side, and enable the modem's peripheral access:
   - For a wall modem with cable, right-click the modem to enable/disable peripheral access.
   - For a full wired modem, right-click once to attach its adjacent local peripherals. Check chat for `peripheral connected` / `disconnected` messages.
7. Place an identifiable peripheral (for example, a chest) on one cable network, next to an access-enabled wall modem, so it becomes a local peripheral of that network.

Important endpoint rules:

- A bare wall `WiredModem` without the cable portion (metadata 0–5) is **not** a wired-network node; use a cable block, a wired modem with cable, or a full wired modem.
- Both cable networks must be loaded when the bridge is created; if a tunnel/cable is removed or unloaded, the bridge detaches and Compact Machines retries at most every 10 ticks (~0.5 s) while both endpoints are missing.

---

## 4. What to verify in game

### 4.1 Remote peripheral discovery

On the computer attached to one network, open the wired modem peripheral and query the remote list.

```lua
local modem = peripheral.find("modem")
if not modem then error("no wired modem attached") end
local names = modem.getNamesRemote()
for _, name in pairs(names) do
    print(name, modem.getTypeRemote(name))
end
```

Expected:

- The chest/inventory on the other side appears as `inventory_<id>` (or whatever type the local peripheral reports).
- `modem.callRemote(name, "size")` returns the remote container size.
- The same check from the opposite side sees the source side's peripherals.
- When the bridge is removed, the remote entry disappears and a `peripheral_detach` event fires (the remote wrapper detaches). Reconnecting the cable/tunnel restores it within about one second.

### 4.2 Modem and `rednet` packet forwarding

Give each computer a distinctive ID (`id` command) and attach a wired modem as usual.

On the sending computer:

```lua
local modem = peripheral.find("modem")
modem.transmit(42, 43, "hello through tunnel")
```

Or with `rednet`:

```lua
rednet.open("<side-of-wired-modem>")
rednet.send(<receiver-computer-id>, "hello through tunnel")
```

On the receiving computer, listen for `modem_message` or `rednet_message`.

Expected:

- Payload, channel, reply channel, and sender identity are preserved.
- `modem_message` arrives with the normal arguments `(side, channel, replyChannel, payload, distance)`.
- Distance accounting: the transmitter's starting node reports `2`; each physical cable hop adds `1`; crossing one tunnel bridge adds `1`. For two directly adjacent full wired modems with one bridge, each remote endpoint sees distance `3`. If the remote path crosses more cable hops, distance increases by one per hop.
- `rednet` works across the tunnel exactly like a single wired network; no extra proxy peripheral is involved.

### 4.3 Parallel bridges and loops

- Place a second tunnel on another face of the same room/machine and connect both room-side endpoints to the same cable network and both overworld endpoints to the same cable network.
- Send one message and confirm it is delivered **once**, not twice.
- If you build a multi-tunnel chain or loop between rooms/machines, confirm it terminates without duplicate messages or a server hang. (Cycle/parallel-edge behavior is also covered by `TileCableBridgeTest`.)

### 4.4 Removal, unload, and reconnect

Run through these and confirm remote listeners stop and then recover:

- Remove the tunnel (sneak-right-click or sneak-left-click barehanded) or break either cable directly adjacent to the tunnel/machine face.
- Break a cable anywhere on either network, splitting the network.
- Unload/reload the room or machine chunk, or save and reload the world.
- Disable the integration in `config/CompactMachines.cfg`:

```cfg
Integration {
    ComputerCraft=true
}
```

Set `ComputerCraft=false`, restart or reload, and confirm no remote peripherals appear; re-enable and confirm they return.

Expected behavior:

- On removal/unload, `peripheral_detach` fires and packets no longer cross.
- After rebuilding the cable/tunnel and both enabled endpoint tiles are loaded, the bridge is re-created on a server tick (within about a second).
- No stale receivers or duplicate deliveries remain after reconnection.
- If ComputerCraft is absent, Compact Machines still boots normally; if an older ComputerCraft build lacks `createWiredNetworkBridge`, the project logs one warning and disables the integration cleanly.

### 4.5 Config and compatibility checks

- Set `Integration.ComputerCraft=false` and confirm the tunnel behaves like it did before this feature (no CC passthrough, no errors).
- Remove the ComputerCraft jar and boot a world; confirm Compact Machines loads and plays normally.
- Check the server/client log for warnings containing `ComputerCraft wired network bridge`; a healthy current build should print none.

---

## 5. Troubleshooting

| Symptom | Check |
|---|---|
| Bridge never appears | Both blocks directly adjacent to the tunnel (inside) and the matching machine face (outside) must be **loaded** ComputerCraft cable nodes, not air, pipes, or a bare wall modem without cable. |
| Remote peripherals still missing | Enable the wall modem's peripheral access (right-click it) so it exposes its adjacent inventory; verify the local peripheral is actually adjacent to the enabled modem. |
| Remote peripheral disappears but packets still work | Give the server one or more ticks after attaching/detaching; peripheral wrappers rebuild from the network map on server ticks. |
| Packets stop after chunk unload | Ensure the machine/room chunk reloads and both endpoint blocks are present; Compact Machines retries every 10 ticks while missing and recreates the bridge after reload. |
| Old CC build logs a bridge warning | The installed ComputerCraft predates `ComputerCraftAPI.createWiredNetworkBridge`; use the ComputerCraft-Legacy build from this branch. |
| `rednet` cannot find peer | Both computers need an open wired modem attached to their cable network; verify `rednet.open` side names match the attached modem side. |
