package dan200.computercraft.shared.peripheral.modem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.IIcon;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.network.IWiredNetworkBridge;
import dan200.computercraft.shared.peripheral.common.BlockCable;

/**
 * Unit tests for {@link TileCableBridge} and the wired-network bridge lifecycle hooks in {@link TileCable}.
 *
 * <p>
 * The world is mocked with a small coordinate map so each bridge endpoint is a real {@link TileCable} whose
 * {@code BlockCable.isCable} check passes. A real {@link BlockCable} is installed into
 * {@code ComputerCraft.Blocks.cable}
 * for the duration of each test and restored afterwards.
 * </p>
 */
class TileCableBridgeTest {

    /** Metadata of a plain cable node (see {@link BlockCable#getPeripheralType(int)}). */
    private static final int CABLE_METADATA = 13;

    private BlockCable originalCable;
    private BlockWiredModemFull originalWiredModemFull;
    private BlockCable cableBlock;

    @BeforeEach
    void installCableBlock() {
        originalCable = ComputerCraft.Blocks.cable;
        originalWiredModemFull = ComputerCraft.Blocks.wiredModemFull;
        cableBlock = new BlockCable();
        ComputerCraft.Blocks.cable = cableBlock;
        // Make sure a stray full modem from another test cannot claim endpoints via isCable.
        ComputerCraft.Blocks.wiredModemFull = null;
    }

    @AfterEach
    void restoreCableBlock() {
        ComputerCraft.Blocks.cable = originalCable;
        ComputerCraft.Blocks.wiredModemFull = originalWiredModemFull;
    }

    // =========================================================================
    // Creation validation
    // =========================================================================

    @Test
    void createRejectsInvalidEndpoints() throws Exception {
        TestWorld worldA = new TestWorld(cableBlock);
        TileCable validA = worldA.addTile(0, 64, 0, CABLE_METADATA);

        TestWorld worldB = new TestWorld(cableBlock);
        TileCable validB = worldB.addTile(0, 64, 0, CABLE_METADATA);

        assertNull(TileCable.createWiredNetworkBridge(null, null));
        assertNull(TileCable.createWiredNetworkBridge(null, validB));
        assertNull(TileCable.createWiredNetworkBridge(validA, null));
        assertNull(TileCable.createWiredNetworkBridge(validA, validA), "same tile must be rejected");
        assertNull(
            TileCable.createWiredNetworkBridge(validA, mock(TileEntity.class)),
            "non-TileCable endpoints must be rejected");

        TestWorld clientWorld = new TestWorld(cableBlock);
        TileCable clientTile = clientWorld.addTile(0, 64, 0, CABLE_METADATA);
        clientWorld.world.isRemote = true;
        assertNull(TileCable.createWiredNetworkBridge(validA, clientTile), "client-side tile must be rejected");

        TestWorld destroyedWorld = new TestWorld(cableBlock);
        TileCable destroyed = destroyedWorld.addTile(0, 64, 0, CABLE_METADATA);
        destroyed.destroy();
        assertNull(TileCable.createWiredNetworkBridge(validA, destroyed), "destroyed tile must be rejected");

        TestWorld invalidWorld = new TestWorld(cableBlock);
        TileCable invalid = invalidWorld.addTile(0, 64, 0, CABLE_METADATA);
        invalid.invalidate();
        assertNull(TileCable.createWiredNetworkBridge(validA, invalid), "invalidated tile must be rejected");

        TestWorld modemOnlyWorld = new TestWorld(cableBlock);
        TileCable wallModem = modemOnlyWorld.addTile(0, 64, 0, 0);
        assertNull(TileCable.createWiredNetworkBridge(validA, wallModem), "non-cable metadata must be rejected");

        TestWorld missingBlockWorld = new TestWorld(cableBlock);
        TileCable missingBlock = missingBlockWorld.addTile(0, 64, 0, CABLE_METADATA);
        missingBlockWorld.hideBlock(0, 64, 0);
        assertNull(
            TileCable.createWiredNetworkBridge(validA, missingBlock),
            "tile whose position is no longer a cable block must be rejected");

        TestWorld unloadedWorld = new TestWorld(cableBlock);
        TileCable unloaded = unloadedWorld.addTile(0, 64, 0, CABLE_METADATA);
        unloadedWorld.markUnloaded(0, 64, 0);
        assertNull(TileCable.createWiredNetworkBridge(validA, unloaded), "unloaded chunk must be rejected");

        assertTrue(bridges(validA).isEmpty(), "rejected creation must not attach anything to the other endpoint");
    }

