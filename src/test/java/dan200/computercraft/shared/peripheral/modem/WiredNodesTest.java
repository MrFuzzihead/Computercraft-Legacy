package dan200.computercraft.shared.peripheral.modem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dan200.computercraft.api.peripheral.IPeripheral;

/**
 * Unit tests for the shared wired-node layer using fake {@link IWiredNode} and {@link IWiredNodeLookup}
 * implementations. These pin the traversal rules independently of Minecraft tiles: distance arithmetic, cost-0
 * internal edges, directional connection checks, the 256 cap, deduplication, invalid node handling, bridge edges, and
 * the absent-lookup baseline.
 */
class WiredNodesTest {

    private static final int Y = 64;

    @AfterEach
    void clearLookup() {
        WiredNodes.clearLookup();
    }

    // =========================================================================
    // Lookup and multiple nodes per position
    // =========================================================================

    @Test
    void getNodesAtReturnsMultipleNodesAtOnePositionAndSkipsInvalidOnes() {
        World world = newWorld();
        FakeNode cable = new FakeNode(world, 0, Y, 0);
        FakeNode modem = new FakeNode(world, 0, Y, 0);
        modem.conduit = false;
        FakeNode invalid = new FakeNode(world, 0, Y, 0);
        invalid.valid = false;

        FakeLookup lookup = new FakeLookup(cable, modem, invalid);
        WiredNodes.registerLookup(lookup);

        List<IWiredNode> nodes = WiredNodes.getNodesAt(world, 0, Y, 0);
        assertEquals(2, nodes.size(), "both valid nodes at the position must be returned");
        assertTrue(nodes.contains(cable));
        assertTrue(nodes.contains(modem));
        assertFalse(nodes.contains(invalid), "invalid nodes must be filtered out");
        assertTrue(WiredNodes.isCable(world, 0, Y, 0), "the conduit cable makes the position a cable");

        WiredNodes.clearLookup();
        assertTrue(
            WiredNodes.getNodesAt(world, 0, Y, 0)
                .isEmpty(),
            "no lookup means no non-block nodes");
        assertFalse(WiredNodes.isCable(world, 0, Y, 0), "no lookup and no block cable means not a cable");
    }

    @Test
    void aNonConduitModemAloneIsNotACable() {
        World world = newWorld();
        FakeNode modem = new FakeNode(world, 0, Y, 0);
        modem.conduit = false;
        WiredNodes.registerLookup(new FakeLookup(modem));

        assertTrue(
            WiredNodes.getNodesAt(world, 0, Y, 0)
                .contains(modem));
        assertFalse(WiredNodes.isCable(world, 0, Y, 0));
    }

    @Test
    void lookupCanBeClearedConditionallyByInstance() {
        World world = newWorld();
        FakeLookup first = new FakeLookup(new FakeNode(world, 0, Y, 0));
        FakeLookup second = new FakeLookup();

        WiredNodes.registerLookup(first);
        WiredNodes.clearLookup(second);
        assertTrue(WiredNodes.isCable(world, 0, Y, 0), "clearing a different lookup must leave the first one active");

        WiredNodes.clearLookup(first);
        assertFalse(WiredNodes.isCable(world, 0, Y, 0));
    }

    // =========================================================================
    // Distances and edges
    // =========================================================================

    @Test
    void startIsVisitedAtDistanceTwoAndEachExternalHopAddsOne() {
        World world = newWorld();
        FakeNode[] line = line(world, 4);
        WiredNodes.registerLookup(new FakeLookup(line));

        Map<IWiredNode, Integer> distances = visitAll(line[0]);

        assertEquals(2, distances.get(line[0]));
        assertEquals(3, distances.get(line[1]));
        assertEquals(4, distances.get(line[2]));
        assertEquals(5, distances.get(line[3]));
    }

