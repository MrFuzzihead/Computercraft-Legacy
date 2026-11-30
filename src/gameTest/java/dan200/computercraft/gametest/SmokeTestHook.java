package dan200.computercraft.gametest;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;

/**
 * Development/CI only. When the {@code computercraft.smokeTest} system property is set, the game logs a
 * machine-readable marker once a world exists and then exits with status 0, so CI can boot a real dedicated server
 * (or client) without an operator to type {@code stop}.
 *
 * <p>
 * This lives in the {@code gameTest} source set, not in {@code main}: no dev-only class ships in the mod jar. The
 * property is only set by the {@code -PsmokeTest} Gradle property, and the {@code gameTest} source set is only on the
 * run classpath for {@code -PsmokeTest}/{@code -PgameTest} (see {@code addon.gradle.kts}).
 * </p>
 *
 * <p>
 * The exit is scheduled from {@link WorldEvent.Load} rather than FML load-complete because the world has to be real
 * before a boot is meaningful: exiting earlier races spawn-chunk generation and a broken world would still report
 * success.
 * </p>
 */
public final class SmokeTestHook {

    static final String ENABLE_PROPERTY = "computercraft.smokeTest";
    static final String DELAY_PROPERTY = "computercraft.smokeTest.delay";
    static final String SUCCESS_MARKER = GameTestMod.SMOKE_MARKER;

    private static final CountDownLatch WORLD_LOADED = new CountDownLatch(1);
    private static volatile boolean scheduled;

    private SmokeTestHook() {}

    static boolean isEnabled() {
        return Boolean.getBoolean(ENABLE_PROPERTY);
    }

    /** Registers the world listener. Called once from the game-test mod's {@code preInit}. */
    static void install() {
        MinecraftForge.EVENT_BUS.register(new WorldListener());
    }

    /** Schedules the exit on a daemon thread. Called once the server has started. */
    static void scheduleExit() {
        synchronized (SmokeTestHook.class) {
            if (scheduled) {
                return;
            }
            scheduled = true;
        }

        final long delay = Long.getLong(DELAY_PROPERTY, 2000L);
        Thread thread = new Thread(new Runnable() {

            @Override
            public void run() {
                try {
                    // A missing world fails the CI job through its own timeout rather than silently passing here.
                    WORLD_LOADED.await(10, TimeUnit.MINUTES);
                    Thread.sleep(Math.max(0L, delay));
                } catch (InterruptedException e) {
                    Thread.currentThread()
                        .interrupt();
                    return;
                }

                System.out.println(SUCCESS_MARKER + ": FML load complete, shutting down");
                FMLCommonHandler.instance()
                    .exitJava(0, false);
            }
        }, "ComputerCraft smoke test");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Public because FML dispatches the event through a generated handler class in
     * {@code cpw.mods.fml.common.eventhandler}: a package-private listener throws {@code IllegalAccessError} on the
     * first world load, which is exactly when it is needed.
     */
    public static final class WorldListener {

        public WorldListener() {}

        @SubscribeEvent
        public void onWorldLoad(WorldEvent.Load event) {
            WORLD_LOADED.countDown();
        }
    }
}