    @Test
    void createRejectsInvalidVisualFaces() throws Exception {
        TestWorld worldA = new TestWorld(cableBlock);
        TestWorld worldB = new TestWorld(cableBlock);
        TileCable a = worldA.addTile(0, 64, 0, CABLE_METADATA);
        TileCable b = worldB.addTile(100, 64, 0, CABLE_METADATA);

        assertNull(TileCableBridge.create(a, b, 6, -1), "side 6 is not a face");
        assertNull(TileCableBridge.create(a, b, -2, -1), "negative face other than -1 is invalid");
        assertNull(TileCableBridge.create(a, b, 0, 7), "either endpoint face is validated");
        assertTrue(bridges(a).isEmpty());
        assertTrue(bridges(b).isEmpty());
    }

    @Test
    void visualFaceExtendsBoundsOrientationAndClientSyncUntilDetach() throws Exception {
        TestWorld worldA = new TestWorld(cableBlock);
        TestWorld worldB = new TestWorld(cableBlock);
        TileCable a = worldA.addTile(0, 64, 0, CABLE_METADATA);
        TileCable b = worldB.addTile(100, 64, 0, CABLE_METADATA);

        Field iconsField = TileCable.class.getDeclaredField("s_cableIcons");
        iconsField.setAccessible(true);
        IIcon[] icons = (IIcon[]) iconsField.get(null);
        IIcon oldSide = icons[0];
        IIcon oldCore = icons[1];
        icons[0] = mock(IIcon.class, "cableSide");
        icons[1] = mock(IIcon.class, "cableCore");
        try {
            // Before attach: no arm, center bounds, and a side icon rather than an oriented core icon.
            assertFalse(a.isBridgeFaceVisible(5));
            assertFalse(a.isBridgeFaceVisible(4));
            AxisAlignedBB before = a.getCableBounds();
            assertEquals(0.625, before.maxX, 1e-9);
            assertEquals(0.375, before.minX, 1e-9);
            assertSame(icons[0], a.getTexture(5));

            IWiredNetworkBridge bridge = TileCable
                .createWiredNetworkBridge(a, b, ForgeDirection.EAST, ForgeDirection.WEST);
            assertNotNull(bridge);
            assertTrue(a.isBridgeFaceVisible(5), "A's visible arm points east");
            assertTrue(b.isBridgeFaceVisible(4), "B's visible arm points west");
            assertFalse(a.isBridgeFaceVisible(4));
            assertEquals(1.0, a.getCableBounds().maxX, 1e-9, "bounds include the bridged east arm");
            assertEquals(0.375, a.getCableBounds().minX, 1e-9, "the opposite side stays unextended");
            assertSame(icons[1], a.getTexture(5), "texture orientation uses the bridged axis");

            // Description round-trip is how the server sends the visual mask to the client.
            NBTTagCompound tag = new NBTTagCompound();
            a.writeDescription(tag);
            assertEquals(
                1 << 5,
                tag.getInteger("bridgeVisibleFaces"),
                "description packet carries the visible-face mask");
            TileCable clientA = new TileCable();
            clientA.setWorldObj(worldA.world);
            clientA.xCoord = 0;
            clientA.yCoord = 64;
            clientA.zCoord = 0;
            clientA.readDescription(tag);
            assertTrue(clientA.isBridgeFaceVisible(5), "client mask is restored from the packet");
            assertEquals(1.0, clientA.getCableBounds().maxX, 1e-9);
            assertSame(icons[1], clientA.getTexture(5));

            bridge.detach();
            assertFalse(a.isBridgeFaceVisible(5));
            assertFalse(b.isBridgeFaceVisible(4));
            assertEquals(0.625, a.getCableBounds().maxX, 1e-9, "detach restores center bounds");
            assertSame(icons[0], a.getTexture(5), "detach restores the default texture orientation");

            NBTTagCompound cleared = new NBTTagCompound();
            a.writeDescription(cleared);
            assertEquals(0, cleared.getInteger("bridgeVisibleFaces"));
        } finally {
            icons[0] = oldSide;
            icons[1] = oldCore;
        }
    }