    @Test
    void internalEdgeCostsZeroAndSharesTheNodesDistance() {
        World world = newWorld();
        FakeNode cable = new FakeNode(world, 0, Y, 0);
        FakeNode modem = new FakeNode(world, 0, Y, 0);
        modem.conduit = false;
        FakeNode neighbor = new FakeNode(world, 1, Y, 0);
        cable.internal.add(modem);
        modem.internal.add(cable);
        WiredNodes.registerLookup(new FakeLookup(cable, modem, neighbor));

        Map<IWiredNode, Integer> fromCable = visitAll(cable);
        assertEquals(2, fromCable.get(cable));
        assertEquals(2, fromCable.get(modem), "the co-located modem must be visited at the same distance");
        assertEquals(3, fromCable.get(neighbor), "an external hop from a cost-0 edge still adds one");

        Map<IWiredNode, Integer> fromModem = visitAll(modem);
        assertEquals(2, fromModem.get(modem));
        assertEquals(2, fromModem.get(cable));
        assertEquals(3, fromModem.get(neighbor));
    }

    @Test
    void externalEdgesRequireCanConnectOnBothSides() {
        World world = newWorld();
        FakeNode a = new FakeNode(world, 0, Y, 0);
        FakeNode b = new FakeNode(world, 1, Y, 0);
        WiredNodes.registerLookup(new FakeLookup(a, b));

        // Direction 5 is +X; direction 4 is -X.
        a.canConnect[5] = false;
        Map<IWiredNode, Integer> blockedFromA = visitAll(a);
        assertEquals(1, blockedFromA.size());
        assertFalse(blockedFromA.containsKey(b));

        a.canConnect[5] = true;
        b.canConnect[4] = false;
        Map<IWiredNode, Integer> blockedFromB = visitAll(a);
        assertEquals(1, blockedFromB.size());
        assertFalse(blockedFromB.containsKey(b), "the neighbor's side must also allow the edge");

        b.canConnect[4] = true;
        Map<IWiredNode, Integer> connected = visitAll(a);
        assertEquals(3, connected.get(b));
    }

    @Test
    void unloadedPositionsAreSkippedWithoutReadingTheTileEntity() {
        World world = newWorld();
        FakeNode a = new FakeNode(world, 0, Y, 0);
        FakeNode b = new FakeNode(world, 1, Y, 0);
        when(world.blockExists(anyInt(), anyInt(), anyInt())).thenAnswer(invocation -> {
            int x = invocation.getArgument(0);
            int y = invocation.getArgument(1);
            int z = invocation.getArgument(2);
            return !(x == 1 && y == Y && z == 0);
        });
        WiredNodes.registerLookup(new FakeLookup(a, b));

        Map<IWiredNode, Integer> distances = visitAll(a);
        assertEquals(1, distances.size());
        assertFalse(distances.containsKey(b));
        verify(world, never()).getTileEntity(1, Y, 0);
    }

    @Test
    void outOfHeightNeighborsAreSkipped() {
        World world = mock(World.class);
        when(world.getHeight()).thenReturn(Y + 1);
        when(world.blockExists(anyInt(), anyInt(), anyInt())).thenReturn(true);

        FakeNode a = new FakeNode(world, 0, Y, 0);
        FakeNode above = new FakeNode(world, 0, Y + 1, 0);
        WiredNodes.registerLookup(new FakeLookup(a, above));

        Map<IWiredNode, Integer> distances = visitAll(a);
        assertEquals(1, distances.size());
        assertFalse(distances.containsKey(above));
    }

    @Test
    void cyclesAndParallelEdgesVisitEachNodeOnce() {
        World world = newWorld();
        FakeNode a = new FakeNode(world, 0, Y, 0);
        FakeNode b = new FakeNode(world, 1, Y, 0);
        FakeNode c = new FakeNode(world, 1, Y, 1);
        FakeNode d = new FakeNode(world, 0, Y, 1);
        WiredNodes.registerLookup(new FakeLookup(a, b, c, d));

        Map<IWiredNode, Integer> distances = visitAll(a);
        assertEquals(4, distances.size(), "each node in the square must be visited exactly once");
        assertEquals(2, distances.get(a));
        assertEquals(3, distances.get(b));
        assertEquals(3, distances.get(d));
        assertEquals(4, distances.get(c));
    }

    @Test
    void distanceIsCappedAt256() {
        World world = newWorld();
        FakeNode[] line = line(world, 300);
        WiredNodes.registerLookup(new FakeLookup(line));

        Map<IWiredNode, Integer> distances = visitAll(line[0]);

        assertEquals(255, distances.size(), "nodes 0 through 254 must be visited");
        assertEquals(2, distances.get(line[0]));
        assertEquals(256, distances.get(line[254]));
        assertNull(distances.get(line[255]), "a node reached at arrival distance 256 must not be visited");
        assertNull(distances.get(line[299]));
    }

