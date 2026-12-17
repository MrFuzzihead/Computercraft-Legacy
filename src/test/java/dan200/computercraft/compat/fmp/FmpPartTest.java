package dan200.computercraft.compat.fmp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import codechicken.lib.vec.BlockCoord;
import codechicken.lib.vec.Cuboid6;
import codechicken.lib.vec.Vector3;
import codechicken.multipart.JCuboidPart;
import codechicken.multipart.JNormalOcclusion;
import codechicken.multipart.NormalOcclusionTest;
import codechicken.multipart.PartMap;
import codechicken.multipart.TMultiPart;
import codechicken.multipart.TSlottedPart;
import codechicken.multipart.TileMultipart;
import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.network.IWiredNetworkBridge;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.shared.peripheral.PeripheralType;
import dan200.computercraft.shared.peripheral.common.BlockCable;
import dan200.computercraft.shared.peripheral.modem.IReceiver;
import dan200.computercraft.shared.peripheral.modem.IWiredNode;
import dan200.computercraft.shared.peripheral.modem.TileCable;
import dan200.computercraft.shared.peripheral.modem.WiredNodes;

/**
 * Headless tests for the FMP part state machines, geometry, converter mapping, and node lookup. Skipped when the FMP
 * runtime is omitted with {@code -PwithoutForgeMultipart}.
 */
class FmpPartTest {

    @BeforeEach
    void requireFmpRuntime() {
        assumeTrue(FmpTestSupport.runtimePresent(), "ForgeMultipart runtime is not on the test classpath");
    }

    // =========================================================================
    // PartCable
    // =========================================================================

    @Test
    void cableSlotMaskIsCenterAndGeometryMatchesBlockCable() {
        PartCable cable = new PartCable();
        assertEquals(1 << PartMap.CENTER.i, cable.getSlotMask());

        Cuboid6 center = cable.getBounds();
        assertEquals(0.375, center.min.x, 1e-9);
        assertEquals(0.375, center.min.y, 1e-9);
        assertEquals(0.375, center.min.z, 1e-9);
        assertEquals(0.625, center.max.x, 1e-9);
        assertEquals(0.625, center.max.y, 1e-9);
        assertEquals(0.625, center.max.z, 1e-9);

        assertEquals(0.0, PartCable.armBox(4).min.x, 1e-9);
        assertEquals(1.0, PartCable.armBox(5).max.x, 1e-9);
    }

    @Test
    void cableLabelSurvivesNbtRoundTrip() {
        PartCable cable = new PartCable();
        cable.setLabel("bus");
        NBTTagCompound tag = new NBTTagCompound();
        cable.save(tag);
        assertTrue(tag.hasKey("label"));

        PartCable loaded = new PartCable();
        loaded.load(tag);
        assertEquals("bus", loaded.getLabel());
    }

    @Test
    void cableIsNotAConduitUntilBoundToAValidTile() {
        PartCable cable = new PartCable();
        assertEquals(PartCable.TYPE, cable.getType());
        assertFalse(cable.isConduit());
        assertFalse(cable.canConnect(2));
        assertFalse(cable.canExposePeripheral());
        assertNull(cable.getLocalPeripheralNameForSide(2));
    }

    // =========================================================================
    // PartModem
    // =========================================================================

    @Test
    void modemSlotAndGeometryFollowDirection() {
        PartModem modem = new PartModem(2);
        assertEquals(1 << 2, modem.getSlotMask());
        Cuboid6 bounds = modem.getBounds();
        assertEquals(0.125, bounds.min.x, 1e-9);
        assertEquals(0.0, bounds.min.z, 1e-9);
        assertEquals(0.875, bounds.max.x, 1e-9);
        assertEquals(0.1875, bounds.max.z, 1e-9);

        PartModem invalid = new PartModem(99);
        assertEquals(2, invalid.getDirection(), "invalid directions clamp to the default north face");
    }

    @Test
    void modemExposesPeripheralOnlyOnFacingSide() {
        PartModem modem = new PartModem(4);
        IPeripheral modemPeripheral = modem.getPeripheral(4);
        assertNotNull(modemPeripheral);
        assertEquals("modem", modemPeripheral.getType());
        assertSame(modem, ((dan200.computercraft.api.peripheral.IPeripheralTargeted) modemPeripheral).getTarget());
        assertNull(modem.getPeripheral(5));
        assertSame(modem, modem.getPeripheralTarget());
        assertSame(modem.getModemState(), modem.getModemState());
        assertFalse(modem.canExposePeripheral());
    }

    @Test
    void modemPersistsSameNbtKeysAsWallModemBlock() {
        PartModem modem = new PartModem(3);
        modem.setLabel("serial");
        modem.restoreState(true, 4321);
        NBTTagCompound tag = new NBTTagCompound();
        modem.save(tag);

        assertEquals(3, tag.getInteger("dir"));
        assertTrue(tag.getBoolean("peripheralAccess"));
        assertEquals(4321, tag.getInteger("peripheralID"));
        assertEquals("serial", tag.getString("label"));

        PartModem loaded = new PartModem();
        loaded.load(tag);
        assertEquals(3, loaded.getDirection());
        assertTrue(loaded.isPeripheralAccessAllowed());
        assertEquals(4321, loaded.getAttachedPeripheralID());
        assertEquals("serial", loaded.getLabel());
    }

