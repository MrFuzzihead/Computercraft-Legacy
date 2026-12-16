package dan200.computercraft.api.network;

/**
 * A virtual wired-network edge between two loaded ComputerCraft cable nodes.
 *
 * <p>
 * A bridge joins two ordinary wired cable networks as one logical graph without changing either network's physical
 * topology. Packets, reply channels, sender identity, distances, and peripheral discovery all traverse the edge
 * through ComputerCraft's normal wired-network traversal. Multiple bridges between the same networks are
 * deduplicated by the traversal, so parallel edges and cycles cannot duplicate packets or loop.
 * </p>
 *
 * <p>
 * Server-thread only. The bridge is not persisted in world save data; the caller owns the returned handle and must
 * call {@link #detach()} when the link is removed. A bridge also invalidates automatically when either endpoint tile
 * is destroyed, invalidated, or unloaded.
 * </p>
 */
public interface IWiredNetworkBridge {

    /**
     * Returns whether this bridge is still attached and both endpoint tiles remain loaded, valid, server-side
     * ComputerCraft wired-network nodes.
     *
     * @return true while the bridge can still forward traffic
     */
    boolean isValid();

    /**
     * Removes the bridge. Idempotent and safe to call after the bridge has already invalidated.
     *
     * <p>
     * Detaching notifies each still-valid endpoint's network so cached peripheral maps are rebuilt without the remote
     * side.
     * </p>
     */
    void detach();
}
