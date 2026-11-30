package dan200.computercraft.gametest;

import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import dan200.computercraft.api.ComputerCraftAPI;
import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralProvider;
import dan200.computercraft.api.peripheral.IPeripheralTargeted;

/**
 * A peripheral that exists only for the game test, and the provider that attaches it to a placed block.
 *
 * <p>
 * The provider is registered from the game-test mod's {@code preInit}. FML runs every mod's {@code preInit} before
 * every mod's {@code init}, and ComputerCraft registers its own provider from {@code init}, so this provider is
 * consulted <em>first</em> — including ahead of ComputerCraft's generic {@code inventory} module. That is the
 * behaviour {@link ServerGameTests#checkEarlyProviderBeatsGenericModules()} pins, and the mechanism a third-party
 * add-on relies on to see machine tiles that are {@code IInventory}.
 * </p>
 *
 * <p>
 * The probe deliberately claims a furnace, which <em>is</em> an {@code IInventory}: if the claim did not win, the
 * block would resolve as {@code inventory} and the test would fail.
 * </p>
 */
final class ProbePeripheral implements IPeripheral, IPeripheralTargeted {

    /** Type reported to Lua; asserted in-game so a rename cannot pass unnoticed. */
    static final String TYPE = "cc_gametest_probe";

    private static final String[] METHOD_NAMES = new String[] { "ping", "getAttachment" };

    /** Attach/detach counters. The peripheral object is recreated per lookup, so these must be static. */
    static final AtomicInteger ATTACHES = new AtomicInteger();
    static final AtomicInteger DETACHES = new AtomicInteger();

    /** The {@link IComputerAccess} of the last attach, used by {@link ComputerGameTests}. */
    static volatile IComputerAccess lastComputer;
    /** The attachment name seen by the last attach, used by {@link ComputerGameTests}. */
    static volatile String lastAttachmentName;

    private final Object m_target;

    ProbePeripheral(Object target) {
        this.m_target = target;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Registration
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Registers the probe provider. Must be called from the game-test mod's {@code preInit} — see the class javadoc
     * for why that timing is the point of the test.
     */
    static void registerProvider() {
        ComputerCraftAPI.registerPeripheralProvider(new IPeripheralProvider() {

            @Override
            public IPeripheral getPeripheral(World world, int x, int y, int z, int side) {
                if (world.getBlock(x, y, z) != GameTestMod.PROBE_BLOCK) {
                    return null;
                }
                TileEntity tile = world.getTileEntity(x, y, z);
                return new ProbePeripheral(tile != null ? tile : new int[] { x, y, z });
            }
        });
    }

    @Override
    public String getType() {
        return TYPE;
    }

    @Override
    public String[] getMethodNames() {
        return METHOD_NAMES;
    }

    @Override
    public Object[] callMethod(IComputerAccess computer, ILuaContext context, int method, Object[] args)
        throws LuaException, InterruptedException {
        switch (method) {
            case 0:
                return new Object[] { "pong" };
            case 1:
                return new Object[] { computer.getAttachmentName() };
            default:
                return null;
        }
    }

    @Override
    public void attach(IComputerAccess computer) {
        ATTACHES.incrementAndGet();
        lastComputer = computer;
        lastAttachmentName = computer.getAttachmentName();
    }

    @Override
    public void detach(IComputerAccess computer) {
        DETACHES.incrementAndGet();
    }

    @Override
    public boolean equals(IPeripheral other) {
        // Identity of the target block, matching ComputerCraft's own convention (InventoryPeripheral compares tiles).
        return other instanceof ProbePeripheral && ((ProbePeripheral) other).m_target == this.m_target;
    }

    @Override
    public Object getTarget() {
        return m_target;
    }
}