    @Test
    void modemDescriptionCarriesDirectionAccessAndAnimation() {
        PartModem modem = new PartModem(5);
        modem.restoreState(true, 12);
        NBTTagCompound ignored = new NBTTagCompound();
        modem.save(ignored);

        // Use a tiny in-memory implementation for the description round trip.
        final int[] bytes = new int[3];
        codechicken.lib.data.MCDataOutput out = new codechicken.lib.data.MCDataOutput() {

            private int index;

            private void put(int v) {
                bytes[this.index++] = v;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeLong(long l) {
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeInt(int i) {
                put(i);
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeShort(int s) {
                put(s);
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeByte(int b) {
                put(b);
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeDouble(double d) {
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeFloat(float f) {
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeBoolean(boolean b) {
                put(b ? 1 : 0);
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeChar(char c) {
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeVarInt(int i) {
                return writeInt(i);
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeVarShort(int s) {
                return writeShort(s);
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeByteArray(byte[] array) {
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeString(String s) {
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeCoord(int x, int y, int z) {
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeCoord(BlockCoord coord) {
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeNBTTagCompound(NBTTagCompound tag) {
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeItemStack(ItemStack stack) {
                return this;
            }

            @Override
            public codechicken.lib.data.MCDataOutput writeFluidStack(net.minecraftforge.fluids.FluidStack liquid) {
                return this;
            }
        };
        modem.writeDesc(out);
        assertEquals(5, bytes[0]);
        assertEquals(2, bytes[1], "stored access alone is animation state 2 (peripheral, radio off)");
        assertEquals(1, bytes[2]);

        final int[] cursor = { 0 };
        codechicken.lib.data.MCDataInput in = new codechicken.lib.data.MCDataInput() {

            @Override
            public long readLong() {
                return 0;
            }

            @Override
            public int readInt() {
                return 0;
            }

            @Override
            public short readShort() {
                return 0;
            }

            @Override
            public int readUShort() {
                return 0;
            }

            @Override
            public byte readByte() {
                return (byte) bytes[cursor[0]++];
            }

            @Override
            public short readUByte() {
                return (short) (readByte() & 0xFF);
            }

            @Override
            public double readDouble() {
                return 0;
            }

            @Override
            public float readFloat() {
                return 0;
            }

            @Override
            public boolean readBoolean() {
                return readByte() != 0;
            }

            @Override
            public char readChar() {
                return 0;
            }

            @Override
            public int readVarShort() {
                return 0;
            }

            @Override
            public int readVarInt() {
                return 0;
            }

            @Override
            public byte[] readByteArray(int length) {
                return new byte[0];
            }

            @Override
            public String readString() {
                return "";
            }

            @Override
            public BlockCoord readCoord() {
                return null;
            }

            @Override
            public NBTTagCompound readNBTTagCompound() {
                return null;
            }

            @Override
            public ItemStack readItemStack() {
                return null;
            }

            @Override
            public net.minecraftforge.fluids.FluidStack readFluidStack() {
                return null;
            }
        };

        PartModem loaded = new PartModem();
        loaded.readDesc(in);
        assertEquals(5, loaded.getDirection());
        assertEquals(2, loaded.getAnim());
        assertTrue(loaded.isPeripheralAccessAllowed());
    }

    // =========================================================================
    // Item placement
    // =========================================================================

    @Test
    void cableItemCreatesCableAndModemPartsWithSupportDirection() {
        BlockCable block = new BlockCable();
        FmpItemCable item = new FmpItemCable(block);
        EntityPlayer player = mock(EntityPlayer.class);
        World world = mock(World.class);
        when(world.getHeight()).thenReturn(256);
        when(world.isSideSolid(anyInt(), anyInt(), anyInt(), any(ForgeDirection.class))).thenReturn(true);

        ItemStack cableStack = new ItemStack(item, 1, 0);
        TMultiPart cable = item
            .newPart(cableStack, player, world, new BlockCoord(0, 64, 0), 2, new Vector3(0.5, 0.5, 0.5));
        assertTrue(cable instanceof PartCable);

        ItemStack modemStack = new ItemStack(item, 1, 1);
        TMultiPart modem = item
            .newPart(modemStack, player, world, new BlockCoord(0, 64, 0), 2, new Vector3(0.5, 0.5, 0.5));
        assertTrue(modem instanceof PartModem);
        assertEquals(3, ((PartModem) modem).getDirection(), "clicking the north face places on the south support");

        when(world.isSideSolid(anyInt(), anyInt(), anyInt(), any(ForgeDirection.class))).thenReturn(false);
        assertNull(
            item.newPart(modemStack, player, world, new BlockCoord(0, 64, 0), 2, new Vector3(0.5, 0.5, 0.5)),
            "a wall modem cannot be placed without a solid support");
    }

    // =========================================================================
    // Converter mapping
    // =========================================================================

    @Test
    void converterMapsEveryCableMetadataPreservingState() {
        BlockCable oldBlock = ComputerCraft.Blocks.cable;
        try {
            ComputerCraft.Blocks.cable = new BlockCable();
            FmpConverter converter = new FmpConverter();

            assertEquals(Arrays.asList(ComputerCraft.Blocks.cable), toList(converter.blockTypes()));

            dan200.computercraft.shared.peripheral.modem.TileCable tile = mock(
                dan200.computercraft.shared.peripheral.modem.TileCable.class);
            when(tile.getLabel()).thenReturn("saved");
            when(tile.isPeripheralAccessAllowed()).thenReturn(true);
            when(tile.getAttachedPeripheralID()).thenReturn(88);

            World world = mock(World.class);
            when(world.getBlock(anyInt(), anyInt(), anyInt())).thenReturn(ComputerCraft.Blocks.cable);
            when(world.getTileEntity(anyInt(), anyInt(), anyInt())).thenReturn(tile);

            when(world.getBlockMetadata(anyInt(), anyInt(), anyInt())).thenReturn(13);
            TMultiPart cable = converter.convert(world, new BlockCoord(1, 64, 1));
            assertTrue(cable instanceof PartCable);
            assertEquals("saved", ((PartCable) cable).getLabel());

            when(world.getBlockMetadata(anyInt(), anyInt(), anyInt())).thenReturn(4);
            TMultiPart modem = converter.convert(world, new BlockCoord(1, 64, 1));
            assertTrue(modem instanceof PartModem);
            PartModem modemPart = (PartModem) modem;
            assertEquals(4, modemPart.getDirection());
            assertEquals("saved", modemPart.getLabel());
            assertTrue(modemPart.isPeripheralAccessAllowed());
            assertEquals(88, modemPart.getAttachedPeripheralID());

            when(world.getBlockMetadata(anyInt(), anyInt(), anyInt())).thenReturn(9);
            TMultiPart intermediate = converter.convert(world, new BlockCoord(1, 64, 1));
            assertTrue(intermediate instanceof PartModemWithCableIntermediate);
            PartModemWithCableIntermediate mid = (PartModemWithCableIntermediate) intermediate;
            assertEquals(3, mid.getModemDirection());
            assertEquals(
                "saved",
                mid.getModemPart()
                    .getLabel());
            assertTrue(
                mid.getModemPart()
                    .isPeripheralAccessAllowed());
            assertEquals(
                88,
                mid.getModemPart()
                    .getAttachedPeripheralID());
        } finally {
            ComputerCraft.Blocks.cable = oldBlock;
        }
    }

    // =========================================================================
    // Node lookup and mixed traversal
    // =========================================================================

    @Test
    void nodeLookupReturnsMultipartCableAndModemParts() {
        TestWorld world = new TestWorld();
        PartCable cable = new PartCable();
        PartModem modem = new PartModem(2);
        TestMultipartTile tile = world.addMultipart(1, 64, 1, cable, modem);

        FmpNodeLookup lookup = new FmpNodeLookup();
        List<IWiredNode> nodes = lookup.getNodes(world.world, 1, 64, 1);
        assertEquals(2, nodes.size());
        assertTrue(nodes.contains(cable));
        assertTrue(nodes.contains(modem));

        when(world.world.getTileEntity(2, 64, 2)).thenReturn(mock(TileEntity.class));
        assertTrue(
            lookup.getNodes(world.world, 2, 64, 2)
                .isEmpty());
        assertTrue(
            lookup.getNodes(null, 0, 0, 0)
                .isEmpty());

        // Unloaded/chunk-separated parts must disappear from lookup until they rejoin.
        tile.onChunkUnload();
        assertTrue(
            lookup.getNodes(world.world, 1, 64, 1)
                .isEmpty(),
            "unloaded parts must not be returned");
        assertTrue(
            WiredNodes.getNodesAt(world.world, 1, 64, 1)
                .isEmpty(),
            "WiredNodes must not return unloaded parts");
        tile.onChunkLoad();
        assertEquals(
            2,
            lookup.getNodes(world.world, 1, 64, 1)
                .size(),
            "rejoined parts must be visible again");
    }

    @Test
    void mixedMultipartCableAndModemTraverseAsOneCostZeroComponent() {
        TestWorld world = new TestWorld();
        PartCable cable = new PartCable();
        PartModem modem = new PartModem(2);
        world.addMultipart(1, 64, 1, cable, modem);

        FmpNodeLookup lookup = new FmpNodeLookup();
        WiredNodes.registerLookup(lookup);
        try {
            List<IWiredNode> visited = new ArrayList<>();
            List<Integer> distances = new ArrayList<>();
            WiredNodes.searchNetwork(cable, (node, distance) -> {
                visited.add(node);
                distances.add(distance);
            });

            assertEquals(2, visited.size());
            assertTrue(visited.contains(cable));
            assertTrue(visited.contains(modem));
            assertEquals(2, distances.get(0));
            assertEquals(2, distances.get(1));
            assertTrue(WiredNodes.isCable(world.world, 1, 64, 1));
        } finally {
            WiredNodes.clearLookup();
        }
    }

    // =========================================================================
    // Tick flags and lifecycle
    // =========================================================================

    @Test
    void configuredTickFlagsMatchPartNeeds() {
        assertFalse(new PartCable().doesTick(), "cable parts are static and must not tick");
        assertTrue(new PartModem().doesTick(), "modem parts need update ticks for packets and peripherals");
        assertFalse(
            new PartModemWithCableIntermediate().doesTick(),
            "the split intermediate schedules a tick and must not use regular update ticks");
    }

    @Test
    void partRemovalAndChunkUnloadDetachBridgesAndClearCaches() throws Exception {
        TestWorld world = new TestWorld();
        PartCable cableA = new PartCable();
        PartModem modemA = new PartModem(2);
        TestMultipartTile tileA = world.addMultipart(0, 64, 0, cableA, modemA);
        PartCable cableB = new PartCable();
        PartModem modemB = new PartModem(2);
        world.addMultipart(5, 64, 0, cableB, modemB);

        WiredNodes.registerLookup(new FmpNodeLookup());
        try {
            IWiredNetworkBridge bridge = TileCable.createWiredNetworkBridge(tileA, tileB(world, 5, 64, 0));
            assertNotNull(bridge);
            assertTrue(bridge.isValid());

            // Chunk unload on side A detaches the bridge and hides A's nodes from lookup.
            tileA.onChunkUnload();
            assertFalse(bridge.isValid());
            assertTrue(bridgeNeighbors(cableB).isEmpty(), "surviving side must not keep the stale bridge");
            assertTrue(
                WiredNodes.getNodesAt(world.world, 0, 64, 0)
                    .isEmpty(),
                "unloaded tile nodes must not remain resolvable");

            // Rejoin makes the node valid again, but does not resurrect the detached bridge.
            tileA.onChunkLoad();
            assertTrue(cableA.isNodeValid());
            assertFalse(bridge.isValid());
            assertTrue(bridgeNeighbors(cableA).isEmpty());
            assertTrue(bridgeNeighbors(cableB).isEmpty());

            IWiredNetworkBridge second = TileCable.createWiredNetworkBridge(tileA, tileB(world, 5, 64, 0));
            assertNotNull(second);
            assertTrue(second.isValid());

            // Explicit part removal through the normal lifecycle hook detaches and notifies surviving side.
            cableA.onRemoved();
            assertFalse(second.isValid());
            assertTrue(bridgeNeighbors(cableB).isEmpty());

            // Removing the co-located cable drops modem access, its local name, and its cached network map.
            tileA.onChunkLoad();
            modemA.restoreState(true, 42);
            setField(modemA, "m_localPeripheralName", "inventory_42");
            Map<String, IPeripheral> cached = new HashMap<>();
            cached.put("inventory_42", mock(IPeripheral.class));
            setField(modemA, "m_peripheralsByName", cached);
            tileA.setPartList(Collections.singletonList(modemA));
            modemA.onPartChanged(cableA);
            assertFalse(modemA.canExposePeripheral());
            assertFalse(modemA.isPeripheralAccessAllowed());
            assertNull(modemA.getConnectedPeripheralName());
            assertTrue(
                modemA.getNetworkPeripherals()
                    .isEmpty());
        } finally {
            WiredNodes.clearLookup();
        }
    }

    @Test
    void detachFromMultipartSideNotifiesSurvivingBlockSide() throws Exception {
        BlockCable oldBlock = ComputerCraft.Blocks.cable;
        try {
            ComputerCraft.Blocks.cable = new BlockCable();
            TestWorld world = new TestWorld();
            PartCable part = new PartCable();
            TestMultipartTile multipart = world.addMultipart(0, 64, 0, part);
            TileCable block = world.addBlockCable(5, 64, 0, 13);

            WiredNodes.registerLookup(new FmpNodeLookup());
            try {
                IWiredNetworkBridge bridge = TileCable.createWiredNetworkBridge(multipart, block);
                assertNotNull(bridge);
                assertTrue(bridge.isValid());

                setBoolean(block, "m_localPeripheralDirty", false);
                setBoolean(block, "m_peripheralsKnown", true);

                part.onWorldSeparate();

                assertFalse(bridge.isValid());
                assertTrue(bridgeNeighbors(block).isEmpty());
                assertTrue(getBoolean(block, "m_localPeripheralDirty"), "surviving block must be marked dirty");
                assertFalse(getBoolean(block, "m_peripheralsKnown"), "surviving block must rebuild its map");
            } finally {
                WiredNodes.clearLookup();
            }
        } finally {
            ComputerCraft.Blocks.cable = oldBlock;
        }
    }

    // =========================================================================
    // Occlusion probes
    // =========================================================================

    @Test
    void coverPartSuppressesCableArmConnectionBoundsAndCollision() {
        BlockCable oldBlock = ComputerCraft.Blocks.cable;
        try {
            ComputerCraft.Blocks.cable = new BlockCable();
            TestWorld world = new TestWorld();
            world.addBlockCable(1, 64, 0, 13);

            PartCable cable = new PartCable();
            CoverPart cover = new CoverPart(5);
            world.addMultipart(0, 64, 0, cable, cover);
            cable.onNeighborChanged();

            assertFalse(cable.canConnect(5), "a cover over the arm must block the connection");
            assertFalse(cable.hasRenderArm(5), "no arm should render through a cover");
            assertEquals(0.625, cable.getBounds().max.x, 1e-9, "bounds must stay at the center with side 5 blocked");
            for (Cuboid6 box : cable.getCollisionBoxes()) {
                assertTrue(box.max.x <= 0.625 + 1e-9, "collision must not extend into the covered arm");
            }

            // Control: without the cover, the adjacent block cable produces the arm and collision extension.
            TestWorld openWorld = new TestWorld();
            openWorld.addBlockCable(1, 64, 0, 13);
            PartCable openCable = new PartCable();
            openWorld.addMultipart(0, 64, 0, openCable);
            openCable.onNeighborChanged();

            assertTrue(openCable.canConnect(5));
            assertTrue(openCable.hasRenderArm(5));
            assertEquals(1.0, openCable.getBounds().max.x, 1e-9);
            boolean collisionExtended = false;
            for (Cuboid6 box : openCable.getCollisionBoxes()) {
                if (box.max.x >= 1.0 - 1e-9) {
                    collisionExtended = true;
                }
            }
            assertTrue(collisionExtended, "collision must include the rendered arm without a cover");
        } finally {
            ComputerCraft.Blocks.cable = oldBlock;
        }
    }

    @Test
    void coLocatedModemKeepsCableArmAndConnectionMask() {
        BlockCable oldBlock = ComputerCraft.Blocks.cable;
        try {
            ComputerCraft.Blocks.cable = new BlockCable();
            TestWorld world = new TestWorld();
            PartCable cable = new PartCable();
            PartModem modem = new PartModem(2);
            world.addMultipart(0, 64, 0, cable, modem);
            cable.onNeighborChanged();

            assertTrue(cable.canConnect(2), "the co-located modem face must allow the cable to reach it");
            assertTrue(cable.hasRenderArm(2), "the cable arm must render into the co-located modem");
            assertEquals(0.0, cable.getBounds().min.z, 1e-9, "bounds must extend to the co-located modem face");
            assertFalse(cable.hasRenderArm(3), "an empty opposite face must not render an arm");
            boolean collisionExtended = false;
            for (Cuboid6 box : cable.getCollisionBoxes()) {
                if (box.min.z <= 1e-9) {
                    collisionExtended = true;
                }
            }
            assertTrue(collisionExtended, "collision must include the arm reaching the co-located modem");
        } finally {
            ComputerCraft.Blocks.cable = oldBlock;
        }
    }

    @Test
    void bridgeVisualFacesRenderArmsAndExtendBoundsThenDetach() {
        BlockCable oldBlock = ComputerCraft.Blocks.cable;
        try {
            ComputerCraft.Blocks.cable = new BlockCable();
            TestWorld world = new TestWorld();
            PartCable cableA = new PartCable();
            TestMultipartTile tileA = world.addMultipart(0, 64, 0, cableA);
            PartCable cableB = new PartCable();
            TestMultipartTile tileB = world.addMultipart(6, 64, 0, cableB);

            WiredNodes.registerLookup(new FmpNodeLookup());
            try {
                assertFalse(cableA.hasRenderArm(5), "no arm before the bridge exists");
                assertEquals(0.625, cableA.getBounds().max.x, 1e-9);

                IWiredNetworkBridge bridge = TileCable
                    .createWiredNetworkBridge(tileA, tileB, ForgeDirection.EAST, ForgeDirection.WEST);
                assertNotNull(bridge);
                assertTrue(bridge.isValid());
                assertTrue(cableA.isBridgeFaceVisible(5));
                assertTrue(cableB.isBridgeFaceVisible(4));
                assertTrue(cableA.hasRenderArm(5), "bridged east face renders an arm");
                assertTrue(cableB.hasRenderArm(4), "bridged west face renders an arm");
                assertEquals(1.0, cableA.getBounds().max.x, 1e-9);
                assertEquals(0.0, cableB.getBounds().min.x, 1e-9);

                bridge.detach();
                assertFalse(cableA.isBridgeFaceVisible(5));
                assertFalse(cableB.isBridgeFaceVisible(4));
                assertFalse(cableA.hasRenderArm(5));
                assertEquals(0.625, cableA.getBounds().max.x, 1e-9);
                assertEquals(0.375, cableB.getBounds().min.x, 1e-9);
            } finally {
                WiredNodes.clearLookup();
            }
        } finally {
            ComputerCraft.Blocks.cable = oldBlock;
        }
    }

    // =========================================================================
    // Generalized bridge behavior with multipart endpoints
    // =========================================================================

    @Test
    void multipartBridgeForwardsPacketsBothWaysAndRejectsInvalidEndpoints() {
        TestWorld world = new TestWorld();
        PartCable cableA = new PartCable();
        PartModem modemA = new PartModem(2);
        TestMultipartTile tileA = world.addMultipart(0, 64, 0, cableA, modemA);
        PartCable cableB = new PartCable();
        PartModem modemB = new PartModem(2);
        TestMultipartTile tileB = world.addMultipart(6, 64, 0, cableB, modemB);

        PartCable cableOnly = new PartCable();
        TestMultipartTile tileC = world.addMultipart(12, 64, 0, cableOnly);
        PartModem bareModem = new PartModem(2);
        TestMultipartTile modemOnlyTile = world.addMultipart(18, 64, 0, bareModem);

        WiredNodes.registerLookup(new FmpNodeLookup());
        try {
            RecordingReceiver receiverB = new RecordingReceiver(9);
            modemB.addReceiver(receiverB);

            IWiredNetworkBridge bridge = TileCable.createWiredNetworkBridge(tileA, tileB);
            assertNotNull(bridge);
            assertTrue(bridge.isValid());
            assertTrue(bridgeNeighbors(cableA).contains(cableB));
            assertTrue(bridgeNeighbors(cableB).contains(cableA));

            Object senderA = new Object();
            modemA.transmit(9, 10, "a-to-b", 256.0, 0.5, 64.5, 0.5, senderA);
            modemA.update();
            assertEquals(1, receiverB.messages.size());
            assertEquals(10, receiverB.messages.get(0).replyChannel);
            assertEquals("a-to-b", receiverB.messages.get(0).payload);
            assertEquals(3.0, receiverB.messages.get(0).distance, 0.0);
            assertEquals(senderA, receiverB.messages.get(0).sender);

            RecordingReceiver receiverA = new RecordingReceiver(9);
            modemA.addReceiver(receiverA);
            modemB.transmit(9, 11, "b-to-a", 256.0, 6.5, 64.5, 0.5, new Object());
            modemB.update();
            assertEquals(1, receiverA.messages.size());
            assertEquals(11, receiverA.messages.get(0).replyChannel);
            assertEquals("b-to-a", receiverA.messages.get(0).payload);
            assertEquals(3.0, receiverA.messages.get(0).distance, 0.0);

            // Parallel bridges are deduplicated by traversal.
            receiverB.messages.clear();
            IWiredNetworkBridge parallel = TileCable.createWiredNetworkBridge(tileA, tileB);
            assertNotNull(parallel);
            modemA.transmit(9, 12, "parallel", 256.0, 0.5, 64.5, 0.5, senderA);
            modemA.update();
            assertEquals(1, receiverB.messages.size(), "a parallel bridge must not duplicate delivery");
            parallel.detach();

            bridge.detach();
            assertFalse(bridge.isValid());
            assertTrue(bridgeNeighbors(cableA).isEmpty());
            assertTrue(bridgeNeighbors(cableB).isEmpty());
            modemA.transmit(9, 13, "after-detach", 256.0, 0.5, 64.5, 0.5, senderA);
            modemA.update();
            assertEquals(1, receiverB.messages.size(), "detached bridge must not forward");

            // Both ends must be conduit nodes; a bare modem or a non-tile argument is rejected.
            assertNull(TileCable.createWiredNetworkBridge(tileA, modemOnlyTile));
            assertNull(TileCable.createWiredNetworkBridge(modemOnlyTile, tileA));
            assertNull(TileCable.createWiredNetworkBridge(tileA, mock(TileEntity.class)));
            assertNull(TileCable.createWiredNetworkBridge(tileA, tileA));
            assertNotNull(TileCable.createWiredNetworkBridge(tileA, tileC));

            // Client-side, unloaded, destroyed, and wrong-tile cases are rejected.
            TestWorld clientWorld = new TestWorld();
            PartCable clientCable = new PartCable();
            TestMultipartTile clientTile = clientWorld.addMultipart(0, 64, 0, clientCable);
            clientWorld.world.isRemote = true;
            assertNull(TileCable.createWiredNetworkBridge(tileA, clientTile));

            TestWorld unloadedWorld = new TestWorld();
            PartCable unloadedCable = new PartCable();
            TestMultipartTile unloadedTile = unloadedWorld.addMultipart(0, 64, 0, unloadedCable);
            unloadedWorld.unload(0, 64, 0);
            assertNull(TileCable.createWiredNetworkBridge(tileA, unloadedTile));

            cableA.onWorldSeparate();
            assertNull(
                TileCable.createWiredNetworkBridge(tileA, tileB),
                "destroyed multipart endpoint must be rejected");
            tileA.onChunkLoad();

            TestMultipartTile detachedTile = new TestMultipartTile();
            PartCable detachedCable = new PartCable();
            detachedTile.setWorldObj(world.world);
            detachedTile.xCoord = 30;
            detachedTile.yCoord = 64;
            detachedTile.zCoord = 0;
            detachedTile.setPartList(Collections.singletonList(detachedCable));
            detachedCable.bind(detachedTile);
            assertNull(
                TileCable.createWiredNetworkBridge(tileB, detachedTile),
                "a tile not present in the world must be rejected");
        } finally {
            WiredNodes.clearLookup();
        }
    }

    @Test
    void mixedBlockAndMultipartBridgeForwardsWithExpectedDistance() throws Exception {
        BlockCable oldBlock = ComputerCraft.Blocks.cable;
        try {
            ComputerCraft.Blocks.cable = new BlockCable();
            TestWorld world = new TestWorld();
            TileCable block = world.addBlockCable(0, 64, 0, 13);
            PartCable part = new PartCable();
            PartModem modem = new PartModem(2);
            TestMultipartTile multipart = world.addMultipart(8, 64, 0, part, modem);

            WiredNodes.registerLookup(new FmpNodeLookup());
            try {
                RecordingReceiver blockReceiver = new RecordingReceiver(4);
                block.addReceiver(blockReceiver);

                IWiredNetworkBridge bridge = TileCable.createWiredNetworkBridge(block, multipart);
                assertNotNull(bridge);
                assertTrue(bridge.isValid());

                modem.transmit(4, 5, "part-to-block", 256.0, 8.5, 64.5, 0.5, new Object());
                modem.update();
                assertEquals(1, blockReceiver.messages.size());
                assertEquals(3.0, blockReceiver.messages.get(0).distance, 0.0);

                RecordingReceiver modemReceiver = new RecordingReceiver(4);
                modem.addReceiver(modemReceiver);
                block.transmit(4, 6, "block-to-part", 256.0, 0.5, 64.5, 0.5, new Object());
                block.updateEntity();
                assertEquals(1, modemReceiver.messages.size());
                assertEquals(3.0, modemReceiver.messages.get(0).distance, 0.0);

                bridge.detach();
                assertFalse(bridge.isValid());
            } finally {
                WiredNodes.clearLookup();
            }
        } finally {
            ComputerCraft.Blocks.cable = oldBlock;
        }
    }

    // =========================================================================
    // Item, converter, and traversal edge cases
    // =========================================================================

    @Test
    void cableItemKeepsDamageAndFallbackBehavior() {
        BlockCable oldBlock = ComputerCraft.Blocks.cable;
        try {
            BlockCable cableBlock = new BlockCable();
            ComputerCraft.Blocks.cable = cableBlock;
            FmpItemCable item = new FmpItemCable(cableBlock);

            assertEquals(PeripheralType.Cable, item.getPeripheralType(0));
            assertEquals(PeripheralType.WiredModem, item.getPeripheralType(1));
            assertEquals(1, item.getMetadata(1));
            assertEquals(64, item.getItemStackLimit());
            assertEquals("tile.computercraft:cable", item.getUnlocalizedName(new ItemStack(item, 1, 0)));
            assertEquals("tile.computercraft:wired_modem", item.getUnlocalizedName(new ItemStack(item, 1, 1)));

            assertNull(
                item.newPart(null, mock(EntityPlayer.class), mock(World.class), new BlockCoord(0, 64, 0), 2, null));
            assertNull(
                item.newPart(new ItemStack(item, 1, 0), mock(EntityPlayer.class), mock(World.class), null, 2, null));

            // With FMP inactive, FmpItemCable must preserve the old block upgrade path.
            FmpCompat.resetForTesting();
            World world = mock(World.class);
            world.isRemote = false;
            when(world.getBlock(0, 64, 0)).thenReturn(cableBlock);
            when(world.getBlockMetadata(0, 64, 0)).thenReturn(2);
            TileCable tile = mock(TileCable.class);
            when(tile.getDirection()).thenReturn(2);
            when(world.getTileEntity(0, 64, 0)).thenReturn(tile);

            EntityPlayer player = mock(EntityPlayer.class);
            ItemStack stack = new ItemStack(item, 1, 0);
            assertTrue(item.onItemUse(stack, player, world, 0, 64, 0, 1, 0.5F, 0.5F, 0.5F));
            assertEquals(0, stack.stackSize);
            verify(world).setBlockMetadataWithNotify(0, 64, 0, 8, 3);
            verify(tile).networkChanged();
        } finally {
            ComputerCraft.Blocks.cable = oldBlock;
            FmpCompat.resetForTesting();
        }
    }

    @Test
    void converterHandlesEdgeMetadataMissingTileAndWrongBlock() {
        BlockCable oldBlock = ComputerCraft.Blocks.cable;
        try {
            ComputerCraft.Blocks.cable = new BlockCable();
            FmpConverter converter = new FmpConverter();
            World world = mock(World.class);
            TileCable tile = mock(TileCable.class);
            when(world.getBlock(anyInt(), anyInt(), anyInt())).thenReturn(ComputerCraft.Blocks.cable);
            when(world.getTileEntity(anyInt(), anyInt(), anyInt())).thenReturn(tile);

            for (int metadata : new int[] { 12, 14, 15 }) {
                when(world.getBlockMetadata(anyInt(), anyInt(), anyInt())).thenReturn(metadata);
                TMultiPart part = converter.convert(world, new BlockCoord(1, 64, 1));
                assertTrue(part instanceof PartModem, "metadata " + metadata + " must map to a wall modem");
                assertEquals(2, ((PartModem) part).getDirection(), "unmapped metadata must default to north");
            }

            when(world.getBlockMetadata(anyInt(), anyInt(), anyInt())).thenReturn(13);
            assertTrue(converter.convert(world, new BlockCoord(1, 64, 1)) instanceof PartCable);

            when(world.getTileEntity(anyInt(), anyInt(), anyInt())).thenReturn(null);
            when(world.getBlockMetadata(anyInt(), anyInt(), anyInt())).thenReturn(2);
            PartModem noTile = (PartModem) converter.convert(world, new BlockCoord(1, 64, 1));
            assertNotNull(noTile);
            assertFalse(noTile.isPeripheralAccessAllowed());
            assertEquals(-1, noTile.getAttachedPeripheralID());
            assertNull(noTile.getLabel());

            when(world.getBlockMetadata(anyInt(), anyInt(), anyInt())).thenReturn(9);
            PartModemWithCableIntermediate mid = (PartModemWithCableIntermediate) converter
                .convert(world, new BlockCoord(1, 64, 1));
            assertEquals(3, mid.getModemDirection());
            assertEquals(
                -1,
                mid.getModemPart()
                    .getAttachedPeripheralID());

            when(world.getBlock(anyInt(), anyInt(), anyInt())).thenReturn(mock(Block.class));
            assertNull(converter.convert(world, new BlockCoord(1, 64, 1)));
            assertNull(converter.convert(null, new BlockCoord(1, 64, 1)));
            assertNull(converter.convert(world, null));

            ComputerCraft.Blocks.cable = null;
            assertTrue(toList(converter.blockTypes()).isEmpty());
            assertNull(converter.convert(world, new BlockCoord(1, 64, 1)));
        } finally {
            ComputerCraft.Blocks.cable = oldBlock;
        }
    }

    @Test
    void mixedBlockAndMultipartChainMultipleHopsAndCycleTraversal() {
        BlockCable oldBlock = ComputerCraft.Blocks.cable;
        try {
            ComputerCraft.Blocks.cable = new BlockCable();
            TestWorld world = new TestWorld();
            TileCable block0 = world.addBlockCable(0, 64, 0, 13);
            PartCable cable1 = new PartCable();
            PartModem modem1 = new PartModem(2);
            world.addMultipart(1, 64, 0, cable1, modem1);
            PartCable cable2 = new PartCable();
            PartModem modem2 = new PartModem(2);
            world.addMultipart(2, 64, 0, cable2, modem2);
            TileCable block3 = world.addBlockCable(3, 64, 0, 13);

            // A 2x2 cycle alternating block cables and multipart cables.
            TileCable cycleBlockA = world.addBlockCable(0, 64, 2, 13);
            PartCable cyclePartB = new PartCable();
            world.addMultipart(1, 64, 2, cyclePartB);
            TileCable cycleBlockC = world.addBlockCable(1, 64, 3, 13);
            PartCable cyclePartD = new PartCable();
            world.addMultipart(0, 64, 3, cyclePartD);

            WiredNodes.registerLookup(new FmpNodeLookup());
            try {
                Map<IWiredNode, Integer> fromBlock = visitAll(block0);
                assertEquals(2, fromBlock.get(block0));
                assertEquals(3, fromBlock.get(cable1));
                assertEquals(3, fromBlock.get(modem1), "co-located modem shares the cable distance");
                assertEquals(4, fromBlock.get(cable2));
                assertEquals(4, fromBlock.get(modem2));
                assertEquals(5, fromBlock.get(block3));

                Map<IWiredNode, Integer> fromModem = visitAll(modem1);
                assertEquals(2, fromModem.get(modem1));
                assertEquals(2, fromModem.get(cable1));
                assertEquals(3, fromModem.get(block0));
                assertEquals(3, fromModem.get(cable2));
                assertEquals(4, fromModem.get(block3));

                Map<IWiredNode, Integer> cycle = visitAll(cycleBlockA);
                assertEquals(4, cycle.size(), "cycle nodes must each be visited once");
                assertEquals(2, cycle.get(cycleBlockA));
                assertEquals(3, cycle.get(cyclePartB));
                assertEquals(3, cycle.get(cyclePartD));
                assertEquals(4, cycle.get(cycleBlockC));
            } finally {
                WiredNodes.clearLookup();
            }
        } finally {
            ComputerCraft.Blocks.cable = oldBlock;
        }
    }

    @Test
    void multipartCableDistanceIsCappedAt256() {
        TestWorld world = new TestWorld();
        PartCable[] line = new PartCable[300];
        for (int i = 0; i < line.length; i++) {
            line[i] = new PartCable();
            world.addMultipartQuiet(i, 64, 0, line[i]);
        }
        for (PartCable part : line) {
            part.rebuildConnections();
        }

        WiredNodes.registerLookup(new FmpNodeLookup());
        try {
            Map<IWiredNode, Integer> distances = visitAll(line[0]);
            assertEquals(255, distances.size());
            assertEquals(2, distances.get(line[0]));
            assertEquals(256, distances.get(line[254]));
            assertNull(distances.get(line[255]));
            assertNull(distances.get(line[299]));
        } finally {
            WiredNodes.clearLookup();
        }
    }

    // =========================================================================
    // Helpers for new tests
    // =========================================================================

    private static TestMultipartTile tileB(TestWorld world, int x, int y, int z) {
        return (TestMultipartTile) world.world.getTileEntity(x, y, z);
    }

    private static List<IWiredNode> bridgeNeighbors(IWiredNode node) {
        List<IWiredNode> neighbors = new ArrayList<>();
        node.getBridgeNeighbors(neighbors);
        return neighbors;
    }

    private static Map<IWiredNode, Integer> visitAll(IWiredNode start) {
        Map<IWiredNode, Integer> distances = new HashMap<>();
        WiredNodes.searchNetwork(
            start,
            (node, distance) -> { assertNull(distances.put(node, distance), "node visited more than once"); });
        return distances;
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

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass()
            .getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static final class TestMultipartTile extends TileMultipart {

        @Override
        public TMultiPart partMap(int slot) {
            for (TMultiPart part : this.jPartList()) {
                if (part instanceof TSlottedPart && ((((TSlottedPart) part).getSlotMask() & (1 << slot)) != 0)) {
                    return part;
                }
            }
            return null;
        }
    }

    private static final class TestWorld {

        final World world = mock(World.class);
        private final Map<String, TileEntity> tiles = new HashMap<>();
        private final Map<String, Integer> metadata = new HashMap<>();
        private final Map<String, Block> blocks = new HashMap<>();
        private final Set<String> unloaded = new HashSet<>();

        TestWorld() {
            this.world.isRemote = false;
            when(this.world.getHeight()).thenReturn(256);
            when(this.world.blockExists(anyInt(), anyInt(), anyInt())).thenAnswer(invocation -> {
                String key = key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
                return !this.unloaded.contains(key);
            });
            when(this.world.getTileEntity(anyInt(), anyInt(), anyInt())).thenAnswer(
                invocation -> this.tiles
                    .get(key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2))));
            when(this.world.getBlock(anyInt(), anyInt(), anyInt())).thenAnswer(
                invocation -> this.blocks
                    .get(key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2))));
            when(this.world.getBlockMetadata(anyInt(), anyInt(), anyInt())).thenAnswer(
                invocation -> this.metadata.getOrDefault(
                    key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)),
                    0));
        }

        TestMultipartTile addMultipart(int x, int y, int z, TMultiPart... parts) {
            TestMultipartTile tile = new TestMultipartTile();
            tile.setWorldObj(this.world);
            tile.xCoord = x;
            tile.yCoord = y;
            tile.zCoord = z;
            this.tiles.put(key(x, y, z), tile);
            tile.setPartList(new ArrayList<>(Arrays.asList(parts)));
            for (TMultiPart part : parts) {
                part.bind(tile);
            }
            for (TMultiPart part : parts) {
                part.onWorldJoin();
            }
            return tile;
        }

        TestMultipartTile addMultipartQuiet(int x, int y, int z, TMultiPart... parts) {
            TestMultipartTile tile = new TestMultipartTile();
            tile.setWorldObj(this.world);
            tile.xCoord = x;
            tile.yCoord = y;
            tile.zCoord = z;
            this.tiles.put(key(x, y, z), tile);
            tile.setPartList(new ArrayList<>(Arrays.asList(parts)));
            for (TMultiPart part : parts) {
                part.bind(tile);
            }
            return tile;
        }

        TileCable addBlockCable(int x, int y, int z, int meta) {
            TileCable tile = new TileCable();
            tile.setWorldObj(this.world);
            tile.xCoord = x;
            tile.yCoord = y;
            tile.zCoord = z;
            String key = key(x, y, z);
            this.tiles.put(key, tile);
            this.blocks.put(key, ComputerCraft.Blocks.cable);
            this.metadata.put(key, meta);
            return tile;
        }

        void unload(int x, int y, int z) {
            this.unloaded.add(key(x, y, z));
        }

        private static String key(int x, int y, int z) {
            return x + "," + y + "," + z;
        }
    }

    /** Test-only face cover occupying a side slot and occluding the cable arm on that side. */
    private static final class CoverPart extends JCuboidPart implements TSlottedPart, JNormalOcclusion {

        private static final Cuboid6 BOX = new Cuboid6(0.75, 0.0, 0.0, 1.0, 1.0, 1.0);
        private final int m_slot;

        CoverPart(int slot) {
            this.m_slot = slot;
        }

        @Override
        public String getType() {
            return "cc_fmp_test:cover";
        }

        @Override
        public int getSlotMask() {
            return 1 << this.m_slot;
        }

        @Override
        public boolean occlusionTest(TMultiPart npart) {
            return NormalOcclusionTest.apply(this, npart);
        }

        @Override
        public Iterable<Cuboid6> getOcclusionBoxes() {
            return Collections.singletonList(BOX);
        }

        @Override
        public Cuboid6 getBounds() {
            return BOX;
        }
    }

    private static final class RecordingReceiver implements IReceiver {

        private final int channel;
        private final List<ReceivedPacket> messages = new ArrayList<>();

        RecordingReceiver(int channel) {
            this.channel = channel;
        }

        @Override
        public int getChannel() {
            return this.channel;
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
            this.messages.add(new ReceivedPacket(replyChannel, payload, distance, sender));
        }
    }

    private static final class ReceivedPacket {

        final int replyChannel;
        final Object payload;
        final double distance;
        final Object sender;

        ReceivedPacket(int replyChannel, Object payload, double distance, Object sender) {
            this.replyChannel = replyChannel;
            this.payload = payload;
            this.distance = distance;
            this.sender = sender;
        }
    }

    private static <T> List<T> toList(Iterable<T> iterable) {
        List<T> result = new ArrayList<>();
        for (T item : iterable) {
            result.add(item);
        }
        return result;
    }
}
