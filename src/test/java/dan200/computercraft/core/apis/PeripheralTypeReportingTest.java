package dan200.computercraft.core.apis;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IMultiTypePeripheral;
import dan200.computercraft.api.peripheral.IPeripheral;

/**
 * {@code peripheral.getType()} returns every type a peripheral reports, through either interface.
 *
 * <p>
 * {@code IMultiTypePeripheral} is this fork's shape; {@code getAdditionalTypes()} is CC: Tweaked 1.120's. A peripheral
 * may implement either, both, or neither, and an add-on ported from 1.120 will implement only the second — so the
 * bridge has to honour both or that add-on becomes undiscoverable by {@code peripheral.find}.
 * </p>
 */
class PeripheralTypeReportingTest {

    /** The side Computer stores at index 4, which is where {@link #apiFor} installs its wrapper. */
    private static final String SIDE = "right";

    /** A peripheral reporting a primary type plus whatever each interface adds. */
    private static final class Typed implements IMultiTypePeripheral {

        private final String m_type;
        private final String[] m_types;
        private final Set<String> m_additional;

        Typed(String type, String[] types, String... additional) {
            this.m_type = type;
            this.m_types = types;
            this.m_additional = new HashSet<>(Arrays.asList(additional));
        }

        @Override
        public String getType() {
            return m_type;
        }

        @Override
        public String[] getTypes() {
            return m_types;
        }

        @Override
        public Set<String> getAdditionalTypes() {
            return m_additional;
        }

        @Override
        public String[] getMethodNames() {
            return new String[0];
        }

        @Override
        public Object[] callMethod(IComputerAccess computer, ILuaContext context, int method, Object[] args) {
            return null;
        }

        @Override
        public void attach(IComputerAccess computer) {}

        @Override
        public void detach(IComputerAccess computer) {}

        @Override
        public boolean equals(IPeripheral other) {
            return other == this;
        }
    }

    /**
     * Installs a peripheral on side {@code left} and returns the API to query.
     *
     * <p>
     * The wrapper is built reflectively, the way {@code PeripheralMountTest} does, so the async attach queue is
     * bypassed.
     * </p>
     */
    private static PeripheralAPI apiFor(IPeripheral peripheral) throws Exception {
        IAPIEnvironment environment = mock(IAPIEnvironment.class);
        when(environment.getFileSystem()).thenReturn(mock(dan200.computercraft.core.filesystem.FileSystem.class));
        PeripheralAPI api = new PeripheralAPI(environment);

        Class<?> wrapper = Class.forName(PeripheralAPI.class.getName() + "$PeripheralWrapper");
        Constructor<?> constructor = wrapper
            .getDeclaredConstructor(PeripheralAPI.class, IPeripheral.class, String.class);
        constructor.setAccessible(true);
        IComputerAccess access = (IComputerAccess) constructor.newInstance(api, peripheral, SIDE);

        Field attached = wrapper.getDeclaredField("m_attached");
        attached.setAccessible(true);
        attached.set(access, true);

        Field peripherals = PeripheralAPI.class.getDeclaredField("m_peripherals");
        peripherals.setAccessible(true);
        ((Object[]) peripherals.get(api))[4] = access;
        return api;
    }

    @Test
    void everyTypeIsReturnedThroughBothInterfaces() throws Exception {
        PeripheralAPI api = apiFor(new Typed("inventory", new String[] { "inventory", "machine" }, "container"));

        Object[] types = api.callMethod(mock(ILuaContext.class), 1, new Object[] { SIDE });

        assertArrayEquals(
            new Object[] { "inventory", "machine", "container" },
            types,
            "both interfaces must contribute, primary first, with additional types sorted");
    }

    @Test
    void aSingleTypePeripheralReturnsOneValue() throws Exception {
        PeripheralAPI api = apiFor(new IPeripheral() {

            @Override
            public String getType() {
                return "drive";
            }

            @Override
            public String[] getMethodNames() {
                return new String[0];
            }

            @Override
            public Object[] callMethod(IComputerAccess computer, ILuaContext context, int method, Object[] args) {
                return null;
            }

            @Override
            public void attach(IComputerAccess computer) {}

            @Override
            public void detach(IComputerAccess computer) {}

            @Override
            public boolean equals(IPeripheral other) {
                return other == this;
            }
        });

        Object[] types = api.callMethod(mock(ILuaContext.class), 1, new Object[] { SIDE });

        assertEquals(1, types.length);
        assertEquals("drive", types[0]);
    }
}