    @Test
    void multipleBridgesSharingAFaceKeepTheArmUntilTheLastDetach() {
        TestWorld worldA = new TestWorld(cableBlock);
        TestWorld worldB = new TestWorld(cableBlock);
        TestWorld worldC = new TestWorld(cableBlock);
        TileCable a = worldA.addTile(0, 64, 0, CABLE_METADATA);
        TileCable b = worldB.addTile(100, 64, 0, CABLE_METADATA);
        TileCable c = worldC.addTile(200, 64, 0, CABLE_METADATA);

        IWiredNetworkBridge first = TileCable.createWiredNetworkBridge(a, b, ForgeDirection.UP, null);
        IWiredNetworkBridge second = TileCable.createWiredNetworkBridge(a, c, ForgeDirection.UP, null);
        assertNotNull(first);
        assertNotNull(second);
        assertTrue(a.isBridgeFaceVisible(1));
        assertEquals(1.0, a.getCableBounds().maxY, 1e-9);

        first.detach();
        assertTrue(a.isBridgeFaceVisible(1), "the second bridge still draws the shared face");
        assertEquals(1.0, a.getCableBounds().maxY, 1e-9);

        second.detach();
        assertFalse(a.isBridgeFaceVisible(1));
        assertEquals(0.625, a.getCableBounds().maxY, 1e-9);
    }

    // =========================================================================
    // Validity and detach
    // =========================================================================

    @Test
    void validBridgeBecomesInvalidOnIdempotentDetachAndNotifiesBothNetworks() throws Exception {
        TestWorld worldA = new TestWorld(cableBlock);
        TestWorld worldB = new TestWorld(cableBlock);
        TileCable a = worldA.addTile(0, 64, 0, CABLE_METADATA);
        TileCable b = worldB.addTile(100, 64, 0, CABLE_METADATA);

        IWiredNetworkBridge bridge = TileCable.createWiredNetworkBridge(a, b);
        assertNotNull(bridge);
        assertTrue(bridge.isValid());
        assertEquals(1, bridges(a).size());
        assertEquals(1, bridges(b).size());

        // Reset the dirty/known markers set by create() so detach()'s notifications are observable.
        setBoolean(a, "m_localPeripheralDirty", false);
        setBoolean(b, "m_localPeripheralDirty", false);
        setBoolean(a, "m_peripheralsKnown", true);
        setBoolean(b, "m_peripheralsKnown", true);

        bridge.detach();

        assertFalse(bridge.isValid());
        assertTrue(bridges(a).isEmpty());
        assertTrue(bridges(b).isEmpty());
        assertTrue(getBoolean(a, "m_localPeripheralDirty"), "detach must mark endpoint A's cache dirty");
        assertTrue(getBoolean(b, "m_localPeripheralDirty"), "detach must mark endpoint B's cache dirty");
        assertFalse(getBoolean(a, "m_peripheralsKnown"), "detach must rebuild endpoint A's peripheral map");
        assertFalse(getBoolean(b, "m_peripheralsKnown"), "detach must rebuild endpoint B's peripheral map");

        // A second detach is a no-op and must not notify the networks again.
        setBoolean(a, "m_localPeripheralDirty", false);
        setBoolean(b, "m_localPeripheralDirty", false);
        bridge.detach();
        assertFalse(bridge.isValid());
        assertFalse(getBoolean(a, "m_localPeripheralDirty"));
        assertFalse(getBoolean(b, "m_localPeripheralDirty"));
    }