    @Test
    void invalidNodesSplitTheNetwork() {
        World world = newWorld();
        FakeNode a = new FakeNode(world, 0, Y, 0);
        FakeNode b = new FakeNode(world, 1, Y, 0);
        FakeNode c = new FakeNode(world, 2, Y, 0);
        b.valid = false;
        WiredNodes.registerLookup(new FakeLookup(a, b, c));

        Map<IWiredNode, Integer> split = visitAll(a);
        assertEquals(1, split.size());
        assertFalse(split.containsKey(b));
        assertFalse(split.containsKey(c));

        b.valid = true;
        Map<IWiredNode, Integer> whole = visitAll(a);
        assertEquals(3, whole.size());
        assertEquals(4, whole.get(c));
    }

    // =========================================================================
    // Bridges
    // =========================================================================

    @Test
    void bridgeEdgesAddOneHopAndDeduplicateParallelLinksAndCycles() {
        World worldA = newWorld();
        World worldB = newWorld();
        World worldC = newWorld();
        FakeNode a = new FakeNode(worldA, 0, Y, 0);
        FakeNode b = new FakeNode(worldB, 100, Y, 0);
        FakeNode c = new FakeNode(worldC, 200, Y, 0);

        // A-B has two parallel bridges, plus B-C and a closing C-A cycle.
        a.bridges.add(b);
        a.bridges.add(b);
        b.bridges.add(a);
        b.bridges.add(a);
        b.bridges.add(c);
        c.bridges.add(b);
        c.bridges.add(a);
        a.bridges.add(c);

        WiredNodes.registerLookup(new FakeLookup(a, b, c));

        Map<IWiredNode, Integer> distances = visitAll(a);
        assertEquals(3, distances.size());
        assertEquals(2, distances.get(a));
        assertEquals(3, distances.get(b), "one bridge hop preserves the existing distance");
        assertEquals(3, distances.get(c), "a direct bridge also reaches C at distance 3");
    }

    @Test
    void bridgeChainAddsOneHopPerBridge() {
        World worldA = newWorld();
        World worldB = newWorld();
        World worldC = newWorld();
        FakeNode a = new FakeNode(worldA, 0, Y, 0);
        FakeNode b = new FakeNode(worldB, 100, Y, 0);
        FakeNode c = new FakeNode(worldC, 200, Y, 0);
        a.bridges.add(b);
        b.bridges.add(a);
        b.bridges.add(c);
        c.bridges.add(b);
        WiredNodes.registerLookup(new FakeLookup(a, b, c));

        Map<IWiredNode, Integer> distances = visitAll(a);
        assertEquals(2, distances.get(a));
        assertEquals(3, distances.get(b));
        assertEquals(4, distances.get(c));
    }

    // =========================================================================
    // Network operations
    // =========================================================================

    @Test
    void dispatchPacketDeliversOncePerNodeWithDistances() {
        World world = newWorld();
        FakeNode[] line = line(world, 3);
        WiredNodes.registerLookup(new FakeLookup(line));

        WiredPacket packet = new WiredPacket();
        packet.channel = 7;
        WiredNodes.dispatchPacket(line[0], packet);

        assertEquals(1, line[0].receivedDistances.size());
        assertEquals(1, line[1].receivedDistances.size());
        assertEquals(1, line[2].receivedDistances.size());
        assertEquals(2, line[0].receivedDistances.get(0));
        assertEquals(3, line[1].receivedDistances.get(0));
        assertEquals(4, line[2].receivedDistances.get(0));
        assertTrue(line[0].receivedPackets.get(0) == packet);
        assertTrue(line[2].receivedPackets.get(0) == packet);
    }

