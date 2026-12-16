package dan200.computercraft.shared.peripheral.modem;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.Facing;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.peripheral.IPeripheral;

/**
 * Resolver and traversal helpers for the shared wired network node graph.
 *
 * <p>
 * The traversal reproduces the original {@link TileCable} breadth-first search exactly: the starting node is visited
 * at distance 2, each external cable or bridge edge adds 1, and a node is only expanded while its arrival distance is
 * below {@link #MAX_DISTANCE} (so the largest reported distance is 256). A block cable is one node; future multipart
 * cable/modem parts in one block are separate nodes joined by a cost-0 internal edge and therefore visited at the same
 * distance. Parallel edges and cycles are deduplicated by node identity per search.
 * </p>
 *
 * <p>
 * All traversal and mutation is server-thread only. {@link #isCable} and {@link #getNodesAt} are safe from the client
 * when the registered lookup is client-safe: block reads and lookups only inspect loaded state and never force-load
 * chunks.
 * </p>
 */
public final class WiredNodes {

    /** The maximum distance reported by a traversal, matching the historical wired network cap. */
    public static final int MAX_DISTANCE = 256;

    private static volatile IWiredNodeLookup s_lookup;

    private WiredNodes() {}

    /**
     * Registers the optional non-block node lookup. Passing {@code null} clears it.
     *
     * <p>
     * This is intended for the ForgeMultipart compatibility module. With no lookup registered, block behavior is
     * identical to the pre-node-layer implementation.
     * </p>
     */
    public static void registerLookup(IWiredNodeLookup lookup) {
        s_lookup = lookup;
    }

    /**
     * Clears the registered lookup, restoring block-only behavior.
     */
    public static void clearLookup() {
        s_lookup = null;
    }

    /**
     * Clears the registered lookup only when it is the given instance.
     */
    public static void clearLookup(IWiredNodeLookup lookup) {
        if (s_lookup == lookup) {
            s_lookup = null;
        }
    }

    static boolean isPositionLoaded(IBlockAccess world, int x, int y, int z) {
        return !(world instanceof World) || ((World) world).blockExists(x, y, z);
    }

    /**
     * The block-level cable rule, without consulting the non-block lookup. This is the old
     * {@code BlockCable.isCable} body and must not recurse back through it.
     */
    static boolean isBlockConduit(IBlockAccess world, int x, int y, int z) {
        if (world == null) {
            return false;
        }

        Block block = world.getBlock(x, y, z);
        if (block != null && ComputerCraft.Blocks.cable != null && block == ComputerCraft.Blocks.cable) {
            switch (ComputerCraft.Blocks.cable.getPeripheralType(world, x, y, z)) {
                case Cable:
                case WiredModemWithCable:
                    return true;
            }
        }

        return ComputerCraft.Blocks.wiredModemFull != null && block == ComputerCraft.Blocks.wiredModemFull;
    }

