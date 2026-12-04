package dan200.computercraft.shared.proxy;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dan200.computercraft.api.lua.ILuaTask;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.core.lua.lib.DelayedTasks;

/**
 * The server tick must pump the delayed-task queue.
 *
 * <p>
 * {@code DelayedTasks} covers {@code ILuaEnvironment.issueTask}/{@code executeTask}: {@code issueTask} appends, but
 * only {@code update()} counts a task's delay down and fires {@code cctweaks_task}. Nothing called {@code update()} in
 * production &mdash; {@code docs/CODEBASE_ANALYSIS.md} (Q8) recorded it as having no callers &mdash; so every add-on
 * waiting on a task id hung until the computer was rebooted. This test drives the real server pump
 * ({@link ComputerCraftProxyCommon#tickServer()}) rather than {@code update()} directly, because "the queue works"
 * and "the queue is pumped" are different regressions.
 * </p>
 */
class ServerTickPumpTest {

    private IComputerAccess access;

    @BeforeEach
    void setUp() {
        DelayedTasks.reset();
        access = mock(IComputerAccess.class);
    }

    @AfterEach
    void tearDown() {
        DelayedTasks.reset();
    }

    private static ILuaTask task(Object result) throws Exception {
        ILuaTask mock = mock(ILuaTask.class);
        when(mock.execute()).thenReturn(result == null ? null : new Object[] { result });
        return mock;
    }

    private List<Object[]> events() {
        ArgumentCaptor<Object[]> captor = ArgumentCaptor.forClass(Object[].class);
        verify(access, atLeast(0)).queueEvent(any(String.class), captor.capture());
        return captor.getAllValues();
    }

    @Test
    void theServerTickCompletesAQueuedTask() throws Exception {
        assertTrueOnQueue(DelayedTasks.addTask(access, task("done"), 0, 1));

        ComputerCraftProxyCommon.tickServer();

        List<Object[]> events = events();
        assertEquals(1, events.size(), "the queued task's completion event must be dispatched by the tick");
        assertArrayEquals(new Object[] { 1L, true, "done" }, events.get(0));
    }

    @Test
    void aDelayedTaskSurvivesSeveralTicksAndCompletesOnSchedule() throws Exception {
        assertTrueOnQueue(DelayedTasks.addTask(access, task("later"), 3, 2));

        ComputerCraftProxyCommon.tickServer();
        ComputerCraftProxyCommon.tickServer();
        ComputerCraftProxyCommon.tickServer();
        assertEquals(0, events().size(), "a task with delay 3 must not complete before its delay elapses");

        ComputerCraftProxyCommon.tickServer();
        assertEquals(1, events().size(), "and must complete on the tick its delay reaches zero");
        assertArrayEquals(new Object[] { 2L, true, "later" }, events().get(0));
    }

    @Test
    void tickingDoesNotRunACompletedTaskTwice() throws Exception {
        assertTrueOnQueue(DelayedTasks.addTask(access, task("done"), 0, 3));

        ComputerCraftProxyCommon.tickServer();
        ComputerCraftProxyCommon.tickServer();
        ComputerCraftProxyCommon.tickServer();

        assertEquals(1, events().size(), "a completed task must be removed from the queue on the tick it runs");
    }

    private static void assertTrueOnQueue(boolean queued) {
        assertTrue(queued, "the task must be accepted by the queue");
    }
}
