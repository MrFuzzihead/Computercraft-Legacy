package dan200.computercraft.shared.peripheral.modem;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import dan200.computercraft.api.network.IWiredNetworkBridge;

/**
 * A virtual edge between two loaded server-side wired conduit nodes, whether they are {@link TileCable} blocks or
 * multipart {@code PartCable} nodes.
 *
 * <p>
 * All methods are server-thread only. The bridge is stored on both endpoint nodes only; it is never persisted or
 * registered in a global registry. Callers hold the returned handle and detach it when the virtual link ends.
 * </p>
 */
public final class TileCableBridge implements IWiredNetworkBridge {

    /** Sentinel for an endpoint with no visual arm. */
    public static final int NO_VISIBLE_FACE = -1;

    private final IWiredNode m_a;
    private final IWiredNode m_b;
    private final int m_visibleFaceAtA;
    private final int m_visibleFaceAtB;
    private volatile boolean m_detached;

    private TileCableBridge(IWiredNode a, IWiredNode b, int visibleFaceAtA, int visibleFaceAtB) {
        this.m_a = a;
        this.m_b = b;
        this.m_visibleFaceAtA = visibleFaceAtA;
        this.m_visibleFaceAtB = visibleFaceAtB;
    }

    /**
     * Creates and attaches a bridge, or returns {@code null} if either endpoint is not a loaded server-side conduit
     * node, both arguments refer to the same tile/position, or either endpoint is destroyed or invalid.
     */
    static IWiredNetworkBridge create(TileEntity a, TileEntity b) {
        return create(a, b, NO_VISIBLE_FACE, NO_VISIBLE_FACE);
    }

    /**
     * Creates and attaches a bridge with optional visual arms at each endpoint. A face is a {@code Facing} side
     * (0-5) pointing from the endpoint cable toward the block it should visually connect to, or
     * {@link #NO_VISIBLE_FACE} for no arm. The faces affect rendering, bounds, and cable texture orientation only;
     * they never change network traversal.
     */
    static IWiredNetworkBridge create(TileEntity a, TileEntity b, int visibleFaceAtA, int visibleFaceAtB) {
        if (a == null || b == null || a == b) {
            return null;
        }
        if (!isValidFace(visibleFaceAtA) || !isValidFace(visibleFaceAtB)) {
            return null;
        }

        IWiredNode nodeA = WiredNodes.findBridgeEndpoint(a);
        if (nodeA == null) {
            return null;
        }
        IWiredNode nodeB = WiredNodes.findBridgeEndpoint(b);
        if (nodeB == null) {
            return null;
        }
        if (nodeA == nodeB || isSamePosition(nodeA, nodeB)) {
            return null;
        }

        TileCableBridge bridge = new TileCableBridge(nodeA, nodeB, visibleFaceAtA, visibleFaceAtB);
        nodeA.addBridge(bridge);
        nodeB.addBridge(bridge);
        // Both networks now include the new edge; mark their caches dirty so peripheral maps rebuild.
        WiredNodes.notifyNetworkChanged(nodeA);
        WiredNodes.notifyNetworkChanged(nodeB);
        return bridge;
    }

    public static boolean isValidFace(int face) {
        return face == NO_VISIBLE_FACE || (face >= 0 && face < 6);
    }

    /**
     * Whether this node can be a bridge endpoint: loaded, server-side, not destroyed, valid, and a cable conduit.
     */
    public static boolean isValidEndpoint(IWiredNode node) {
        if (node == null || node.isNodeDestroyed() || !node.isNodeValid() || !node.isConduit()) {
            return false;
        }
        World world = node.getWorld();
        return world != null && !world.isRemote;
    }

    private static boolean isSamePosition(IWiredNode a, IWiredNode b) {
        return a.getWorld() != null && a.getWorld() == b.getWorld()
            && a.getX() == b.getX()
            && a.getY() == b.getY()
            && a.getZ() == b.getZ();
    }

    /**
     * The visual arm face for the given endpoint, or {@link #NO_VISIBLE_FACE} when none is configured or the bridge is
     * detached.
     */
    public int getVisibleFace(IWiredNode node) {
        if (this.m_detached) {
            return NO_VISIBLE_FACE;
        }
        if (node == this.m_a) {
            return this.m_visibleFaceAtA;
        }
        if (node == this.m_b) {
            return this.m_visibleFaceAtB;
        }
        return NO_VISIBLE_FACE;
    }

    /**
     * Recomputes the visible-face bitmask for one endpoint from its attached bridges. Detached and invalid bridges are
     * ignored, so removing one bridge leaves another bridge's arm on the same face intact.
     */
    public static int collectVisibleFaceMask(IWiredNode self, List<TileCableBridge> bridges) {
        if (bridges.isEmpty()) {
            return 0;
        }
        int mask = 0;
        List<TileCableBridge> snapshot = new ArrayList<>(bridges);
        for (TileCableBridge bridge : snapshot) {
            if (!bridge.isValid()) {
                continue;
            }
            int face = bridge.getVisibleFace(self);
            if (face >= 0 && face < 6) {
                mask |= 1 << face;
            }
        }
        return mask;
    }

    /**
     * Returns the endpoint opposite the given node, or {@code null} when the node is not part of this bridge.
     */
    public IWiredNode getOther(IWiredNode node) {
        if (node == this.m_a) {
            return this.m_b;
        }
        if (node == this.m_b) {
            return this.m_a;
        }
        return null;
    }

    @Override
    public boolean isValid() {
        return !this.m_detached && isValidEndpoint(this.m_a) && isValidEndpoint(this.m_b);
    }

    @Override
    public void detach() {
        if (this.m_detached) {
            return;
        }
        this.m_detached = true;

        this.m_a.removeBridge(this);
        this.m_b.removeBridge(this);

        // Notify each side that can still walk its network. The destroyed side is handled by its own lifecycle hook,
        // which notifies its physical neighbours; the surviving side must still drop the remote peripheral map.
        notifyAfterDetach(this.m_a);
        notifyAfterDetach(this.m_b);
    }

    private static void notifyAfterDetach(IWiredNode node) {
        World world = node.getWorld();
        if (!node.isNodeDestroyed() && world != null && !world.isRemote) {
            WiredNodes.notifyNetworkChanged(node);
        }
    }

    /**
     * Adds valid bridge peers of {@code self} to {@code out}, skipping detached, invalid, or client-side endpoints.
     */
    public static void collectBridgeNeighbors(IWiredNode self, List<TileCableBridge> bridges, List<IWiredNode> out) {
        if (bridges.isEmpty()) {
            return;
        }

        List<TileCableBridge> snapshot = new ArrayList<>(bridges);
        for (TileCableBridge bridge : snapshot) {
            if (!bridge.isValid()) {
                continue;
            }
            IWiredNode other = bridge.getOther(self);
            if (other == null || other == self) {
                continue;
            }
            World otherWorld = other.getWorld();
            if (otherWorld == null || otherWorld.isRemote || !other.isNodeValid()) {
                continue;
            }
            out.add(other);
        }
    }

    /**
     * Detaches every bridge in a snapshot of the given list. Safe to call while detach() mutates the list.
     */
    public static void detachAll(List<TileCableBridge> bridges) {
        if (bridges.isEmpty()) {
            return;
        }

        // Copy first: detach() removes from both endpoint lists and may recursively call networkChanged().
        List<TileCableBridge> snapshot = new ArrayList<>(bridges);
        for (TileCableBridge bridge : snapshot) {
            bridge.detach();
        }
    }
}