    // =========================================================================
    // Traversal, distance, and packet semantics
    // =========================================================================

    @Test
    void transmitCrossesBridgeWithExpectedDistances() throws Exception {
        TestWorld worldA = new TestWorld(cableBlock);
        TestWorld worldB = new TestWorld(cableBlock);
        TileCable a = worldA.addTile(0, 64, 0, CABLE_METADATA);
        TileCable neighborA = worldA.addTile(1, 64, 0, CABLE_METADATA);
        TileCable b = worldB.addTile(100, 64, 0, CABLE_METADATA);
        TileCable neighborB = worldB.addTile(101, 64, 0, CABLE_METADATA);

        RecordingReceiver localReceiver = new RecordingReceiver(7);
        RecordingReceiver neighborReceiver = new RecordingReceiver(7);
        RecordingReceiver remoteReceiver = new RecordingReceiver(7);
        RecordingReceiver remoteNeighborReceiver = new RecordingReceiver(7);
        a.addReceiver(localReceiver);
        neighborA.addReceiver(neighborReceiver);
        b.addReceiver(remoteReceiver);
        neighborB.addReceiver(remoteNeighborReceiver);

        IWiredNetworkBridge bridge = TileCable.createWiredNetworkBridge(a, b);
        assertNotNull(bridge);
        assertTrue(bridge.isValid());

        Object sender = new Object();
        Object payload = new Object();
        a.transmit(7, 9, payload, 256.0, 0.5, 64.5, 0.5, sender);
        a.updateEntity();

        // searchNetwork enqueues the start at distance 1, so the start is visited at 2 and every edge adds 1.
        assertSingleMessage(localReceiver, 9, payload, 2.0, sender);
        assertSingleMessage(neighborReceiver, 9, payload, 3.0, sender);
        assertSingleMessage(remoteReceiver, 9, payload, 3.0, sender);
        assertSingleMessage(remoteNeighborReceiver, 9, payload, 4.0, sender);
    }

    @Test
    void parallelBridgesAndCyclesDoNotDuplicateDelivery() throws Exception {
        TestWorld worldA = new TestWorld(cableBlock);
        TestWorld worldB = new TestWorld(cableBlock);
        TestWorld worldC = new TestWorld(cableBlock);
        TileCable a = worldA.addTile(0, 64, 0, CABLE_METADATA);
        TileCable b = worldB.addTile(100, 64, 0, CABLE_METADATA);
        TileCable c = worldC.addTile(200, 64, 0, CABLE_METADATA);

        RecordingReceiver receiverA = new RecordingReceiver(5);
        RecordingReceiver receiverB = new RecordingReceiver(5);
        RecordingReceiver receiverC = new RecordingReceiver(5);
        a.addReceiver(receiverA);
        b.addReceiver(receiverB);
        c.addReceiver(receiverC);

        IWiredNetworkBridge bridgeAB1 = TileCable.createWiredNetworkBridge(a, b);
        IWiredNetworkBridge bridgeAB2 = TileCable.createWiredNetworkBridge(a, b);
        IWiredNetworkBridge bridgeBC = TileCable.createWiredNetworkBridge(b, c);
        IWiredNetworkBridge bridgeCA = TileCable.createWiredNetworkBridge(c, a);
        assertNotNull(bridgeAB1);
        assertNotNull(bridgeAB2);
        assertNotNull(bridgeBC);
        assertNotNull(bridgeCA);

        Object sender = new Object();
        Object payload = new Object();
        a.transmit(5, 6, payload, 256.0, 0.5, 64.5, 0.5, sender);
        a.updateEntity();

        assertSingleMessage(receiverA, 6, payload, 2.0, sender);
        assertSingleMessage(receiverB, 6, payload, 3.0, sender);
        assertSingleMessage(receiverC, 6, payload, 3.0, sender);
    }

