package dan200.computercraft.shared.computer.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import net.minecraft.world.World;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dan200.computercraft.core.computer.ComputerThread;

/** Q7: real timeout accounting, with only network broadcasts stubbed out. */
class ServerComputerRegistryUpdateTest {

    private final ServerComputerRegistry registry = new ServerComputerRegistry();

    @AfterEach
    void cleanup() {
        registry.reset();
        ComputerThread.stop();
    }

    private static World world(boolean loaded) {
        World world = mock(World.class);
        when(world.blockExists(anyInt(), anyInt(), anyInt())).thenReturn(loaded);
        return world;
    }

    private ServerComputer register(World world, boolean positioned) {
        ServerComputer computer = spy(new ServerComputer(world, 1, null, 100, ComputerFamily.Normal, 51, 19));
        if (positioned) computer.setPosition(0, 64, 0);
        doNothing().when(computer)
            .broadcastState();
        doNothing().when(computer)
            .broadcastDelete();
        registry.add(100, computer);
        clearInvocations(computer);
        return computer;
    }

    @Test
    void unloadedChunkSkipsUpdatesAndBroadcastsButStillTimesOut() {
        ServerComputer computer = register(world(false), true);
        computer.getTerminal()
            .write("changed");
        for (int i = 0; i < 101; i++) registry.update();
        assertTrue(registry.contains(100));
        assertTrue(computer.hasTimedOut());
        verify(computer, never()).keepAlive();
        verify(computer, never()).update();
        verify(computer, never()).broadcastState();
        registry.update();
        assertFalse(registry.contains(100));
        verify(computer).unload();
        verify(computer).broadcastDelete();
        registry.update();
        verify(computer, times(1)).unload();
    }

    @Test
    void loadedChunkRemainsAliveAndBroadcastsChanges() {
        ServerComputer computer = register(world(true), true);
        computer.getTerminal()
            .write("changed");
        registry.update();
        verify(computer).broadcastState();
        for (int i = 1; i < 110; i++) registry.update();
        verify(computer, times(110)).update();
        verify(computer, times(110)).keepAlive();
        assertFalse(computer.hasTimedOut());
        assertTrue(registry.contains(100));
    }

    @Test
    void pocketWithWorldButNoPositionUsesOwnerKeepAlive() {
        World world = world(false);
        ServerComputer computer = register(world, false);
        for (int i = 0; i < 110; i++) {
            computer.keepAlive(); // ItemPocketComputer's owner-driven ping.
            registry.update();
        }
        verify(computer, times(110)).update();
        verify(computer, times(110)).keepAlive();
        verify(world, never()).blockExists(anyInt(), anyInt(), anyInt());
        assertTrue(registry.contains(100));
    }

    @Test
    void unpositionedComputerWithoutWorldStillTicksAndExpiresWithoutPings() {
        ServerComputer computer = register(null, false);
        for (int i = 0; i < 102; i++) registry.update();
        verify(computer, times(101)).update();
        verify(computer, never()).keepAlive();
        verify(computer).unload();
        assertFalse(registry.contains(100));
    }

    @Test
    void positionedComputerWithoutWorldAgesWithoutUpdating() {
        ServerComputer computer = register(null, true);
        for (int i = 0; i < 102; i++) registry.update();
        verify(computer, never()).update();
        verify(computer).unload();
        assertFalse(registry.contains(100));
    }

    @Test
    void getComputersIsASnapshotNotALiveView() {
        // A wired modem attach on a Computer Worker thread can call createServerComputer() and register a computer
        // while the server thread is walking the registry. Iterating the live values() view made that a
        // ConcurrentModificationException; a snapshot is what update() relies on, so it is asserted directly.
        ServerComputer first = mock(ServerComputer.class);
        registry.add(100, first);

        java.util.Collection<ServerComputer> snapshot = registry.getComputers();
        assertEquals(1, snapshot.size());

        registry.add(101, mock(ServerComputer.class));
        assertEquals(1, snapshot.size(), "the collection handed out must not change when the registry does");
        assertEquals(
            2,
            registry.getComputers()
                .size());
    }

    @Test
    void updateToleratesConcurrentRegistrationAndRemoval() throws Exception {
        // The registry is written from Computer Worker threads (peripheral resolution calls createServerComputer) and
        // read from the server thread. This is the shape of the crash: update() iterating while another thread mutated.
        java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CountDownLatch stop = new java.util.concurrent.CountDownLatch(1);

        Thread writer = new Thread(() -> {
            try {
                int id = 1000;
                while (stop.getCount() > 0) {
                    registry.add(id, mock(ServerComputer.class));
                    registry.remove(id);
                    id++;
                }
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            }
        }, "registry-writer");
        writer.setDaemon(true);
        writer.start();

        try {
            for (int i = 0; i < 2000; i++) {
                registry.update();
            }
        } catch (Throwable t) {
            failure.compareAndSet(null, t);
        } finally {
            stop.countDown();
            writer.join(10000);
        }

        if (failure.get() != null) {
            throw new AssertionError("the registry must tolerate concurrent registration", failure.get());
        }
    }

    @Test
    void allocatingInstanceIdsIsAtomicAcrossThreads() throws Exception {
        int threads = 4;
        int perThread = 250;
        java.util.Set<Integer> ids = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
        java.util.List<Thread> workers = new java.util.ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Thread worker = new Thread(() -> {
                for (int j = 0; j < perThread; j++) {
                    ids.add(registry.getUnusedInstanceID());
                }
            }, "id-allocator-" + i);
            workers.add(worker);
            worker.start();
        }
        for (Thread worker : workers) worker.join(10000);

        assertEquals(threads * perThread, ids.size(), "no two callers may be handed the same instance id");
    }

    @Test
    void reloadedChunkResumesBeforeTimeoutRemoval() {
        World world = world(false);
        ServerComputer computer = register(world, true);
        computer.getTerminal()
            .write("pending");
        for (int i = 0; i < 101; i++) registry.update();
        verify(computer, never()).update();
        when(world.blockExists(0, 64, 0)).thenReturn(true);
        registry.update();
        verify(computer).update();
        verify(computer).broadcastState();
        verify(computer, never()).unload();
        assertFalse(computer.hasTimedOut());
        assertTrue(registry.contains(100));
    }
}
