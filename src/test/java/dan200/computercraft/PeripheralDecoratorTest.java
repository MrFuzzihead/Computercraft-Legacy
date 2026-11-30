package dan200.computercraft;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.minecraft.world.World;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralDecorator;
import dan200.computercraft.api.peripheral.IPeripheralProvider;
import dan200.computercraft.api.peripheral.IPeripheralTargeted;
import dan200.computercraft.api.peripheral.generic.GenericCombinedPeripheral;

/**
 * The decorator chain: the one hook that can add a method to a peripheral ComputerCraft has already resolved.
 *
 * <p>
 * Ordered last because the properties overlap with {@code ProviderResolutionTest}: decorating is what makes an
 * add-on able to extend {@code inventory} / a monitor / another mod's peripheral, which no provider can do. The
 * ordering, the exception isolation and the re-entrancy guard are all pinned here; the merge semantics themselves are
 * {@code GenericCombinedPeripheralTest}'s job.
 * </p>
 */
class PeripheralDecoratorTest {

    private List<IPeripheralProvider> savedProviders;
    private List<IPeripheralDecorator> savedDecorators;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void snapshotRegistry() throws Exception {
        savedProviders = new ArrayList<>(ordinaryProviders());
        savedDecorators = new ArrayList<>(ComputerCraft.getPeripheralDecorators());
        ordinaryProviders().clear();
        clearDecorators();
    }

    @AfterEach
    void restoreRegistry() throws Exception {
        ordinaryProviders().clear();
        ordinaryProviders().addAll(savedProviders);
        clearDecorators();
        for (IPeripheralDecorator decorator : savedDecorators) {
            ComputerCraft.registerPeripheralDecorator(decorator);
        }
    }

    @Test
    void aDecoratorCanAddAMethodToAResolvedPeripheral() {
        Object target = new Object();
        IPeripheral base = new StubPeripheral("inventory", target, "size", "list");
        ComputerCraft.registerPeripheralProvider(fixed(base));

        ComputerCraft.registerPeripheralDecorator((world, x, y, z, side, given) -> {
            assertSame(base, given, "a decorator receives the resolved peripheral");
            return GenericCombinedPeripheral.create(Arrays.asList(given, new Module("machine", "isRunning")), target);
        });

        IPeripheral resolved = resolve();

        assertArrayEquals(new String[] { "size", "list", "isRunning" }, resolved.getMethodNames());
        assertSame(target, ((IPeripheralTargeted) resolved).getTarget(), "the target must survive the decoration");
        assertTrue(
            Arrays.asList(((dan200.computercraft.api.peripheral.IMultiTypePeripheral) resolved).getTypes())
                .containsAll(Arrays.asList("inventory", "machine")),
            "both types must be reported so peripheral.find still matches");
    }

    @Test
    void decoratorsRunInPriorityOrderAndEachSeesThePreviousResult() {
        IPeripheral base = new StubPeripheral("inventory", new Object(), "size");
        ComputerCraft.registerPeripheralProvider(fixed(base));

        List<String> seen = new ArrayList<>();
        ComputerCraft.registerPeripheralDecorator(new RecordingDecorator(1, "low", seen));
        ComputerCraft.registerPeripheralDecorator(new RecordingDecorator(10, "high", seen));

        IPeripheral resolved = resolve();

        assertEquals(Arrays.asList("high", "low"), seen, "higher priority must run first");
        assertNotNull(resolved);
        // The low-priority decorator saw the high-priority one's output, not the base.
        assertTrue(
            Arrays.asList(resolved.getMethodNames())
                .containsAll(Arrays.asList("size", "from_high", "from_low")),
            "each decorator's methods accumulate: " + Arrays.toString(resolved.getMethodNames()));
    }

