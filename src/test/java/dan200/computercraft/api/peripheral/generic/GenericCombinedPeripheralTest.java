package dan200.computercraft.api.peripheral.generic;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.IFluidHandler;

import org.junit.jupiter.api.Test;

import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IMultiTypePeripheral;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralTargeted;

/**
 * The merge primitive add-ons use to extend a peripheral they do not own.
 *
 * <p>
 * Three of these assertions exist because a hand-written wrapper gets them wrong and nothing complains: the target is
 * what {@code pushItems}/{@code pushFluid} use to find the peer, the type list is what {@code peripheral.find} matches,
 * and {@code equals} is how {@code Computer.setPeripheral} decides whether to re-attach. Losing any of the three is
 * silent at runtime.
 * </p>
 */
class GenericCombinedPeripheralTest {

    private static class Module implements IPeripheral {

        private final String m_type;
        private final String[] m_methods;
        private final String m_prefix;
        int attaches;
        int detaches;

        Module(String type, String prefix, String... methods) {
            this.m_type = type;
            this.m_prefix = prefix;
            this.m_methods = methods;
        }

        @Override
        public String getType() {
            return m_type;
        }

        @Override
        public String[] getMethodNames() {
            return m_methods;
        }

        @Override
        public Object[] callMethod(IComputerAccess computer, ILuaContext context, int method, Object[] args) {
            return new Object[] { m_prefix + m_methods[method] };
        }

        @Override
        public void attach(IComputerAccess computer) {
            attaches++;
        }

        @Override
        public void detach(IComputerAccess computer) {
            detaches++;
        }

        @Override
        public boolean equals(IPeripheral other) {
            return other == this;
        }
    }

    private static final class FluidModule extends Module implements IFluidHandlerPeripheral {

        FluidModule(String type, String prefix, String... methods) {
            super(type, prefix, methods);
        }

        @Override
        public IFluidHandler getHandler() {
            return null;
        }

        @Override
        public ForgeDirection getFace() {
            return ForgeDirection.UNKNOWN;
        }
    }

    @Test
    void methodsDispatchToTheirOwningModule() throws Exception {
        Module inventory = new Module("inventory", "inv:", "size", "list");
        Module machine = new Module("machine", "mach:", "isRunning");
        GenericCombinedPeripheral combined = GenericCombinedPeripheral
            .create(Arrays.asList(inventory, machine), "target");

        assertArrayEquals(new String[] { "size", "list", "isRunning" }, combined.getMethodNames());

        // The index is global; dispatch translates it back to the owning module's local index.
        assertArrayEquals(new Object[] { "inv:size" }, combined.callMethod(null, null, 0, new Object[0]));
        assertArrayEquals(new Object[] { "inv:list" }, combined.callMethod(null, null, 1, new Object[0]));
        assertArrayEquals(new Object[] { "mach:isRunning" }, combined.callMethod(null, null, 2, new Object[0]));
    }

    @Test
    void everyModuleTypeIsReportedAndTheFirstOneIsPrimary() {
        GenericCombinedPeripheral combined = GenericCombinedPeripheral.create(
            Arrays.asList(new Module("inventory", "a:", "size"), new Module("machine", "b:", "isRunning")),
            "t");

        assertInstanceOf(IMultiTypePeripheral.class, combined);
        assertArrayEquals(new String[] { "inventory", "machine" }, ((IMultiTypePeripheral) combined).getTypes());
        assertEquals("inventory", combined.getType(), "the primary type must be the first module's");
    }

    @Test
    void theTargetIsForwarded() {
        Object target = new Object();
        GenericCombinedPeripheral combined = GenericCombinedPeripheral
            .create(Collections.singletonList(new Module("inventory", "a:", "size")), target);

        assertInstanceOf(IPeripheralTargeted.class, combined);
        assertSame(
            target,
            ((IPeripheralTargeted) combined).getTarget(),
            "item and fluid transfer resolve the peer here");
    }

    @Test
    void attachAndDetachReachEveryModuleExactlyOnce() {
        Module inventory = new Module("inventory", "a:", "size");
        Module machine = new Module("machine", "b:", "isRunning");
        GenericCombinedPeripheral combined = GenericCombinedPeripheral.create(Arrays.asList(inventory, machine), "t");

        combined.attach(null);
        combined.detach(null);

        assertEquals(1, inventory.attaches);
        assertEquals(1, machine.attaches);
        assertEquals(1, inventory.detaches);
        assertEquals(1, machine.detaches);
    }

    @Test
    void equalityIsBasedOnTheTargetNotTheInstance() {
        Object target = new Object();
        List<IPeripheral> modules = Collections.singletonList(new Module("inventory", "a:", "size"));

        GenericCombinedPeripheral first = GenericCombinedPeripheral.create(modules, target);
        GenericCombinedPeripheral second = GenericCombinedPeripheral.create(modules, target);

        assertFalse(first == second, "a lookup builds a new object each time");
        assertTrue(
            first.equals(second),
            "equals must hold across instances, or Computer.setPeripheral re-attaches on every neighbour change");
        assertFalse(first.equals(GenericCombinedPeripheral.create(modules, new Object())), "different targets differ");
    }

    @Test
    void aFluidModuleMakesTheResultAFluidHandlerPeripheral() {
        GenericCombinedPeripheral withFluid = GenericCombinedPeripheral.create(
            Arrays.asList(new Module("inventory", "a:", "size"), new FluidModule("fluid_storage", "b:", "tanks")),
            "t");
        GenericCombinedPeripheral without = GenericCombinedPeripheral
            .create(Collections.singletonList(new Module("inventory", "a:", "size")), "t");

        assertInstanceOf(IFluidHandlerPeripheral.class, withFluid, "pushFluid must see a handler for a fluid tile");
        assertFalse(without instanceof IFluidHandlerPeripheral);
    }

    @Test
    void duplicateMethodNamesAreRefused() {
        // PeripheralWrapper maps a name to one index, so the loser of a collision would simply be unreachable.
        IllegalArgumentException error = assertThrows(
            IllegalArgumentException.class,
            () -> GenericCombinedPeripheral.create(
                Arrays.asList(new Module("inventory", "a:", "size", "list"), new Module("machine", "b:", "list")),
                "t"));

        assertTrue(
            error.getMessage()
                .contains("list"),
            "the message must name the colliding method: " + error.getMessage());
    }

    @Test
    void theSameModuleMayAppearTwiceOnlyIfItDeclaresNoDuplicates() {
        Module module = new Module("inventory", "a:", "size");
        // Same instance twice is a merge of itself; it must not be reported as a collision, since nothing is lost.
        assertTrue(GenericCombinedPeripheral.create(Arrays.asList(module, module), "t") != null);
    }
}