    @Test
    void notifyNetworkChangedMarksTheComponentAndDestroyedNodesNotifyNeighbors() {
        World world = newWorld();
        FakeNode a = new FakeNode(world, 0, Y, 0);
        FakeNode b = new FakeNode(world, 1, Y, 0);
        FakeNode c = new FakeNode(world, 2, Y, 0);
        WiredNodes.registerLookup(new FakeLookup(a, b, c));

        WiredNodes.notifyNetworkChanged(a);
        assertTrue(a.marked);
        assertTrue(b.marked);
        assertTrue(c.marked);

        a.marked = false;
        b.marked = false;
        c.marked = false;

        b.valid = false;
        WiredNodes.notifyNetworkChanged(b);
        assertTrue(a.marked, "destroyed nodes notify their physical neighbors");
        assertTrue(c.marked);
        assertFalse(b.marked, "the destroyed node itself is not marked");
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static World newWorld() {
        World world = mock(World.class);
        world.isRemote = false;
        when(world.getHeight()).thenReturn(256);
        when(world.blockExists(anyInt(), anyInt(), anyInt())).thenReturn(true);
        return world;
    }

    private static FakeNode[] line(World world, int length) {
        FakeNode[] nodes = new FakeNode[length];
        for (int i = 0; i < length; i++) {
            nodes[i] = new FakeNode(world, i, Y, 0);
        }
        return nodes;
    }

    private static Map<IWiredNode, Integer> visitAll(IWiredNode start) {
        Map<IWiredNode, Integer> distances = new IdentityHashMap<>();
        WiredNodes.searchNetwork(start, (node, distance) -> {
            Integer previous = distances.put(node, distance);
            assertNull(previous, "node visited more than once");
        });
        return distances;
    }

    private static final class FakeLookup implements IWiredNodeLookup {

        private final List<IWiredNode> nodes;

        FakeLookup(IWiredNode... nodes) {
            this.nodes = new ArrayList<>(Arrays.asList(nodes));
        }

        @Override
        public List<IWiredNode> getNodes(IBlockAccess world, int x, int y, int z) {
            List<IWiredNode> result = new ArrayList<>();
            for (IWiredNode node : this.nodes) {
                if (node.getWorld() == world && node.getX() == x && node.getY() == y && node.getZ() == z) {
                    result.add(node);
                }
            }
            return result;
        }
    }

    private static final class FakeNode implements IWiredNode {

        final World world;
        final int x;
        final int y;
        final int z;
        boolean valid = true;
        boolean destroyed = false;
        boolean conduit = true;
        final boolean[] canConnect = { true, true, true, true, true, true };
        final List<IWiredNode> internal = new ArrayList<>();
        final List<IWiredNode> bridges = new ArrayList<>();
        boolean marked = false;
        final List<WiredPacket> receivedPackets = new ArrayList<>();
        final List<Integer> receivedDistances = new ArrayList<>();

        FakeNode(World world, int x, int y, int z) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public World getWorld() {
            return this.world;
        }

        @Override
        public int getX() {
            return this.x;
        }

        @Override
        public int getY() {
            return this.y;
        }

        @Override
        public int getZ() {
            return this.z;
        }

        @Override
        public boolean isNodeDestroyed() {
            return this.destroyed;
        }

        @Override
        public boolean isNodeValid() {
            return this.valid;
        }

        @Override
        public boolean isConduit() {
            return this.conduit;
        }

        @Override
        public boolean canConnect(int direction) {
            return this.canConnect[direction];
        }

        @Override
        public void getInternalNeighbors(List<IWiredNode> out) {
            out.addAll(this.internal);
        }

        @Override
        public void getBridgeNeighbors(List<IWiredNode> out) {
            out.addAll(this.bridges);
        }

        @Override
        public void markNetworkChanged() {
            this.marked = true;
        }

        @Override
        public boolean canExposePeripheral() {
            return false;
        }

        @Override
        public void refreshLocalPeripheral() {}

        @Override
        public void collectLocalPeripherals(Map<String, IPeripheral> peripherals) {}

        @Override
        public String getLocalPeripheralNameForSide(int side) {
            return null;
        }

        @Override
        public void onNetworkPeripheralsChanged(Map<String, IPeripheral> peripherals) {}

        @Override
        public Map<String, IPeripheral> getNetworkPeripherals() {
            return new HashMap<>();
        }

        @Override
        public void receivePacket(WiredPacket packet, int distanceTravelled) {
            this.receivedPackets.add(packet);
            this.receivedDistances.add(distanceTravelled);
        }
    }
}
