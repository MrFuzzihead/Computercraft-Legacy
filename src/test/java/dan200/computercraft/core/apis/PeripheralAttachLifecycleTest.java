package dan200.computercraft.core.apis;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.core.computer.Computer;
import dan200.computercraft.core.computer.ComputerThread;
import dan200.computercraft.core.computer.IComputerEnvironment;
import dan200.computercraft.core.computer.ITask;
import dan200.computercraft.core.filesystem.FileSystem;
import dan200.computercraft.core.terminal.Terminal;

/**
 * The attach/detach lifecycle of {@link PeripheralAPI}.
 *
 * <p>
 * Peripheral attach work is handed to {@link ComputerThread} because it must not run on the server thread, so the
 * lifecycle is asynchronous and has to converge: the wrapper a side is attached to must always end up matching the
 * peripheral the side should have, no matter how many changes arrived in between and no matter whether the computer
 * was running when they did.
 * </p>
 *
 * <p>
 * The previous implementation queued a detach task capturing the old wrapper and then an attach task capturing the new
 * one, both keyed to the shared default lane. Two consequences are pinned here:
 * </p>
 *
 * <ul>
 * <li>a superseded detach could run after its replacement had attached, because the wrapper was captured at enqueue
 * time rather than reconciled when the task ran;</li>
 * <li>every change cost two queue entries on a lane shared with every other computer, so a server with several
 * computers on one wired network could overflow the lane's 256-entry queue and drop peripheral work &mdash; a
 * computer would then never see a peripheral that is physically attached. Changes are now coalesced into one
 * reconciliation per computer and keyed to that computer's own lane.</li>
 * </ul>
 */
class PeripheralAttachLifecycleTest {

    /** A peripheral that records attach/detach counts and signals when it has been attached or detached. */
    static final class RecordingPeripheral implements IPeripheral {

        private final String m_type;
        private final AtomicInteger m_attaches = new AtomicInteger();
        private final AtomicInteger m_detaches = new AtomicInteger();
        private volatile CountDownLatch m_attachLatch = new CountDownLatch(0);
        private volatile CountDownLatch m_detachLatch = new CountDownLatch(0);

        RecordingPeripheral(String type) {
            m_type = type;
        }

        void expectAttach() {
            m_attachLatch = new CountDownLatch(1);
        }

        void expectDetach() {
            m_detachLatch = new CountDownLatch(1);
        }

        void awaitAttach() {
            await(m_attachLatch, m_type + " was never attached");
        }

        void awaitDetach() {
            await(m_detachLatch, m_type + " was never detached");
        }

        int attaches() {
            return m_attaches.get();
        }

        int detaches() {
            return m_detaches.get();
        }

        @Override
        public String getType() {
            return m_type;
        }

        @Override
        public String[] getMethodNames() {
            return new String[] { "run" };
        }

        @Override
        public Object[] callMethod(IComputerAccess computer, ILuaContext context, int method, Object[] arguments) {
            return null;
        }

        @Override
        public void attach(IComputerAccess computer) {
            m_attaches.incrementAndGet();
            m_attachLatch.countDown();
        }

        @Override
        public void detach(IComputerAccess computer) {
            m_detaches.incrementAndGet();
            m_detachLatch.countDown();
        }

        @Override
        public boolean equals(IPeripheral other) {
            return this == other;
        }
    }

    /** Minimal environment; only the computer, the event log and the change listener carry state. */
    static final class TestEnvironment implements IAPIEnvironment {

        private final Computer m_computer;
        private final List<String> m_events = Collections.synchronizedList(new ArrayList<String>());
        private IPeripheralChangeListener m_listener;

        TestEnvironment(Computer computer) {
            m_computer = computer;
        }

        List<String> events() {
            return m_events;
        }

        IPeripheralChangeListener listener() {
            return m_listener;
        }

        @Override
        public Computer getComputer() {
            return m_computer;
        }

        @Override
        public int getComputerID() {
            return 7;
        }

        @Override
        public IComputerEnvironment getComputerEnvironment() {
            return null;
        }

        @Override
        public Terminal getTerminal() {
            return null;
        }

        @Override
        public FileSystem getFileSystem() {
            return null;
        }

        @Override
        public void shutdown() {}

        @Override
        public void reboot() {}

        @Override
        public void queueEvent(String event, Object[] args) {
            m_events.add(event);
        }

        @Override
        public void setOutput(int side, int output) {}

        @Override
        public int getOutput(int side) {
            return 0;
        }

        @Override
        public int getInput(int side) {
            return 0;
        }

        @Override
        public void setBundledOutput(int side, int output) {}

        @Override
        public int getBundledOutput(int side) {
            return 0;
        }

        @Override
        public int getBundledInput(int side) {
            return 0;
        }

        @Override
        public void setPeripheralChangeListener(IPeripheralChangeListener listener) {
            m_listener = listener;
        }

