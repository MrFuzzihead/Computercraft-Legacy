package dan200.computercraft.core.apis;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;

import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.NotAttachedException;

/**
 * A detached {@link IComputerAccess} throws {@link NotAttachedException}, by type.
 *
 * <p>
 * ComputerCraft 1.7.10 threw a bare {@code IllegalStateException} with a message, so an add-on could only tell a
 * detach apart by matching text. CC: Tweaked 1.120 throws {@code NotAttachedException}; this pins that the same is
 * true here, because a peripheral that sits in a {@code finally} block (or an event loop) depends on being able to
 * catch it.
 * </p>
 *
 * <p>
 * The wrapper is built reflectively, the way {@code PeripheralMountTest} does, so the async attach queue is bypassed
 * and the object can be left detached.
 * </p>
 */
class PeripheralAccessNotAttachedTest {

    /**
     * @param attached whether the wrapper claims to be attached
     * @return a computer access for a peripheral that is on side "left"
     */
    private static IComputerAccess access(boolean attached) throws Exception {
        IAPIEnvironment environment = mock(IAPIEnvironment.class);
        when(environment.getFileSystem()).thenReturn(mock(dan200.computercraft.core.filesystem.FileSystem.class));
        PeripheralAPI api = new PeripheralAPI(environment);

        IPeripheral peripheral = mock(IPeripheral.class);
        when(peripheral.getType()).thenReturn("drive");
        when(peripheral.getMethodNames()).thenReturn(new String[0]);

        Class<?> wrapper = Class.forName(PeripheralAPI.class.getName() + "$PeripheralWrapper");
        Constructor<?> constructor = wrapper
            .getDeclaredConstructor(PeripheralAPI.class, IPeripheral.class, String.class);
        constructor.setAccessible(true);
        IComputerAccess access = (IComputerAccess) constructor.newInstance(api, peripheral, "left");

        Field attachedField = wrapper.getDeclaredField("m_attached");
        attachedField.setAccessible(true);
        attachedField.set(access, attached);
        return access;
    }

    @Test
    void aDetachedAccessThrowsNotAttached() throws Exception {
        IComputerAccess access = access(false);

        assertThrows(NotAttachedException.class, access::getAttachmentName);
        assertThrows(NotAttachedException.class, () -> access.queueEvent("tick", new Object[0]));
        assertThrows(NotAttachedException.class, access::getID);
    }

    @Test
    void anAttachedAccessDoesNot() throws Exception {
        IComputerAccess access = access(true);

        // Just proves the harness builds a usable access, so the test above is failing for the right reason.
        org.junit.jupiter.api.Assertions.assertEquals("left", access.getAttachmentName());
    }
}