    /**
     * Whether any conduit node exists at a position, including non-block nodes from the registered lookup.
     */
    public static boolean isCable(IBlockAccess world, int x, int y, int z) {
        if (world == null || !isPositionLoaded(world, x, y, z)) {
            return false;
        }

        if (isBlockConduit(world, x, y, z)) {
            return true;
        }

        IWiredNodeLookup lookup = s_lookup;
        if (lookup != null) {
            List<IWiredNode> nodes = lookup.getNodes(world, x, y, z);
            if (nodes != null) {
                for (IWiredNode node : nodes) {
                    if (node != null && node.isNodeValid() && node.isConduit()) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    /**
     * Finds the bridge endpoint at a tile position: either the tile's own {@link TileCable} conduit node or a valid
     * non-block conduit node (such as a ForgeMultipart cable part) returned by the registered lookup at the same
     * position.
     *
     * <p>
     * Server-thread only. Rejects null/destroyed/invalidated/unloaded tiles, client-side worlds, non-conduit nodes,
     * and non-cable tiles that do not resolve to a conduit. For a non-block tile the argument must be the tile entity
     * actually present at its coordinates.
     * </p>
     */
    public static IWiredNode findBridgeEndpoint(TileEntity tile) {
        if (tile == null || tile.isInvalid()) {
            return null;
        }
        World world = tile.getWorldObj();
        if (world == null || world.isRemote) {
            return null;
        }
        int x = tile.xCoord;
        int y = tile.yCoord;
        int z = tile.zCoord;
        if (y < 0 || y >= world.getHeight() || !isPositionLoaded(world, x, y, z)) {
            return null;
        }

        if (tile instanceof TileCable) {
            TileCable cable = (TileCable) tile;
            return TileCableBridge.isValidEndpoint(cable) ? cable : null;
        }

        // Non-block endpoints must be backed by the actual tile entity at this position. This rejects arbitrary
        // non-cable tiles, and lets the registered lookup resolve multipart parts. Requiring the tile entity means a
        // mocked or detached tile cannot accidentally resolve a different world tile's endpoint.
        if (world.getTileEntity(x, y, z) != tile) {
            return null;
        }

        List<IWiredNode> nodes = getNodesAt(world, x, y, z);
        for (IWiredNode node : nodes) {
            if (TileCableBridge.isValidEndpoint(node)) {
                return node;
            }
        }
        return null;
    }

    /**
     * Lists valid nodes at a position: the block {@link TileCable} node (if any) followed by nodes from the registered
     * lookup. Destroyed, invalidated, unloaded, and duplicate node instances are filtered out.
     */
    public static List<IWiredNode> getNodesAt(IBlockAccess world, int x, int y, int z) {
        List<IWiredNode> nodes = new ArrayList<>();
        if (world == null || !isPositionLoaded(world, x, y, z)) {
            return nodes;
        }

        TileEntity tile = world.getTileEntity(x, y, z);
        if (tile instanceof TileCable) {
            TileCable cable = (TileCable) tile;
            if (cable.isNodeValid()) {
                nodes.add(cable);
            }
        }

        IWiredNodeLookup lookup = s_lookup;
        if (lookup != null) {
            List<IWiredNode> extra = lookup.getNodes(world, x, y, z);
            if (extra != null) {
                for (IWiredNode node : extra) {
                    if (node == null || !node.isNodeValid()) {
                        continue;
                    }
                    if (!containsIdentity(nodes, node)) {
                        nodes.add(node);
                    }
                }
            }
        }

        return nodes;
    }

    private static boolean containsIdentity(List<IWiredNode> nodes, IWiredNode candidate) {
        for (IWiredNode node : nodes) {
            if (node == candidate) {
                return true;
            }
        }
        return false;
    }

    /**
     * Visits every node reachable from the start node. The start is visited at distance 2; external cable and bridge
     * edges add 1; internal same-position edges add 0.
     */
    public static void searchNetwork(IWiredNode start, NodeVisitor visitor) {
        if (start == null || visitor == null || !start.isNodeValid()) {
            return;
        }

        // Preserve the old behavior where a bare wall modem without cable has no network to search: a non-conduit
        // start is only useful when it has a co-located conduit (or other valid internal neighbor) to join.
        if (!start.isConduit()) {
            List<IWiredNode> internal = new ArrayList<>(2);
            start.getInternalNeighbors(internal);
            boolean hasNeighbor = false;
            for (IWiredNode node : internal) {
                if (node != null && node.isNodeValid()) {
                    hasNeighbor = true;
                    break;
                }
            }
            if (!hasNeighbor) {
                return;
            }
        }

        Set<IWiredNode> visited = Collections.newSetFromMap(new IdentityHashMap<IWiredNode, Boolean>());
        ArrayDeque<SearchLoc> queue = new ArrayDeque<>();
        queue.addLast(new SearchLoc(start, 1));

        while (!queue.isEmpty()) {
            SearchLoc location = queue.removeFirst();
            IWiredNode node = location.node;

            // Old visitBlock required location.distanceTravelled < 256, then reported distanceTravelled + 1.
            if (location.distance >= MAX_DISTANCE) {
                continue;
            }
            if (visited.contains(node) || !node.isNodeValid()) {
                continue;
            }

            visited.add(node);
            visitor.visit(node, location.distance + 1);

            if (node.isConduit()) {
                World world = node.getWorld();
                if (world != null) {
                    for (int direction = 0; direction < 6; direction++) {
                        if (!node.canConnect(direction)) {
                            continue;
                        }

                        int nx = node.getX() + Facing.offsetsXForSide[direction];
                        int ny = node.getY() + Facing.offsetsYForSide[direction];
                        int nz = node.getZ() + Facing.offsetsZForSide[direction];
                        if (ny < 0 || ny >= world.getHeight() || !isPositionLoaded(world, nx, ny, nz)) {
                            continue;
                        }

                        List<IWiredNode> neighbors = getNodesAt(world, nx, ny, nz);
                        for (IWiredNode neighbor : neighbors) {
                            if (neighbor == node || !neighbor.isNodeValid() || !neighbor.isConduit()) {
                                continue;
                            }
                            if (!neighbor.canConnect(Facing.oppositeSide[direction])) {
                                continue;
                            }
                            enqueue(queue, neighbor, location.distance + 1, visited);
                        }
                    }
                }
            }

            List<IWiredNode> internal = new ArrayList<>(4);
            node.getInternalNeighbors(internal);
            for (IWiredNode neighbor : internal) {
                if (neighbor != null) {
                    enqueue(queue, neighbor, location.distance, visited);
                }
            }

            List<IWiredNode> bridges = new ArrayList<>(2);
            node.getBridgeNeighbors(bridges);
            for (IWiredNode neighbor : bridges) {
                if (neighbor == null) {
                    continue;
                }
                World otherWorld = neighbor.getWorld();
                if (otherWorld == null || otherWorld.isRemote || !neighbor.isConduit()) {
                    continue;
                }
                enqueue(queue, neighbor, location.distance + 1, visited);
            }
        }
    }

    private static void enqueue(ArrayDeque<SearchLoc> queue, IWiredNode node, int distance, Set<IWiredNode> visited) {
        if (node == null || visited.contains(node) || !node.isNodeValid()) {
            return;
        }
        queue.addLast(new SearchLoc(node, distance));
    }

    private static final NodeVisitor MARK_DIRTY = new NodeVisitor() {

        @Override
        public void visit(IWiredNode node, int distance) {
            node.markNetworkChanged();
        }
    };

    /**
     * Marks every node in the node's connected component dirty. If the node is no longer valid (for example it was
     * destroyed), physical neighbor positions are notified instead, matching the old destruction fallback.
     */
    public static void notifyNetworkChanged(IWiredNode start) {
        if (start == null) {
            return;
        }

        World world = start.getWorld();
        if (world == null || world.isRemote) {
            return;
        }

        if (start.isNodeValid()) {
            searchNetwork(start, MARK_DIRTY);
            return;
        }

        int height = world.getHeight();
        for (int direction = 0; direction < 6; direction++) {
            int nx = start.getX() + Facing.offsetsXForSide[direction];
            int ny = start.getY() + Facing.offsetsYForSide[direction];
            int nz = start.getZ() + Facing.offsetsZForSide[direction];
            if (ny < 0 || ny >= height || !isPositionLoaded(world, nx, ny, nz)) {
                continue;
            }

            List<IWiredNode> neighbors = getNodesAt(world, nx, ny, nz);
            for (IWiredNode neighbor : neighbors) {
                if (neighbor != null && neighbor != start && neighbor.isNodeValid()) {
                    searchNetwork(neighbor, MARK_DIRTY);
                }
            }
        }
    }

    /**
     * Dispatches a packet across the start node's component. Each node receives the packet exactly once with its
     * traversal distance.
     */
    public static void dispatchPacket(IWiredNode start, WiredPacket packet) {
        searchNetwork(start, new NodeVisitor() {

            @Override
            public void visit(IWiredNode node, int distance) {
                node.receivePacket(packet, distance);
            }
        });
    }

    /**
     * Rebuilds the network-wide peripheral map rooted at the given node.
     *
     * <p>
     * This preserves the old {@code TileCable.findPeripherals} behavior: a node only exposes peripherals when
     * {@link IWiredNode#canExposePeripheral()} is true, the root is refreshed before the traversal, and every visited
     * node refreshes and collects its local peripheral.
     * </p>
     */
    public static Map<String, IPeripheral> collectNetworkPeripherals(IWiredNode root) {
        final Map<String, IPeripheral> peripherals = new HashMap<>();
        if (root != null && root.isNodeValid() && root.canExposePeripheral()) {
            root.refreshLocalPeripheral();
            searchNetwork(root, new NodeVisitor() {

                @Override
                public void visit(IWiredNode node, int distance) {
                    node.refreshLocalPeripheral();
                    node.collectLocalPeripherals(peripherals);
                }
            });
        }
        return peripherals;
    }

    public interface NodeVisitor {

        void visit(IWiredNode node, int distance);
    }

    private static final class SearchLoc {

        final IWiredNode node;
        final int distance;

        SearchLoc(IWiredNode node, int distance) {
            this.node = node;
            this.distance = distance;
        }
    }
}
