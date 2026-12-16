package dan200.computercraft.shared.peripheral.modem;

import java.util.List;
import java.util.Map;

import net.minecraft.world.World;

import dan200.computercraft.api.peripheral.IPeripheral;

/**
 * One participant in the wired network graph.
 *
 * <p>
 * Block cables ({@link TileCable}, including the full wired modem) and future non-block hosts such as ForgeMultipart
 * parts implement this interface. The network is computed on demand by {@link WiredNodes#searchNetwork}; there is no
 * persistent network object. All world access, traversal, and peripheral refresh methods are server-thread only unless
 * explicitly noted. A multipart part may be read by {@link IWiredNodeLookup} on the client, so lookup implementations
 * must only read already-loaded tile/part state and must not mutate the world or force-load chunks.
 * </p>
 */
public interface IWiredNode {

    /**
     * The world this node lives in. May be {@code null} while a tile or part is being constructed or torn down.
     */
    World getWorld();

    int getX();

    int getY();

    int getZ();

    /**
     * Whether this node has been destroyed through its explicit lifecycle hook. Used by bridge detachment and neighbor
     * invalidation. Unlike {@link #isNodeValid()} this does not require the chunk or block to still be loaded.
     */
    boolean isNodeDestroyed();

    /**
     * Whether this node is still loaded and usable for traversal. Implementations must be cheap, must not force-load
     * chunks, and must return {@code false} for destroyed, invalidated, or unloaded nodes.
     */
    boolean isNodeValid();

    /**
     * Whether this node is a cable conduit that external edges may enter and leave. A bare wall modem or a multipart
     * modem part is not a conduit; it joins its co-located cable through {@link #getInternalNeighbors}.
     */
    boolean isConduit();

    /**
     * Whether an external cable edge may leave this node in the given direction (a {@code Facing} side, 0-5, using the
     * same offsets as {@link net.minecraft.util.Facing}). The opposite side of the neighbor must also allow the edge.
     */
    boolean canConnect(int direction);

    /**
     * Adds nodes reachable from this node with zero traversal cost, such as a co-located multipart cable and modem.
     * The traversal visits them at the same distance as this node.
     */
    default void getInternalNeighbors(List<IWiredNode> out) {}

    /**
     * Registers a virtual bridge edge on this endpoint. Implementations that support bridges keep the edge so
     * {@link #getBridgeNeighbors(List)} can expose its peer and so detach/removal can invalidate both sides. Server
     * thread only.
     */
    default void addBridge(TileCableBridge bridge) {}

    /**
     * Removes a previously registered virtual bridge edge. Server thread only.
     */
    default void removeBridge(TileCableBridge bridge) {}

    /**
     * Adds virtual bridge peers that cost one hop, like a normal cable edge. Bridges are server-thread only.
     */
    default void getBridgeNeighbors(List<IWiredNode> out) {}

    /**
     * Marks this node's network caches dirty (peripheral map and local peripheral cache) in response to a topology
     * change. Server-thread only.
     */
    void markNetworkChanged();

    /**
     * Whether this node exposes local peripherals to the network.
     */
    boolean canExposePeripheral();

    /**
     * Re-resolves the peripheral adjacent to this node. Server-thread only; may read the world and allocate an ID.
     */
    void refreshLocalPeripheral();

    /**
     * Adds this node's local peripherals to a network-wide peripheral map. Server-thread only.
     */
    void collectLocalPeripherals(Map<String, IPeripheral> peripherals);

    /**
     * The local peripheral name a modem on the given side must not see as a remote peripheral.
     */
    String getLocalPeripheralNameForSide(int side);

    /**
     * Called after the network peripheral map has been rebuilt, so attached modems can sync their remote wrappers.
     * Server-thread only.
     */
    void onNetworkPeripheralsChanged(Map<String, IPeripheral> peripherals);

    /**
     * The current network-wide peripheral map snapshot. Safe to call from worker threads because implementations return
     * a copy.
     */
    Map<String, IPeripheral> getNetworkPeripherals();

    /**
     * Delivers a packet to this node's receivers at the given network distance.
     */
    void receivePacket(WiredPacket packet, int distanceTravelled);
}