    @Test
    void channelBoundariesReceiverIdentityPayloadAndReplyArePreserved() {
        TestWorld worldA = new TestWorld(cableBlock);
        TestWorld worldB = new TestWorld(cableBlock);
        TileCable a = worldA.addTile(0, 64, 0, CABLE_METADATA);
        TileCable b = worldB.addTile(100, 64, 0, CABLE_METADATA);

        RecordingReceiver receiverZero = new RecordingReceiver(0);
        RecordingReceiver receiverMax = new RecordingReceiver(65535);
        a.addReceiver(receiverZero);
        b.addReceiver(receiverMax);

        IWiredNetworkBridge bridge = TileCable.createWiredNetworkBridge(a, b);
        assertNotNull(bridge);
        Object senderZero = new Object();
        Object payloadZero = new Object();
        Object senderMax = new Object();
        Object payloadMax = new Object();

        a.transmit(65535, 0, payloadMax, 256.0, 0.5, 64.5, 0.5, senderMax);
        a.updateEntity();
        assertTrue(receiverZero.messages.isEmpty(), "channel 0 receiver must not see channel 65535");
        assertSingleMessage(receiverMax, 0, payloadMax, 3.0, senderMax);

        a.transmit(0, 65535, payloadZero, 256.0, 0.5, 64.5, 0.5, senderZero);
        a.updateEntity();
        assertSingleMessage(receiverMax, 0, payloadMax, 3.0, senderMax);
        assertSingleMessage(receiverZero, 65535, payloadZero, 2.0, senderZero);
    }

    // =========================================================================
    // networkChanged and peripheral cache invalidation
    // =========================================================================

    @Test
    void networkChangedAcrossBridgeMarksRemoteTileDirty() throws Exception {
        TestWorld worldA = new TestWorld(cableBlock);
        TestWorld worldB = new TestWorld(cableBlock);
        TileCable a = worldA.addTile(0, 64, 0, CABLE_METADATA);
        TileCable b = worldB.addTile(100, 64, 0, CABLE_METADATA);

        IWiredNetworkBridge bridge = TileCable.createWiredNetworkBridge(a, b);
        assertNotNull(bridge);

        setBoolean(a, "m_localPeripheralDirty", false);
        setBoolean(b, "m_localPeripheralDirty", false);
        setBoolean(a, "m_peripheralsKnown", true);
        setBoolean(b, "m_peripheralsKnown", true);

        a.networkChanged();

        assertTrue(getBoolean(a, "m_localPeripheralDirty"));
        assertTrue(getBoolean(b, "m_localPeripheralDirty"), "remote tile must be marked dirty across the bridge");
        assertFalse(getBoolean(a, "m_peripheralsKnown"));
        assertFalse(getBoolean(b, "m_peripheralsKnown"));
    }

    // =========================================================================
    // Lifecycle auto-invalidation
    // =========================================================================

