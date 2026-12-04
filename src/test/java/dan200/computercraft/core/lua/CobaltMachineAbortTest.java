package dan200.computercraft.core.lua;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.squiddev.cobalt.Constants;
import org.squiddev.cobalt.function.LibFunction;

import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.core.apis.ILuaAPI;
import dan200.computercraft.core.lua.lib.cobalt.CobaltMachine;

/**
 * The timeout abort ladder, tested against a real {@link CobaltMachine} running real Lua.
 *
 * <p>
 * {@code ComputerThread}'s watchdog is unit-tested separately with a stubbed owner, which meant the abort path was
 * never exercised against the Lua runtime itself. These tests close that gap: they run the programs the timeout
 * exists for &mdash; {@code while true do end}, a printing loop, and a loop that wraps the body in {@code pcall}
 * &mdash;
 * and assert the machine actually stops.
 * </p>
 *
 * <p>
 * They also pin down the behaviour that was reported as a bug but is not one: with {@code timeoutError=false} the
 * <em>soft</em> abort is deliberately silent (that is what the option means &mdash; it only suppresses the
 * {@code "Too long without yielding"} message), while a <em>hard</em> abort is unconditional and cannot be caught by
 * Lua. The Cobalt 0.9.9 port hardened exactly that: the old machine threw a {@code LuaError}, which {@code pcall} could
 * swallow; {@link CobaltMachine} now throws an {@code Error}.
 * </p>
 */
class CobaltMachineAbortTest {

    private boolean savedTimeoutError;

    @AfterEach
    void restoreConfig() {
        ComputerCraft.timeoutError = savedTimeoutError;
    }

    private void useTimeoutError(boolean value) {
        savedTimeoutError = ComputerCraft.timeoutError;
        ComputerCraft.timeoutError = value;
    }

    /** Runs {@link CobaltMachine#handleEvent} on its own thread so the test thread is free to abort it. */
    private static final class Runner {

        private final AtomicReference<Throwable> m_failure = new AtomicReference<>();
        private final Thread m_thread;

        Runner(final CobaltMachine machine) {
            m_thread = new Thread(() -> {
                try {
                    machine.handleEvent(null, null);
                } catch (Throwable t) {
                    m_failure.set(t);
                }
            }, "cobalt-abort-test-runner");
            m_thread.setDaemon(true);
            m_thread.start();
        }

        void join() {
            try {
                m_thread.join(TimeUnit.SECONDS.toMillis(10));
            } catch (InterruptedException e) {
                Thread.currentThread()
                    .interrupt();
                fail(e);
            }
            if (m_thread.isAlive()) {
                m_thread.interrupt();
                fail("the Lua machine was still running after a hard abort");
            }
            if (m_failure.get() != null) {
                throw new AssertionError("the Lua machine threw while handling the abort", m_failure.get());
            }
        }
    }

    /**
     * An API whose {@code mark()} counts down a latch and returns, so a test can tell that Lua has actually reached
     * the loop body before it asks for an abort. Without it, a test can only race the machine's first instruction,
     * which would pass even if the interrupt were never checked inside a loop.
     */
    private static final class LoopProbe implements ILuaAPI {

        private final CountDownLatch m_entered = new CountDownLatch(1);

        void awaitEntered() {
            try {
                if (!m_entered.await(10, TimeUnit.SECONDS)) {
                    fail("the Lua program never reached the loop body");
                }
            } catch (InterruptedException e) {
                Thread.currentThread()
                    .interrupt();
                fail(e);
            }
        }

        @Override
        public String[] getNames() {
            return new String[] { "probe" };
        }

        @Override
        public String[] getMethodNames() {
            return new String[] { "mark" };
        }

        @Override
        public Object[] callMethod(ILuaContext context, int method, Object[] arguments) {
            m_entered.countDown();
            return null;
        }

        @Override
        public void startup() {}

        @Override
        public void advance(double dt) {}

        @Override
        public void shutdown() {}
    }

