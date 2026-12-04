package dan200.computercraft.shared.peripheral.modem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.lang.reflect.Field;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dan200.computercraft.api.peripheral.IPeripheral;

/**
 * The local peripheral a {@link TileCable} exposes must be resolved on the server thread, not wherever it is read.
 *
 * <p>
 * {@code TileCable.Peripheral.attach} runs on a Computer Worker thread (peripheral attach work is queued through
 * {@code ComputerThread}) and asks for the local peripheral's name to keep its own name out of the network map. That
 * used to resolve the peripheral on the spot and reach, in order, {@code World.getBlockMetadata},
 * {@code World.getTileEntity}, the whole provider and decorator chain, and
 * {@code TileComputerBase.createServerComputer}
 * &mdash; a map write into the server computer registry. The result was an off-thread world read, a chunk lookup on
 * the wrong thread, and the registry's {@code ConcurrentModificationException}. The name build also did a
 * {@code IDAssigner} disk read on that thread.
 * </p>
 *
 * <p>
 * These tests pin the contract that replaces it: the worker-facing getters are pure field reads, and the value they
 * answer with is whatever the server thread cached last.
 * </p>
 */
class TileCableLocalPeripheralCacheTest {

    private TileCable tile;
    private World world;

    @BeforeEach
    void setUp() {
        tile = new TileCable();
        world = mock(World.class);
        tile.setWorldObj(world);
        tile.xCoord = 12;
        tile.yCoord = 64;
        tile.zCoord = -3;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass()
            .getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void theWorkerFacingGettersNeverTouchTheWorld() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setBoolean("peripheralAccess", true);
        tile.readFromNBT(tag);

        // This is what TileCable.Peripheral.attach does, on a worker thread.
        assertNull(tile.getConnectedPeripheral());
        assertNull(tile.getConnectedPeripheralName());
        assertNull(tile.getLocalPeripheralNameForSide(3));

        verifyNoInteractions(world);
    }

    @Test
    void theGettersAnswerFromTheCache() throws Exception {
        // A peripheral and name as the server thread would have cached them.
        IPeripheral peripheral = mock(IPeripheral.class);
        set(tile, "m_localPeripheral", peripheral);
        set(tile, "m_localPeripheralName", "inventory_7");

        assertSame(peripheral, tile.getConnectedPeripheral());
        assertEquals("inventory_7", tile.getConnectedPeripheralName());
        assertEquals("inventory_7", tile.getLocalPeripheralNameForSide(3));

        // Still no world access, even though the peripheral is present: the getters never re-resolve.
        verifyNoInteractions(world);
    }

    @Test
    void loadingTheTileInvalidatesTheCache() throws Exception {
        set(tile, "m_localPeripheral", mock(IPeripheral.class));
        set(tile, "m_localPeripheralName", "inventory_7");

        NBTTagCompound tag = new NBTTagCompound();
        tag.setBoolean("peripheralAccess", true);
        tag.setInteger("peripheralID", 42);
        tile.readFromNBT(tag);

        // A restored id and access flag change what name the cache would produce, so the stale entry must be dropped
        // and a refresh requested, rather than reporting the previous tile object's peripheral to the network.
        assertNull(tile.getConnectedPeripheral());
        assertNull(tile.getConnectedPeripheralName());

        Field dirty = TileCable.class.getDeclaredField("m_localPeripheralDirty");
        dirty.setAccessible(true);
        assertEquals(true, dirty.get(tile), "loading must ask for a refresh on the next server tick");
    }
}
