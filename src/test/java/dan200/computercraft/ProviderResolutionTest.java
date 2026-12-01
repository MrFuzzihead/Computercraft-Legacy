package dan200.computercraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.world.World;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralProvider;

/**
 * The resolution order in {@link ComputerCraft#getPeripheralAt}.
 *
 * <p>
 * CC: Tweaked resolves an explicit peripheral, then the registered providers, then the generic capability lookups
 * ({@code impl.Peripherals#getPeripheral}). This fork used to build the generic {@code inventory} /
 * {@code fluid_storage} / {@code energy_storage} peripherals inside ComputerCraft's own provider, which meant an
 * add-on's provider never saw a machine tile — there was no way to add a method to the result.
 * </p>
 *
 * <p>
 * The generic provider is now a provider of its own and is consulted in a second pass, so an add-on's provider always
 * runs first no matter when it registered. {@code peripheral.genericProviderLast=false} restores the old ordering for
 * packs that depend on it. Both behaviours are pinned here because the difference is invisible until an add-on
 * silently stops working.
 * </p>
 */
class ProviderResolutionTest {

    private List<IPeripheralProvider> savedOrdinary;
    private List<IPeripheralProvider> savedGeneric;
    private boolean savedGenericLast;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void snapshotRegistry() throws Exception {
        savedOrdinary = new ArrayList<>(ordinaryProviders());
        savedGeneric = new ArrayList<>(genericProviders());
        savedGenericLast = ComputerCraft.peripheralGenericProviderLast;
        ordinaryProviders().clear();
        genericProviders().clear();
    }

    @AfterEach
    void restoreRegistry() throws Exception {
        ordinaryProviders().clear();
        ordinaryProviders().addAll(savedOrdinary);
        genericProviders().clear();
        genericProviders().addAll(savedGeneric);
        ComputerCraft.peripheralGenericProviderLast = savedGenericLast;
    }

    @Test
    void theGenericProviderRunsLastByDefault() {
        // The shipped default, and a deliberate behavioural change: an add-on provider now wins over the generic
        // capabilities. Pinned so flipping it has to be a conscious edit rather than a side effect of a refactor.
        // Every other test in this class sets the field explicitly; the snapshot in @BeforeEach restores it.
        assertTrue(
            ComputerCraft.peripheralGenericProviderLast,
            "the generic capability provider must run last unless peripheral.genericProviderLast is disabled");
    }

    @Test
    void anOrdinaryProviderRegisteredLaterStillBeatsTheGenericOne() {
        ComputerCraft.peripheralGenericProviderLast = true;

        // Registered first, so a single-pass list would put it ahead of the add-on below.
        IPeripheral generic = new StubPeripheral("inventory");
        ComputerCraft.registerGenericPeripheralProvider(new FixedProvider(generic));

        IPeripheral addon = new StubPeripheral("machine");
        ComputerCraft.registerPeripheralProvider(new FixedProvider(addon));

        assertSame(addon, resolve(), "an add-on provider must be asked before the generic capabilities");
    }

    @Test
    void withGenericProviderLastDisabledTheRegistrationOrderDecides() throws Exception {
        ComputerCraft.peripheralGenericProviderLast = false;

        IPeripheral generic = new StubPeripheral("inventory");
        ComputerCraft.registerGenericPeripheralProvider(new FixedProvider(generic));
        ComputerCraft.registerPeripheralProvider(new FixedProvider(new StubPeripheral("machine")));

        assertSame(generic, resolve(), "with the old ordering the generic provider wins by registering first");

        // ... and it went into the ordinary list, not the second pass.
        assertEquals(2, ordinaryProviders().size());
        assertEquals(0, genericProviders().size());
    }

    @Test
    void aProviderThatThrowsIsSkippedAndTheChainContinues() {
        ComputerCraft.peripheralGenericProviderLast = true;

        ComputerCraft.registerPeripheralProvider(new IPeripheralProvider() {

            @Override
            public IPeripheral getPeripheral(World world, int x, int y, int z, int side) {
                throw new IllegalStateException("deliberate");
            }
        });
        IPeripheral addon = new StubPeripheral("machine");
        ComputerCraft.registerPeripheralProvider(new FixedProvider(addon));

        assertSame(addon, resolve(), "a throwing provider must not stop the chain");
        // Logging is once per provider; the second lookup must not throw either.
        assertSame(addon, resolve());
    }

    @Test
    void nothingClaimedMeansNoPeripheral() {
        ComputerCraft.peripheralGenericProviderLast = true;
        ComputerCraft.registerPeripheralProvider(new FixedProvider(null));

        assertNull(resolve());
    }

    @Test
    void thePublicApiResolvesThroughTheSameChain() {
        ComputerCraft.peripheralGenericProviderLast = true;

        IPeripheral addon = new StubPeripheral("machine");
        ComputerCraft.registerPeripheralProvider(new FixedProvider(addon));

        // This is the hook a proxy block or a composite needs: "what would peripheral.wrap give me here", without
        // having to reach `ComputerCraft` (the mod class) from an add-on.
        assertSame(addon, dan200.computercraft.api.ComputerCraftAPI.getPeripheralAt(mock(World.class), 0, 0, 0, 0));
    }

    @Test
    void thePublicApiRegistersAnEnergyAdapterFactory() {
        // The factory is intentionally inert: it stays registered for the rest of the JVM, and a test that made it
        // claim tiles would leak into every later peripheral lookup.
        dan200.computercraft.api.peripheral.generic.IEnergyAdapterFactory factory = tile -> null;

        dan200.computercraft.api.ComputerCraftAPI.registerEnergyAdapterFactory(factory);

        assertTrue(
            ComputerCraft.getEnergyAdapterFactories()
                .contains(factory),
            "the reflective hook must reach ComputerCraft.registerEnergyAdapterFactory");
    }

    // ---------------------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------------------

    private static IPeripheral resolve() {
        return ComputerCraft.getPeripheralAt(mock(World.class), 0, 0, 0, 0);
    }

    @SuppressWarnings("unchecked")
    private static List<IPeripheralProvider> ordinaryProviders() throws Exception {
        return (List<IPeripheralProvider>) field("peripheralProviders").get(null);
    }

    @SuppressWarnings("unchecked")
    private static List<IPeripheralProvider> genericProviders() throws Exception {
        return (List<IPeripheralProvider>) field("genericPeripheralProviders").get(null);
    }

    private static Field field(String name) throws Exception {
        Field field = ComputerCraft.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    /** A provider that returns a fixed peripheral, or nothing. */
    private static final class FixedProvider implements IPeripheralProvider {

        private final IPeripheral m_peripheral;

        FixedProvider(IPeripheral peripheral) {
            this.m_peripheral = peripheral;
        }

        @Override
        public IPeripheral getPeripheral(World world, int x, int y, int z, int side) {
            return m_peripheral;
        }
    }

    /** The smallest possible peripheral. */
    static final class StubPeripheral implements IPeripheral {

        private static final String[] NO_METHODS = new String[0];

        private final String m_type;

        StubPeripheral(String type) {
            this.m_type = type;
        }

        @Override
        public String getType() {
            return m_type;
        }

        @Override
        public String[] getMethodNames() {
            return NO_METHODS;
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
}