        @Override
        public IPeripheral getPeripheral(int side) {
            return null;
        }

        @Override
        public String getLabel() {
            return null;
        }

        @Override
        public void setLabel(String label) {}
    }

    /** "left", from {@link Computer#s_sideNames}. */
    private static final int LEFT = 5;

    /** {@code Computer} only supplies the task-lane key, so a mock is enough and avoids booting a real computer. */
    private Computer owner;

    @BeforeEach
    void setUp() {
        owner = mock(Computer.class);
        ComputerThread.start();
    }

    @AfterEach
    void tearDown() {
        ComputerThread.stop();
    }

    @Test
    void aPeripheralReportedBeforeStartupIsAttachedByStartup() {
        TestEnvironment environment = new TestEnvironment(owner);
        PeripheralAPI api = new PeripheralAPI(environment);
        RecordingPeripheral peripheral = new RecordingPeripheral("monitor");
        peripheral.expectAttach();

        environment.listener()
            .onPeripheralChanged(LEFT, peripheral);
        assertEquals(0, peripheral.attaches(), "nothing may attach before the computer starts");

        api.startup();
        peripheral.awaitAttach();
        drainLane();
        assertEquals(1, peripheral.attaches(), "startup attaches the peripherals already known, exactly once");
    }

    @Test
    void aBurstOfChangesCoalescesIntoOneAttachOfTheFinalPeripheral() {
        TestEnvironment environment = new TestEnvironment(owner);
        PeripheralAPI api = new PeripheralAPI(environment);
        api.startup();
        drainLane();

        RecordingPeripheral first = new RecordingPeripheral("monitor");
        RecordingPeripheral last = new RecordingPeripheral("inventory");
        last.expectAttach();

        // Hold the computer's lane so every change below arrives before any reconciliation can run. That is the
        // situation the coalescing exists for: a modem re-scanning a network, or a turtle moving, produces a burst of
        // changes in one tick.
        CountDownLatch release = new CountDownLatch(1);
        assertTrue(ComputerThread.queueTask(new ITask() {

            @Override
            public Computer getOwner() {
                return owner;
            }

            @Override
            public void execute() {
                await(release, "the lane gate was never released");
            }
        }, owner));

        for (int i = 0; i < 20; i++) {
            environment.listener()
                .onPeripheralChanged(LEFT, first);
            environment.listener()
                .onPeripheralChanged(LEFT, last);
        }

        release.countDown();
        last.awaitAttach();
        drainLane();

        assertEquals(0, first.attaches(), "a superseded peripheral must never be attached");
        assertEquals(1, last.attaches(), "the final peripheral is attached exactly once");
        assertEquals(0, last.detaches(), "and is not detached again afterwards");
    }

    @Test
    void replacingAnAttachedPeripheralDetachesItExactlyOnce() {
        TestEnvironment environment = new TestEnvironment(owner);
        PeripheralAPI api = new PeripheralAPI(environment);
        api.startup();

        RecordingPeripheral first = new RecordingPeripheral("monitor");
        RecordingPeripheral second = new RecordingPeripheral("inventory");
        first.expectAttach();
        second.expectAttach();

        environment.listener()
            .onPeripheralChanged(LEFT, first);
        first.awaitAttach();

        environment.listener()
            .onPeripheralChanged(LEFT, second);
        second.awaitAttach();
        drainLane();

        assertEquals(1, first.attaches(), "the first peripheral attaches once");
        assertEquals(1, first.detaches(), "and is detached once when replaced");
        assertEquals(1, second.attaches(), "the replacement attaches once");
        assertEquals(0, second.detaches(), "and is not detached by the superseded detach");
    }

    @Test
    void removalDetachesAndLeavesTheSideEmpty() throws Exception {
        TestEnvironment environment = new TestEnvironment(owner);
        PeripheralAPI api = new PeripheralAPI(environment);
        api.startup();

        RecordingPeripheral peripheral = new RecordingPeripheral("monitor");
        peripheral.expectAttach();
        environment.listener()
            .onPeripheralChanged(LEFT, peripheral);
        peripheral.awaitAttach();
        assertArrayEquals(new Object[] { true }, api.callMethod(null, 0, new Object[] { "left" }));

        peripheral.expectDetach();
        environment.listener()
            .onPeripheralChanged(LEFT, null);
        peripheral.awaitDetach();
        drainLane();

        assertEquals(1, peripheral.detaches(), "removal detaches exactly once");
        assertArrayEquals(
            new Object[] { false },
            api.callMethod(null, 0, new Object[] { "left" }),
            "the side reports no peripheral after removal");
    }