    @Test
    void destroyDetachesBridgeAndStopsDeliveryFromTheSurvivingSide() throws Exception {
        TestWorld worldA = new TestWorld(cableBlock);
        TestWorld worldB = new TestWorld(cableBlock);
        TileCable a = worldA.addTile(0, 64, 0, CABLE_METADATA);
        TileCable b = worldB.addTile(100, 64, 0, CABLE_METADATA);

        IWiredNetworkBridge bridge = TileCable.createWiredNetworkBridge(a, b);
        assertNotNull(bridge);
        assertTrue(bridge.isValid());

        RecordingReceiver receiverOnA = new RecordingReceiver(3);
        a.addReceiver(receiverOnA);

        a.destroy();

        assertFalse(bridge.isValid());
        assertTrue(bridges(a).isEmpty());
        assertTrue(bridges(b).isEmpty());

        Object sender = new Object();
        b.transmit(3, 0, "after destroy", 256.0, 0.5, 64.5, 0.5, sender);
        b.updateEntity();
        assertTrue(receiverOnA.messages.isEmpty(), "the detached destroyed endpoint must not receive");

        RecordingReceiver receiverOnB = new RecordingReceiver(4);
        b.addReceiver(receiverOnB);
        b.transmit(4, 0, "local", 256.0, 0.5, 64.5, 0.5, sender);
        b.updateEntity();
        assertSingleMessage(receiverOnB, 0, "local", 2.0, sender);
    }

    @Test
    void invalidateDetachesBridge() throws Exception {
        TestWorld worldA = new TestWorld(cableBlock);
        TestWorld worldB = new TestWorld(cableBlock);
        TileCable a = worldA.addTile(0, 64, 0, CABLE_METADATA);
        TileCable b = worldB.addTile(100, 64, 0, CABLE_METADATA);

        IWiredNetworkBridge bridge = TileCable.createWiredNetworkBridge(a, b);
        assertNotNull(bridge);
        assertTrue(bridge.isValid());

        a.invalidate();

        assertFalse(bridge.isValid());
        assertTrue(bridges(a).isEmpty());
        assertTrue(bridges(b).isEmpty());
    }

    @Test
    void chunkUnloadDetachesBridge() throws Exception {
        TestWorld worldA = new TestWorld(cableBlock);
        TestWorld worldB = new TestWorld(cableBlock);
        TileCable a = worldA.addTile(0, 64, 0, CABLE_METADATA);
        TileCable b = worldB.addTile(100, 64, 0, CABLE_METADATA);

        IWiredNetworkBridge bridge = TileCable.createWiredNetworkBridge(a, b);
        assertNotNull(bridge);
        assertTrue(bridge.isValid());

        a.onChunkUnload();

        assertFalse(bridge.isValid());
        assertTrue(bridges(a).isEmpty());
        assertTrue(bridges(b).isEmpty());
    }

