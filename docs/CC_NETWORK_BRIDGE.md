# Wired Network Passthrough Requirements

Status: proposal for ComputerCraft-Legacy (CC-Legacy)  
Consumer: Compact Machines universal tunnels  
Date: 2026-12-07

## Problem

Compact Machines can place a wall tunnel in a compact room and link it to the matching face of the compact machine in the overworld. The tunnel already passes items, fluids, RF, EU, redstone, and AE2 grid connections.

ComputerCraft currently has no public way to make two wired cable networks behave as one network across a dimension boundary. The existing `IPeripheralProvider` route can only expose the peripheral adjacent to one endpoint; it cannot merge the two cable graphs, forward modem packets, or make all devices on both sides discoverable as one network.

The current Compact Machines integration is a peripheral proxy only. It is intentionally being removed until CC-Legacy exposes a network-level bridge.

## What “passthrough” must mean

A successful bridge must make these cases work:

1. A computer on cable network A can send `rednet.send`, `modem.transmit`, and ordinary modem messages to a computer on cable network B.
2. A computer on either network can `peripheral.getNamesRemote()` / `getMethodsRemote()` / `callRemote()` against devices on the other network.
3. Reply channels, sender identity, packet payloads, packet distance/range behavior, and channel numbers are preserved.
4. Network A and network B keep their own cable topology; the bridge is an explicit virtual edge, not a replacement for either network.
5. Removing the bridge, unloading a chunk, breaking a cable, or splitting a network must not leave stale receivers, duplicate packets, or infinite forwarding loops.
6. Multiple bridges must not create packet loops when two networks are connected more than once.

## Current CC-Legacy internals that matter

The relevant wired network code is in:

- `dan200.computercraft.shared.peripheral.modem.TileCable`
- `dan200.computercraft.shared.peripheral.modem.INetwork`
- `dan200.computercraft.shared.peripheral.modem.IReceiver`
- `dan200.computercraft.shared.peripheral.modem.ModemPeripheral`
- `dan200.computercraft.shared.peripheral.modem.WiredModemLocalPeripheral`
- `dan200.computercraft.api.peripheral.IPeripheralProvider`

Current constraints:

- `TileCable` implements `INetwork`, but `INetwork` is an internal/shared implementation type, not a stable add-on API.
- `IReceiver` is registered for exactly one channel. A transparent bridge would need to observe every channel; creating 65,536 receivers per endpoint is not acceptable.
- `TileCable.transmit` enqueues packets and `dispatchPacket`/`receivePacket` are private.
- `TileCable` maintains the network peripheral map from the cable graph. Exposing one adjacent peripheral is not the same as exposing that map.
- Wired modem peripheral identity/name allocation is handled by `WiredModemLocalPeripheral`; a bridge must fit into that lifecycle rather than creating duplicate names.
- Cable network changes are signalled through `TileCable.networkChanged()` and per-tile peripheral caches.

## Options

### Option A — First-class wired network bridge API (recommended)

Add an API that lets an add-on connect two wired networks as one logical network.

Suggested shape:

```java
package dan200.computercraft.api.network;

public interface IWiredNetworkEndpoint {
    boolean isValid();
    void invalidate();

    // Attach/detach is handled by the bridge implementation.
    void transmit(WiredPacket packet);
    void setReceiver(WiredPacketReceiver receiver);
}

public interface IWiredNetworkBridge {
    void attach(IWiredNetworkEndpoint a, IWiredNetworkEndpoint b);
    void detach();
    boolean isValid();
}
```

Or have the API expose a single connector:

```java
ComputerCraftAPI.registerWiredNetworkBridgeFactory((world, x, y, z, side) -> {
    // return a connector when the block is a cable/modem endpoint
});
```

The bridge should be wired into `TileCable` at the packet-dispatch boundary:

- Local `transmit` calls are offered to the bridge.
- Packets received from the remote side enter the local dispatch path exactly once.
- Packets carry channel, reply channel, payload, sender object, and distance/range metadata.
- A bridge identity/visited set prevents A → bridge → B → bridge → A loops.

This is the cleanest option because CC controls packet ordering and network lifecycle, and add-ons do not need reflection or per-channel receiver hacks.

### Option B — Wildcard packet bridge / packet observer API

Instead of exposing full `INetwork`, add a bridge object that receives every packet on a cable network:

```java
public interface IWiredPacketBridge {
    void receive(WiredPacket packet);
    boolean isWireless();
}

public interface IWiredPacketNetwork {
    void addBridge(IWiredPacketBridge bridge);
    void removeBridge(IWiredPacketBridge bridge);
    void transmit(WiredPacket packet);
}
```

`TileCable` would call the bridge from its normal dispatch path before/alongside `IReceiver` dispatch. The add-on forwards packets both ways. This avoids creating one receiver per channel and avoids exposing the whole receiver map.

