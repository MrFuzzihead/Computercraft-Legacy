package dan200.computercraft.api.peripheral;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.lua.LuaException;

/**
 * The union of the three ways a peripheral can claim a type.
 *
 * <p>
 * {@code peripheral.getType()} returns one value per type and {@code peripheral.find} matches all of them, so getting
 * the union wrong makes a peripheral silently undiscoverable. {@code IMultiTypePeripheral} is this fork's shape;
 * {@code getAdditionalTypes()} is CC: Tweaked 1.120's, and an add-on ported from 1.120 implements only that.
 * </p>
 */
class PeripheralTypesTest {

    /** The smallest peripheral: one type, no methods. */
    private static class Plain implements IPeripheral {

        private final String m_type;

        Plain(String type) {
            this.m_type = type;
        }

        @Override
        public String getType() {
            return m_type;
        }

        @Override
        public String[] getMethodNames() {
            return new String[0];
        }

        @Override
        public Object[] callMethod(IComputerAccess computer, ILuaContext context, int method, Object[] args)
            throws LuaException {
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

    private static final class Multi extends Plain implements IMultiTypePeripheral {

        private final String[] m_types;

        Multi(String[] types) {
            super(types[0]);
            this.m_types = types;
        }

        @Override
        public String[] getTypes() {
            return m_types;
        }
    }

    private static final class Additional extends Plain {

        private final Set<String> m_additional;

        Additional(String type, String... additional) {
            super(type);
            this.m_additional = new HashSet<>(Arrays.asList(additional));
        }

        @Override
        public Set<String> getAdditionalTypes() {
            return m_additional;
        }
    }

    @Test
    void aPlainPeripheralHasJustItsType() {
        assertArrayEquals(new String[] { "drive" }, PeripheralTypes.typesOf(new Plain("drive")));
    }

    @Test
    void multiTypePeripheralTypesAreKeptPrimaryFirst() {
        assertArrayEquals(
            new String[] { "modem", "peripheral_hub" },
            PeripheralTypes.typesOf(new Multi(new String[] { "modem", "peripheral_hub" })));
    }

    @Test
    void additionalTypesAreAppendedSorted() {
        // getAdditionalTypes() is a Set; sorting keeps peripheral.getType()'s order stable across runs.
        assertArrayEquals(
            new String[] { "chest", "container", "inventory" },
            PeripheralTypes.typesOf(new Additional("chest", "inventory", "container")));
    }

    @Test
    void duplicatesCollapseButTheOrderIsKept() {
        // The normal case for a peripheral that reports its primary type in both places.
        assertArrayEquals(
            new String[] { "inventory", "machine" },
            PeripheralTypes.typesOf(new Multi(new String[] { "inventory", "machine", "inventory" })));
    }

    @Test
    void nullAndEmptyTypesAreIgnored() {
        Set<String> additional = new HashSet<>(Arrays.asList("", "used"));
        IPeripheral peripheral = new Plain("chest") {

            @Override
            public Set<String> getAdditionalTypes() {
                return additional;
            }
        };
        assertArrayEquals(new String[] { "chest", "used" }, PeripheralTypes.typesOf(peripheral));
    }

    @Test
    void nullPeripheralHasNoTypes() {
        assertEquals(0, PeripheralTypes.typesOf(null).length);
    }

    @Test
    void theDefaultIsNoAdditionalTypes() {
        assertTrue(
            new Plain("drive").getAdditionalTypes()
                .isEmpty());
        assertEquals(Collections.emptySet(), new Plain("drive").getAdditionalTypes());
    }
}