    @Test
    void returningNullLeavesThePeripheralUnchanged() {
        IPeripheral base = new StubPeripheral("inventory", new Object(), "size");
        ComputerCraft.registerPeripheralProvider(fixed(base));
        ComputerCraft.registerPeripheralDecorator((world, x, y, z, side, given) -> null);

        assertSame(base, resolve());
    }

    @Test
    void aDecoratorThatThrowsIsSkipped() {
        IPeripheral base = new StubPeripheral("inventory", new Object(), "size");
        ComputerCraft.registerPeripheralProvider(fixed(base));
        ComputerCraft.registerPeripheralDecorator(
            (world, x, y, z, side, given) -> { throw new IllegalStateException("deliberate"); });

        assertSame(base, resolve(), "a broken decorator must not stop the chain or lose the peripheral");
        assertSame(base, resolve(), "and it is logged once, not re-thrown on the next lookup");
    }

    @Test
    void aDecoratorThatResolvesAgainDoesNotRecurse() {
        IPeripheral base = new StubPeripheral("inventory", new Object(), "size");
        ComputerCraft.registerPeripheralProvider(fixed(base));

        final IPeripheral[] nested = new IPeripheral[1];
        ComputerCraft.registerPeripheralDecorator((world, x, y, z, side, given) -> {
            // A decorator has no reason to do this -- it is handed the base -- but if it does, the guard must give it
            // the undecorated peripheral instead of recursing until the stack ends.
            nested[0] = ComputerCraft.getPeripheralAt(world, x, y, z, side);
            return given;
        });

        assertSame(base, resolve());
        assertSame(base, nested[0], "the nested lookup must not be decorated a second time");
    }

    // ---------------------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------------------

    private static IPeripheral resolve() {
        return ComputerCraft.getPeripheralAt(mock(World.class), 0, 0, 0, 0);
    }

    private static IPeripheralProvider fixed(IPeripheral peripheral) {
        return (world, x, y, z, side) -> peripheral;
    }

    @SuppressWarnings("unchecked")
    private static List<IPeripheralProvider> ordinaryProviders() throws Exception {
        Field field = ComputerCraft.class.getDeclaredField("peripheralProviders");
        field.setAccessible(true);
        return (List<IPeripheralProvider>) field.get(null);
    }

    private static void clearDecorators() throws Exception {
        Field field = ComputerCraft.class.getDeclaredField("peripheralDecorators");
        field.setAccessible(true);
        field.set(null, Collections.<IPeripheralDecorator>emptyList());
    }

    /** Adds a method named {@code from_<label>} and records that it ran. */
    private static final class RecordingDecorator implements IPeripheralDecorator {

        private final int m_priority;
        private final String m_label;
        private final List<String> m_seen;

        RecordingDecorator(int priority, String label, List<String> seen) {
            this.m_priority = priority;
            this.m_label = label;
            this.m_seen = seen;
        }

        @Override
        public int getPriority() {
            return m_priority;
        }

        @Override
        public IPeripheral decorate(World world, int x, int y, int z, int side, IPeripheral base) {
            m_seen.add(m_label);
            Object target = base instanceof IPeripheralTargeted ? ((IPeripheralTargeted) base).getTarget() : null;
            return GenericCombinedPeripheral
                .create(Arrays.asList(base, new Module("decorated", "from_" + m_label)), target);
        }
    }

    private static final class Module implements IPeripheral {

        private final String m_type;
        private final String m_method;

        Module(String type, String method) {
            this.m_type = type;
            this.m_method = method;
        }

        @Override
        public String getType() {
            return m_type;
        }

        @Override
        public String[] getMethodNames() {
            return new String[] { m_method };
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

    private static final class StubPeripheral implements IPeripheral, IPeripheralTargeted {

        private final String m_type;
        private final Object m_target;
        private final String[] m_methods;

        StubPeripheral(String type, Object target, String... methods) {
            this.m_type = type;
            this.m_target = target;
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

        @Override
        public Object getTarget() {
            return m_target;
        }
    }
}
