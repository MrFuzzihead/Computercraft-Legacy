package dan200.computercraft.gametest;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartedEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import dan200.computercraft.api.ComputerCraftAPI;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralProvider;

/**
 * Test-only mod: a separate, non-shipped {@code @Mod} that asserts ComputerCraft works against the real game.
 *
 * <p>
 * It lives in the {@code gameTest} source set and is only put on the run classpath by {@code ./gradlew
 * gameTestServer} (or {@code -PgameTest}), so it never reaches the published jar. Run it with:
 * </p>
 *
 * <pre>
 * mkdir -p run/server &amp;&amp; echo "eula=true" &gt; run/server/eula.txt
 * ./gradlew gameTestServer
 * </pre>
 *
 * <p>
 * With {@code -PsmokeTest} the same mod does the opposite of a test: it exits the game once a world exists, so CI can
 * boot a real dedicated server or client and check the log for {@code CC_SMOKE_TEST_OK} (see {@link SmokeTestHook}).
 * </p>
 *
 * <p>
 * The assertions run on the server thread at {@link FMLServerStartedEvent}, where the overworld exists and block
 * mutations are legal without a tick-loop hand-off. Tests that drive a real ComputerCraft computer have to run on a
 * worker thread instead, because a computer boots and services its {@code SynchronousExecutor} tasks from the tick
 * loop; {@link ComputerGameTests} marks those cases.
 * </p>
 */
@Mod(
    modid = GameTestMod.MOD_ID,
    name = "ComputerCraft Game Tests",
    version = "1.0",
    acceptableRemoteVersions = "*",
    dependencies = "required-after:ComputerCraft")
public class GameTestMod {

    public static final String MOD_ID = "computercraftgametest";

    static final String OK_MARKER = "CC_GAMETEST_OK";
    static final String FAIL_MARKER = "CC_GAMETEST_FAILED";
    static final String SMOKE_MARKER = "CC_SMOKE_TEST_OK";
    static final String PREFIX = "[CC-GAMETEST]";

    /**
     * The block the {@link ProbePeripheral} provider claims. A furnace on purpose: it is an {@code IInventory}, so the
     * check proves the provider is consulted ahead of ComputerCraft's generic {@code inventory} module.
     */
    static final Block PROBE_BLOCK = Blocks.furnace;

    /** How long to wait for a real ComputerCraft computer to boot and attach its peripherals. */
    private static final long COMPUTER_TIMEOUT_MILLIS = 90_000L;

    /**
     * The owning {@link cpw.mods.fml.common.ModContainer}, for {@code ForgeChunkManager.requestTicket}. The mod
     * *object* is not enough: Forge resolves a ticket owner through its mod-object list, and passing the wrong kind
     * of object raises {@code RuntimeException: Invalid ticket request}.
     */
    private static Object s_ticketOwner;

    private boolean ran;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        s_ticketOwner = cpw.mods.fml.common.Loader.instance()
            .activeModContainer();
        if (SmokeTestHook.isEnabled()) {
            SmokeTestHook.install();
            return;
        }

        // Registered first on purpose: it throws on every lookup, and the check that follows proves
        // ComputerCraft.getPeripheralAt isolates a failing provider instead of losing the chain.
        ComputerCraftAPI.registerPeripheralProvider(new IPeripheralProvider() {

            @Override
            public IPeripheral getPeripheral(net.minecraft.world.World world, int x, int y, int z, int side) {
                throw new IllegalStateException("cc_gametest: deliberate provider failure");
            }
        });

        ProbePeripheral.registerProvider();

        // TickEvent lives on FML's bus in 1.7.10, not on the Forge bus.
        FMLCommonHandler.instance()
            .bus()
            .register(this);
    }

    /**
     * Keeps the computer test's chunk loaded. Must be the START phase: the world unloads queued chunks inside
     * {@code world.tick()}, so restoring the chunk and its block afterwards would be a tick too late.
     */
    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            ComputerGameTests.keepAlive();
        }
    }

    @Mod.EventHandler
    public void onServerStarted(FMLServerStartedEvent event) {
        if (ran) {
            return;
        }
        ran = true;

        if (SmokeTestHook.isEnabled()) {
            SmokeTestHook.scheduleExit();
            return;
        }

        int failures;
        int checks;
        try {
            // Phase 1: everything that only needs a live world. Runs on the server thread, which is safe because none
            // of it waits for a tick.
            WorldServer overworld = MinecraftServer.getServer()
                .worldServerForDimension(0);
            failures = ServerGameTests.runAll(overworld);
            checks = ServerGameTests.checkCount();
            failures += WiredBridgeGameTests.runAll(overworld);
            checks += WiredBridgeGameTests.checkCount();
            failures += MultipartGameTests.runAll(overworld);
            checks += MultipartGameTests.checkCount();
            if (overworld != null) {
                ComputerGameTests.prepare(overworld);
            }
        } catch (Throwable t) {
            t.printStackTrace();
            System.out.println(FAIL_MARKER + ": " + t);
            exit(1);
            return;
        }

        final int syncFailures = failures;
        final int syncChecks = checks;
        // Phase 2: the computer tests need the tick loop to run, so they wait on a worker thread and the server
        // thread returns to ticking.
        Thread worker = new Thread(new Runnable() {

            @Override
            public void run() {
                int[] result;
                try {
                    result = ComputerGameTests.run(COMPUTER_TIMEOUT_MILLIS);
                } catch (Throwable t) {
                    t.printStackTrace();
                    System.out.println(FAIL_MARKER + ": " + t);
                    exit(1);
                    return;
                }
                int totalFailures = syncFailures + result[0];
                int totalChecks = syncChecks + result[1];
                System.out.println(PREFIX + " " + (totalChecks - totalFailures) + "/" + totalChecks + " checks passed");
                if (totalFailures > 0) {
                    System.out.println(FAIL_MARKER + ": " + totalFailures + " assertion(s) failed, see above");
                    exit(1);
                } else {
                    System.out.println(OK_MARKER);
                    exit(0);
                }
            }
        }, "ComputerCraft game test");
        worker.setDaemon(true);
        worker.start();
    }

    static void exit(int status) {
        FMLCommonHandler.instance()
            .exitJava(status, false);
    }

    /** @return the chunk-ticket owner, or the mod instance if preInit has not run */
    static Object ticketOwner() {
        return s_ticketOwner;
    }
}
