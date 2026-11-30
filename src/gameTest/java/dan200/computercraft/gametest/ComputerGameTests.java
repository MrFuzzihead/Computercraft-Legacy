package dan200.computercraft.gametest;

import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.ForgeChunkManager;

import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralTargeted;
import dan200.computercraft.shared.computer.blocks.TileComputerBase;
import dan200.computercraft.shared.computer.core.ServerComputer;

/**
 * Assertions that need a real, running ComputerCraft computer.
 *
 * <p>
 * These cannot run on the server thread: a computer boots and attaches its peripherals only from the tick loop, so
 * blocking the thread that fires {@code FMLServerStartedEvent} would deadlock the test. {@link #prepare} places the
 * blocks on the server thread and turns the computer on; {@link #run} then waits on a worker thread for the attach
 * and asserts the attach/peripheral contract, and finally that {@code shutdown} detaches.
 * </p>
 *
 * <p>
 * What is being pinned: the peripheral that a computer sees is created fresh per lookup and identified by
 * {@code equals}, is exposed through {@code getAvailablePeripherals()} by side name, and forwards
 * {@code IPeripheralTargeted.getTarget()} — the three properties the upcoming add-on work depends on.
 * </p>
 */
final class ComputerGameTests {

    private static final String FAIL = GameTestMod.PREFIX + " FAIL ";
    private static final String PASS = GameTestMod.PREFIX + " ok   ";

    /** The six side names a computer can attach a peripheral to. */
    private static final String[] SIDES = new String[] { "bottom", "top", "back", "front", "right", "left" };

    private static final int COMPUTER_X = 16;
    private static final int COMPUTER_Y = 120;
    private static final int COMPUTER_Z = 0;

    private static WorldServer world;
    private static Block computerBlock;
    private static ServerComputer computer;
    private static TileEntity chestTile;

    /** Keeps the test chunk loaded: a dedicated server with no players unloads every chunk it can. */
    private static ForgeChunkManager.Ticket ticket;

    /** How many times {@link #keepAlive()} had to put a block back. Reported on failure. */
    private static int restores;

    private static int failures;
    private static int checks;

    private ComputerGameTests() {}