It still needs an explicit bridge lifecycle and loop prevention, but is a smaller API than Option A.

### Option C — Virtual modem/network node API

Expose a supported way to create a modem-like node that joins a wired network:

```java
public interface IWiredNetworkNode {
    void attachToNetwork(World world, int x, int y, int z, ForgeDirection side);
    void detachFromNetwork();
    void sendPacket(...);
    void receivePacket(...);
}
```

A Compact Machines tunnel would create one node on the room side and one on the machine side and link them. This can support `rednet`/modem traffic and peripheral discovery if the node participates in the network map.

This is more work than A/B because CC must define naming, channel, and peripheral-map semantics for a non-cable node.

### Option D — Peripheral hub proxy only (current behavior)

Expose the adjacent remote peripheral through `IPeripheral`/`IPeripheralProvider`.

Pros:

- Small, isolated, no CC internals.
- Useful for one inventory/machine at a time.

Cons:

- Does not merge cable networks.
- Does not route `rednet`/modem packets.
- Does not expose all peripherals on the remote network.
- Not sufficient for the Compact Machines use case.

Keep this only as a fallback if a full bridge is not possible.

### Option E — Mixin/reflection into `TileCable` (not recommended)

An add-on could hook `TileCable.transmit`, `dispatchPacket`, `receivePacket`, or the receiver map directly.

Pros:

- Possible without a CC API change.

Cons:

- Version-sensitive and fragile.
- Risk of duplicate packets, lost network changes, and thread-safety bugs.
- Does not give a supported contract for other add-ons.
- Should be a temporary compatibility shim only, not the target design.

## Recommended design

Prefer **Option A**, with **Option B** as a smaller fallback if exposing full network endpoints is too invasive.

The minimum useful API is:

1. A bridge can be attached to two cable network endpoints.
2. Every packet on one side is forwarded to the other exactly once.
3. Channel, reply channel, payload, sender, and distance/range metadata survive.
4. Bridge attach/detach follows network and chunk lifecycle.
5. The bridge is visible to both networks’ peripheral maps, or the API explicitly documents that only packet forwarding is guaranteed.
6. Loop prevention is built into the bridge contract.

## Suggested implementation points in CC-Legacy

If implementing Option A/B:

- Add the new API under `dan200.computercraft.api.network` (or an equally stable package), not under `shared`.
- Add a bridge hook field/list to `TileCable`:
  - before local packet dispatch, offer the packet to attached bridges;
  - forward remote packets through the same dispatch path;
  - skip the bridge that supplied a forwarded packet.
- Reuse `TileCable.networkChanged()` to revalidate endpoints after cable/network changes.
- Destroy bridges from `onChunkUnload`, `invalidate`, and cable removal paths.
- Keep bridge operations on the server thread or document thread-safety.
- Do not allocate receivers for all 65,536 channels.
- Preserve `WiredModemLocalPeripheral` IDs/names; do not create duplicate modem names for the two sides.
- Add a way for an add-on to discover the cable endpoint next to a block:
  - `ComputerCraftAPI.getWiredNetworkAt(world, x, y, z)` returning an attachable endpoint, or
  - a bridge factory callback invoked for a block face.

## Test plan for CC-Legacy

- Two cable networks, each with a computer and modem; send on channel 0 and channel 65535.
- Preserve `replyChannel`, sender identity, payload equality, and distance.
- `rednet.send`/`rednet.receive` across the bridge.
- `peripheral.getNamesRemote` and `callRemote` across the bridge.
- Bridge loop test: two bridges between the same networks must not duplicate packets.
- Remove one cable/bridge and verify no stale receivers or forwarding.
- Split and re-merge each network.
- Chunk unload/reload on both sides.
- Multiple adjacent cable endpoints and multiple tunnels.
- Server thread safety and no packet loss under repeated sends.
- Compare behavior with a single unbridged cable network.

## Compact Machines integration contract

Once CC-Legacy exposes Option A/B, Compact Machines can:

1. Resolve the cable/modem endpoint adjacent to the tunnel inside the room.
2. Resolve the matching endpoint adjacent to the compact machine face in the overworld.
3. Attach one bridge between those two endpoints.
4. Destroy the bridge on tunnel removal, machine removal, chunk unload, or endpoint invalidation.
5. Use one bridge per tunnel face; do not merge unrelated faces.

With that contract, the current peripheral proxy can be deleted; a single tunnel will provide true network passthrough rather than a one-peripheral bridge.

## Decision for Compact Machines

The current CC peripheral-proxy integration is being removed for now. It is useful as an independent fallback, but it does not satisfy the network-passthrough goal and would create a misleading partial feature. Re-add the integration when CC-Legacy provides one of the bridge APIs above.