    /** Blocks in its one method until the test releases it, then returns normally. */
    private static final class GatedAPI implements ILuaAPI {

        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public String[] getNames() {
            return new String[] { "gate" };
        }

        @Override
        public String[] getMethodNames() {
            return new String[] { "wait" };
        }

        @Override
        public Object[] callMethod(ILuaContext context, int method, Object[] arguments)
            throws LuaException, InterruptedException {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread()
                    .interrupt();
            }
            return null;
        }

        @Override
        public void startup() {}

        @Override
        public void advance(double dt) {}

        @Override
        public void shutdown() {}
    }

    private static CobaltMachine machine(String lua) {
        CobaltMachine machine = LuaTestMachine.create();
        machine.loadBios(new ByteArrayInputStream(lua.getBytes(StandardCharsets.UTF_8)));
        return machine;
    }

    /** Replaces the (nonexistent) {@code print} global with a Java function that does nothing. */
    private static void installQuietPrint(CobaltMachine machine) {
        machine.getLuaState()
            .globals()
            .rawset("print", LibFunction.createV((luaState, args) -> Constants.NONE));
    }

    private CobaltMachine machineWithProbe(String loopBody, LoopProbe probe) {
        CobaltMachine machine = machine("while true do probe.mark() " + loopBody + " end");
        machine.addAPI(probe);
        return machine;
    }

    // -------------------------------------------------------------------------
    // The programs the timeout exists for
    // -------------------------------------------------------------------------

    @Test
    void hardAbortStopsAnEmptyInfiniteLoop() {
        useTimeoutError(false);
        LoopProbe probe = new LoopProbe();
        CobaltMachine machine = machineWithProbe("", probe);

        Runner runner = new Runner(machine);
        probe.awaitEntered();
        machine.hardAbort("Too long without yielding");
        runner.join();

        assertTrue(machine.isFinished(), "the machine must be finished once the hard abort unwinds it");
    }

    @Test
    void hardAbortStopsAPrintingLoop() {
        useTimeoutError(false);
        LoopProbe probe = new LoopProbe();
        CobaltMachine machine = machineWithProbe("print('Hi!')", probe);
        installQuietPrint(machine);

        Runner runner = new Runner(machine);
        probe.awaitEntered();
        machine.hardAbort("Too long without yielding");
        runner.join();

        assertTrue(machine.isFinished(), "a printing loop must be stopped just like an empty one");
    }

    @Test
    void hardAbortCannotBeCaughtByPcall() {
        useTimeoutError(false);
        LoopProbe probe = new LoopProbe();
        CobaltMachine machine = machine("while true do pcall(function() while true do probe.mark() end end) end");
        machine.addAPI(probe);

        Runner runner = new Runner(machine);
        probe.awaitEntered();
        machine.hardAbort("Too long without yielding");
        runner.join();

        assertTrue(machine.isFinished(), "a pcall loop must not be able to swallow the hard abort");
    }

    @Test
    void hardAbortStopsANativeStringSearchLoop() {
        // string.find is C code, not the interpreter loop; Cobalt checks for interrupts inside the matcher as well
        // (handleInterruptWithoutYield), and this asserts that path is reached.
        useTimeoutError(false);
        LoopProbe probe = new LoopProbe();
        CobaltMachine machine = machineWithProbe("local s = string.rep('a', 200) string.find(s, 'a-')", probe);

        Runner runner = new Runner(machine);
        probe.awaitEntered();
        machine.hardAbort("Too long without yielding");
        runner.join();

        assertTrue(machine.isFinished(), "a native string-matching loop must be interrupted too");
    }

    // -------------------------------------------------------------------------
    // Soft abort semantics
    // -------------------------------------------------------------------------

    @Test
    void aSoftAbortIsSilentWhenTimeoutErrorIsDisabled() throws Exception {
        useTimeoutError(false);
        LoopProbe probe = new LoopProbe();
        CobaltMachine machine = machineWithProbe("", probe);

        Runner runner = new Runner(machine);
        probe.awaitEntered();
        machine.softAbort("Too long without yielding");
        Thread.sleep(200);

        assertFalse(machine.isFinished(), "with timeoutError=false the soft abort must not show an error");

        machine.hardAbort("Too long without yielding");
        runner.join();
        assertTrue(machine.isFinished());
    }

    @Test
    void aSoftAbortRaisesWhenTimeoutErrorIsEnabled() {
        useTimeoutError(true);
        LoopProbe probe = new LoopProbe();
        CobaltMachine machine = machineWithProbe("", probe);

        Runner runner = new Runner(machine);
        probe.awaitEntered();
        machine.softAbort("Too long without yielding");
        runner.join();

        assertTrue(
            machine.isFinished(),
            "with timeoutError=true the soft abort is a Lua error that unwinds to the top of the chunk");
    }

    @Test
    void aSoftAbortCanBeCaughtByPcallWhenTimeoutErrorIsEnabled() throws Exception {
        // Documented behaviour, not a bug: the soft abort is an ordinary Lua error. Only the hard abort is terminal.
        //
        // This is also the regression test for a hard abort being swallowed. The soft aborts below leave the
        // soft-abort flag set (the interrupt handler only marks it delivered; runThread clears it), so every API call
        // the program makes afterwards runs the soft-abort check. When that check also cleared the hard-abort flag, a
        // hard abort landing while the loop was in a Java API call became a catchable LuaError, pcall continued, and
        // the ladder -- already past its hard-abort step -- never tried again. Restoring `hardAbort = null` there
        // makes this test time out instead of finishing.
        useTimeoutError(true);
        LoopProbe probe = new LoopProbe();
        CobaltMachine machine = machine("while true do pcall(function() while true do probe.mark() end end) end");
        machine.addAPI(probe);

        Runner runner = new Runner(machine);
        probe.awaitEntered();
        machine.softAbort("Too long without yielding");
        Thread.sleep(200);
        assertFalse(machine.isFinished(), "a pcall'd soft abort lets the program continue");

        machine.hardAbort("Too long without yielding");
        runner.join();
    }

    // -------------------------------------------------------------------------
    // The regression: a hard abort must not be downgraded by a Java API call
    // -------------------------------------------------------------------------

    @Test
    void aHardAbortArrivingInsideAJavaCallStillTerminatesTheMachine() throws Exception {
        useTimeoutError(true);
        CobaltMachine machine = machine("while true do pcall(gate.wait) end");
        GatedAPI api = new GatedAPI();
        machine.addAPI(api);

        Runner runner = new Runner(machine);
        assertTrue(api.entered.await(10, TimeUnit.SECONDS), "Lua never entered the Java API call");

        // The watchdog fires the hard abort while the machine is inside the Java call, and the program has wrapped the
        // call in pcall. The abort must be delivered by the interrupt check, not turned into a Lua error the pcall can
        // absorb.
        machine.hardAbort("Too long without yielding");
        api.release.countDown();

        runner.join();
        assertTrue(machine.isFinished(), "the hard abort must win over a pcall around a Java API call");
    }

    @Test
    void aHardAbortStopsAProgramWhenTheJavaCallOutlivesIt() throws Exception {
        // The other half of the same scenario: the API call does not return promptly, so only the interrupt flag can
        // unwind the machine once it does.
        useTimeoutError(false);
        CobaltMachine machine = machine("while true do pcall(gate.wait) end");
        GatedAPI api = new GatedAPI();
        machine.addAPI(api);

        Runner runner = new Runner(machine);
        assertTrue(api.entered.await(10, TimeUnit.SECONDS), "Lua never entered the Java API call");

        machine.hardAbort("Too long without yielding");
        Thread.sleep(100);
        api.release.countDown();

        runner.join();
        assertTrue(machine.isFinished(), "the machine must stop even when the Java call outlives the abort");
    }
}