    /**
     * Places the computer, a probe block and a chest, then turns the computer on. Must run on the server thread.
     *
     * @param serverWorld the overworld
     */
    static void prepare(WorldServer serverWorld) {
        world = serverWorld;
        restores = 0;
        ProbePeripheral.lastComputer = null;
        ProbePeripheral.lastAttachmentName = null;

        computerBlock = ComputerCraft.Blocks.computer;
        if (computerBlock == null) {
            return;
        }

        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                serverWorld.setBlock(COMPUTER_X + dx, COMPUTER_Y - 1, COMPUTER_Z + dz, Blocks.stone);
            }
        }
        serverWorld.setBlock(COMPUTER_X, COMPUTER_Y, COMPUTER_Z, computerBlock);
        // The probe sits next to the computer, so ComputerCraft resolves it on one of the six sides. A furnace, so
        // the same block also proves the provider ordering in ServerGameTests.
        serverWorld.setBlock(COMPUTER_X + 1, COMPUTER_Y, COMPUTER_Z, GameTestMod.PROBE_BLOCK);
        // The chest sits on another side and must still be resolved by ComputerCraft's own provider.
        serverWorld.setBlock(COMPUTER_X - 1, COMPUTER_Y, COMPUTER_Z, Blocks.chest);
        chestTile = serverWorld.getTileEntity(COMPUTER_X - 1, COMPUTER_Y, COMPUTER_Z);

        // Keep the chunk loaded so the computer's tile entity stays in loadedTileEntityList and ticks. A FakePlayer
        // would also work but crashes the dedicated server's EntityTracker (no network handler). The ticket owner
        // must be the mod container, not the mod object.
        ticket = ForgeChunkManager.requestTicket(GameTestMod.ticketOwner(), serverWorld, ForgeChunkManager.Type.NORMAL);
        forceChunk();

        TileEntity tile = serverWorld.getTileEntity(COMPUTER_X, COMPUTER_Y, COMPUTER_Z);
        if (tile instanceof TileComputerBase) {
            computer = ((TileComputerBase) tile).createServerComputer();
            // Resolve the neighbouring peripherals now: placing a block does not make ComputerCraft re-scan its
            // neighbours, and the attach in the tick loop needs the peripheral to be set first.
            ((TileComputerBase) tile).updateInput();
            if (computer != null) {
                computer.turnOn();
            }
        }
    }

    /**
     * Keeps the test computer alive. Called on the server thread at the start of every tick by
     * {@link GameTestMod}.
     *
     * <p>
     * A dedicated server that has no players queues every chunk for unload, and a queued chunk's tile entities stay
     * in {@code loadedTileEntityList} for one more tick. A stale computer tile whose block has been discarded makes
     * ComputerCraft's own {@code updateEntity} throw, which kills the server before the test can report — that is the
     * failure mode Peripherals++ hit on CI. Re-forcing the chunk and restoring the block is cheap insurance.
     * </p>
     */
    static void keepAlive() {
        if (world == null || computerBlock == null) {
            return;
        }
        forceChunk();
        if (!world.blockExists(COMPUTER_X, COMPUTER_Y, COMPUTER_Z)) {
            return;
        }
        if (world.getBlock(COMPUTER_X, COMPUTER_Y, COMPUTER_Z) != computerBlock) {
            world.setBlock(COMPUTER_X, COMPUTER_Y, COMPUTER_Z, computerBlock);
            restores++;
            TileEntity tile = world.getTileEntity(COMPUTER_X, COMPUTER_Y, COMPUTER_Z);
            if (tile instanceof TileComputerBase) {
                computer = ((TileComputerBase) tile).createServerComputer();
                if (computer != null) {
                    computer.turnOn();
                }
                ProbePeripheral.lastComputer = null;
            }
        }
    }

    private static void forceChunk() {
        if (ticket != null) {
            // Both chunks: the computer sits on a chunk boundary and its neighbours are on either side of it.
            ForgeChunkManager.forceChunk(ticket, new ChunkCoordIntPair(COMPUTER_X >> 4, COMPUTER_Z >> 4));
            ForgeChunkManager.forceChunk(ticket, new ChunkCoordIntPair((COMPUTER_X - 1) >> 4, COMPUTER_Z >> 4));
        }
    }

    /**
     * Runs the computer assertions. Called on a worker thread, because the computer needs the tick loop.
     *
     * @param timeoutMillis how long to wait for the computer to boot and attach
     * @return {@code { failures, checks }}
     */
    static int[] run(long timeoutMillis) {
        failures = 0;
        checks = 0;

        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (ProbePeripheral.lastComputer == null && System.currentTimeMillis() < deadline) {
            sleep(100);
        }

        check("computer booted and attached a peripheral", ProbePeripheral.lastComputer != null);
        if (ProbePeripheral.lastComputer == null) {
            System.out.println(FAIL + "no attach after " + timeoutMillis + "ms; block restores=" + restores);
            return new int[] { failures, checks };
        }

        IComputerAccess access = ProbePeripheral.lastComputer;
        check("attach happened exactly once", ProbePeripheral.ATTACHES.get() == 1);
        check("attachment name is a computer side", isSide(ProbePeripheral.lastAttachmentName));

        // Sides are attached in order once the computer starts, so the probe can attach before the chest does. Poll
        // rather than assume an order.
        Map<String, IPeripheral> available = access.getAvailablePeripherals();
        long availableDeadline = System.currentTimeMillis() + 20_000L;
        while (System.currentTimeMillis() < availableDeadline) {
            available = access.getAvailablePeripherals();
            if (available != null && byType(available, "inventory") != null) {
                break;
            }
            sleep(100);
        }

        check("getAvailablePeripherals is non-empty", available != null && !available.isEmpty());
        if (available == null) {
            return new int[] { failures, checks };
        }

        IPeripheral probe = byType(available, ProbePeripheral.TYPE);
        check("probe peripheral is available by side name", probe != null);

        IPeripheral chest = byType(available, "inventory");
        check("chest peripheral is available by side name", chest != null);
        if (chest != null) {
            check(
                "inventory method surface is unchanged",
                java.util.Arrays.equals(
                    new String[] { "size", "list", "getItemDetail", "getItemLimit", "pushItems", "pullItems" },
                    chest.getMethodNames()));
            check("chest peripheral is targeted", chest instanceof IPeripheralTargeted);
            if (chest instanceof IPeripheralTargeted) {
                check(
                    "chest peripheral targets the chest tile",
                    ((IPeripheralTargeted) chest).getTarget() == chestTile);
            }

            // getAvailablePeripheral(name) is what pushItems/pullItems use to find the peer, and it must hand back the
            // same instance the map holds.
            String name = nameOf(available, chest);
            check("named lookup finds the same instance", name != null && access.getAvailablePeripheral(name) == chest);
        }

        // Detach: shutdown() stops the computer on the tick loop, which detaches every attached peripheral exactly
        // once. This is the other half of the attach contract and cannot be tested headless.
        int attachesBefore = ProbePeripheral.ATTACHES.get();
        if (computer != null) {
            computer.shutdown();
        }
        long detachDeadline = System.currentTimeMillis() + 30_000L;
        while (ProbePeripheral.DETACHES.get() < attachesBefore && System.currentTimeMillis() < detachDeadline) {
            sleep(100);
        }
        check("shutdown detached the peripheral", ProbePeripheral.DETACHES.get() >= attachesBefore);

        return new int[] { failures, checks };
    }

    // ---------------------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------------------

    private static IPeripheral byType(Map<String, IPeripheral> peripherals, String type) {
        for (IPeripheral peripheral : peripherals.values()) {
            if (peripheral != null && type.equals(peripheral.getType())) {
                return peripheral;
            }
        }
        return null;
    }

    private static String nameOf(Map<String, IPeripheral> peripherals, IPeripheral wanted) {
        for (Map.Entry<String, IPeripheral> entry : peripherals.entrySet()) {
            if (entry.getValue() == wanted) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static boolean isSide(String name) {
        if (name == null) {
            return false;
        }
        for (String side : SIDES) {
            if (side.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
        }
    }

    private static void check(String name, boolean ok) {
        checks++;
        if (ok) {
            System.out.println(PASS + name);
        } else {
            failures++;
            System.out.println(FAIL + name);
        }
    }
}