    @Test
    void createAllowsSameWorldAndDifferentWorldEndpointsButRejectsSamePosition() throws Exception {
        TestWorld world = new TestWorld(cableBlock);
        TileCable a = world.addTile(0, 64, 0, CABLE_METADATA);
        TileCable b = world.addTile(3, 64, 0, CABLE_METADATA);

        IWiredNetworkBridge sameWorld = TileCable.createWiredNetworkBridge(a, b);
        assertNotNull(sameWorld, "two cables in the same world at different positions must bridge");
        assertTrue(sameWorld.isValid());
        sameWorld.detach();

        TestWorld otherWorld = new TestWorld(cableBlock);
        TileCable sameCoordsOtherWorld = otherWorld.addTile(0, 64, 0, CABLE_METADATA);
        IWiredNetworkBridge crossWorld = TileCable.createWiredNetworkBridge(a, sameCoordsOtherWorld);
        assertNotNull(crossWorld, "same coordinates in different worlds must be allowed");
        assertTrue(crossWorld.isValid());
        crossWorld.detach();

        TileCable duplicateAtSamePosition = new TileCable();
        duplicateAtSamePosition.setWorldObj(world.world);
        duplicateAtSamePosition.xCoord = 0;
        duplicateAtSamePosition.yCoord = 64;
        duplicateAtSamePosition.zCoord = 0;
        assertNull(
            TileCable.createWiredNetworkBridge(a, duplicateAtSamePosition),
            "two endpoints at the same world position must be rejected");
        assertTrue(bridges(a).isEmpty());
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static void assertSingleMessage(RecordingReceiver receiver, int expectedReply, Object expectedPayload,
        double expectedDistance, Object expectedSender) {
        assertEquals(1, receiver.messages.size(), "expected exactly one delivery");
        ReceivedMessage message = receiver.messages.get(0);
        assertEquals(expectedReply, message.replyChannel);
        assertSame(expectedPayload, message.payload);
        assertEquals(expectedDistance, message.distance, 0.0);
        assertSame(expectedSender, message.sender);
    }

    private static List<?> bridges(TileCable tile) throws Exception {
        Field field = TileCable.class.getDeclaredField("m_bridges");
        field.setAccessible(true);
        return (List<?>) field.get(tile);
    }

    private static boolean getBoolean(TileCable tile, String name) throws Exception {
        Field field = TileCable.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getBoolean(tile);
    }

    private static void setBoolean(TileCable tile, String name, boolean value) throws Exception {
        Field field = TileCable.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setBoolean(tile, value);
    }

    /**
     * A mocked {@link World} with a coordinate-addressed tile map. Only the methods the wired network traversal and
     * {@link BlockCable#isCable} call are stubbed.
     */
    private static final class TestWorld {

        final World world;
        private final BlockCable cableBlock;
        private final Map<String, TileCable> tiles = new HashMap<>();
        private final Map<String, Integer> metadata = new HashMap<>();
        private final Set<String> hiddenBlocks = new HashSet<>();
        private final Set<String> unloaded = new HashSet<>();

        TestWorld(BlockCable cableBlock) {
            this.cableBlock = cableBlock;
            this.world = mock(World.class);
            this.world.isRemote = false;
            when(world.getHeight()).thenReturn(256);
            when(world.blockExists(anyInt(), anyInt(), anyInt())).thenAnswer(invocation -> {
                String key = key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
                return !unloaded.contains(key);
            });
            when(world.getBlock(anyInt(), anyInt(), anyInt())).thenAnswer(invocation -> {
                String key = key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
                return hiddenBlocks.contains(key) ? null : cableBlock;
            });
            when(world.getBlockMetadata(anyInt(), anyInt(), anyInt())).thenAnswer(
                invocation -> metadata.getOrDefault(
                    key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)),
                    0));
            when(world.getTileEntity(anyInt(), anyInt(), anyInt())).thenAnswer(
                invocation -> tiles
                    .get(key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2))));
        }

        TileCable addTile(int x, int y, int z, int meta) {
            TileCable tile = new TileCable();
            tile.setWorldObj(world);
            tile.xCoord = x;
            tile.yCoord = y;
            tile.zCoord = z;
            String key = key(x, y, z);
            tiles.put(key, tile);
            metadata.put(key, meta);
            return tile;
        }

        void hideBlock(int x, int y, int z) {
            hiddenBlocks.add(key(x, y, z));
        }

        void markUnloaded(int x, int y, int z) {
            unloaded.add(key(x, y, z));
        }

        private static String key(int x, int y, int z) {
            return x + "," + y + "," + z;
        }
    }

    private static final class ReceivedMessage {

        final int replyChannel;
        final Object payload;
        final double distance;
        final Object sender;

        ReceivedMessage(int replyChannel, Object payload, double distance, Object sender) {
            this.replyChannel = replyChannel;
            this.payload = payload;
            this.distance = distance;
            this.sender = sender;
        }
    }

    private static final class RecordingReceiver implements IReceiver {

        private final int channel;
        final List<ReceivedMessage> messages = new ArrayList<>();

        RecordingReceiver(int channel) {
            this.channel = channel;
        }

        @Override
        public int getChannel() {
            return channel;
        }

        @Override
        public Vec3 getWorldPosition() {
            return null;
        }

        @Override
        public double getReceiveRange() {
            return 256.0;
        }

        @Override
        public void receive(int replyChannel, Object payload, double distance, Object sender) {
            messages.add(new ReceivedMessage(replyChannel, payload, distance, sender));
        }
    }
}
