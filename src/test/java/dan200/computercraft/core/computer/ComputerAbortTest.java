package dan200.computercraft.core.computer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dan200.computercraft.api.filesystem.IWritableMount;
import dan200.computercraft.core.lua.ILuaMachine;
import dan200.computercraft.core.terminal.Terminal;

/**
 * {@link Computer#abort(boolean)} must deliver to the Lua machine whenever there is one.
 *
 * <p>
 * It used to require the computer's lifecycle state to be {@code Running}. The watchdog escalates on any task that
 * overruns, and a computer can overrun while {@code Starting} (a pathological {@code initLua}, a BIOS that takes too
 * long to compile) or {@code Stopping} (a {@code shutdown()} blocked on a peripheral, a machine that will not unload).
 * In both of those states the abort was a silent no-op, so the ladder could not stop the very tasks it was escalating
 * on &mdash; the interrupt was all that was left, and it cannot stop a blocked monitor or a chunk load.
 * </p>
 */
class ComputerAbortTest {

    private Computer computer;
    private ILuaMachine machine;

    @BeforeEach
    void setUp() throws Exception {
        IComputerEnvironment environment = mock(IComputerEnvironment.class);
        when(environment.createSaveDirMount(anyString(), org.mockito.ArgumentMatchers.anyLong()))
            .thenReturn(mock(IWritableMount.class));
        when(environment.getHostString()).thenReturn("ComputerCraft abort test");
        computer = new Computer(environment, new Terminal(51, 19), 1);
        machine = mock(ILuaMachine.class);
        injectMachine(computer, machine);
    }

    @AfterEach
    void tearDown() {
        computer.unload();
        ComputerThread.stop();
    }

    private static void injectMachine(Computer computer, ILuaMachine machine) throws Exception {
        Field field = Computer.class.getDeclaredField("m_machine");
        field.setAccessible(true);
        field.set(computer, machine);
    }

    @Test
    void aHardAbortReachesTheMachineOfAComputerThatIsNotRunning() {
        // Freshly constructed computers are Off, which is exactly the state a shutdown task is in when it blocks on
        // a peripheral: m_machine is still live, so the abort must be delivered.
        computer.abort(true);
        verify(machine).hardAbort(anyString());
    }

    @Test
    void aSoftAbortReachesTheMachineOfAComputerThatIsNotRunning() {
        computer.abort(false);
        verify(machine).softAbort(anyString());
    }

    @Test
    void anAbortWithNoMachineIsIgnored() throws Exception {
        injectMachine(computer, null);
        assertDoesNotThrow(() -> computer.abort(true));
        assertDoesNotThrow(() -> computer.abort(false));
        verifyNoInteractions(machine);
    }

    @Test
    void theAbortMessageIsTheTimeoutMessage() {
        computer.abort(true);
        verify(machine).hardAbort("Too long without yielding");
    }
}