    @Test
    void shutdownDetachesWhatIsAttachedAndTheNextStartupReattaches() {
        TestEnvironment environment = new TestEnvironment(owner);
        PeripheralAPI api = new PeripheralAPI(environment);
        api.startup();

        RecordingPeripheral peripheral = new RecordingPeripheral("monitor");
        peripheral.expectAttach();
        environment.listener()
            .onPeripheralChanged(LEFT, peripheral);
        peripheral.awaitAttach();

        api.shutdown();
        assertEquals(1, peripheral.detaches(), "shutdown detaches the attached wrapper");

        peripheral.expectAttach();
        api.startup();
        peripheral.awaitAttach();
        assertEquals(2, peripheral.attaches(), "shutdown must forget the attached wrapper, so startup reattaches");
    }

    @Test
    void aChangeWhileStoppedIsAttachedOnTheNextStartup() {
        TestEnvironment environment = new TestEnvironment(owner);
        PeripheralAPI api = new PeripheralAPI(environment);
        api.startup();
        api.shutdown();
        drainLane();

        RecordingPeripheral peripheral = new RecordingPeripheral("monitor");
        environment.listener()
            .onPeripheralChanged(LEFT, peripheral);
        drainLane();
        assertEquals(0, peripheral.attaches(), "a stopped computer must not attach peripherals");

        peripheral.expectAttach();
        api.startup();
        peripheral.awaitAttach();
        assertEquals(1, peripheral.attaches(), "the next startup picks it up");
    }

    @Test
    void eventsAreQueuedInWorldOrder() {
        TestEnvironment environment = new TestEnvironment(owner);
        new PeripheralAPI(environment);

        environment.listener()
            .onPeripheralChanged(LEFT, new RecordingPeripheral("monitor"));
        environment.listener()
            .onPeripheralChanged(LEFT, new RecordingPeripheral("inventory"));
        environment.listener()
            .onPeripheralChanged(LEFT, null);

        assertEquals(
            Arrays.asList("peripheral", "peripheral_detach", "peripheral", "peripheral_detach"),
            environment.events(),
            "each change queues its own events, synchronously, in the order the world changed");
    }

    @Test
    void theReportedPeripheralIsVisibleBeforeItsAttachRuns() throws Exception {
        TestEnvironment environment = new TestEnvironment(owner);
        PeripheralAPI api = new PeripheralAPI(environment);

        environment.listener()
            .onPeripheralChanged(LEFT, new RecordingPeripheral("monitor"));

        // peripheral.isPresent/getType answer from the reported state, not from the attach task, so a program sees the
        // peripheral before its attach callbacks have run. That is the pre-existing contract; coalescing the work must
        // not change it.
        assertArrayEquals(new Object[] { true }, api.callMethod(null, 0, new Object[] { "left" }));
        assertArrayEquals(new Object[] { "monitor" }, api.callMethod(null, 1, new Object[] { "left" }));

        drainLane();
        assertArrayEquals(
            new Object[] { "monitor" },
            api.callMethod(null, 1, new Object[] { "left" }),
            "and it is still reported after the attach ran");
    }

    @Test
    void peripheralWorkDoesNotQueueBehindTheSharedDefaultLane() throws Exception {
        // Peripheral churn used to be queued with a null owner, which means the shared default lane. One worker
        // services a lane at a time, so a slow attach on one computer blocked peripheral work for every computer, and
        // 256 queued changes dropped the rest. Hold the default lane and check a computer's own work still runs.
        TestEnvironment environment = new TestEnvironment(owner);
        PeripheralAPI api = new PeripheralAPI(environment);
        api.startup();
        drainLane();

        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        assertTrue(ComputerThread.queueTask(new ITask() {

            @Override
            public Computer getOwner() {
                return null;
            }

            @Override
            public void execute() {
                blocked.countDown();
                await(release, "the default-lane blocker was never released");
            }
        }, null));
        assertTrue(blocked.await(10, TimeUnit.SECONDS), "the default-lane blocker must start");

        try {
            RecordingPeripheral peripheral = new RecordingPeripheral("monitor");
            peripheral.expectAttach();
            environment.listener()
                .onPeripheralChanged(LEFT, peripheral);
            peripheral.awaitAttach();
        } finally {
            release.countDown();
        }
    }

    /**
     * Waits for the owner's lane to run out of work.
     *
     * <p>
     * A task queued on the same lane cannot start before the tasks already queued there have finished, because a lane
     * is serviced by one worker at a time. Queueing a sentinel after them and waiting for it is therefore a real
     * barrier, unlike sleeping.
     * </p>
     */
    private void drainLane() {
        CountDownLatch done = new CountDownLatch(1);
        assertTrue(ComputerThread.queueTask(new ITask() {

            @Override
            public Computer getOwner() {
                return owner;
            }

            @Override
            public void execute() {
                done.countDown();
            }
        }, owner), "the sentinel task must be accepted");
        await(done, "the lane never drained");
    }

    private static void await(CountDownLatch latch, String message) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) fail(message);
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
            fail(e);
        }
    }
}
