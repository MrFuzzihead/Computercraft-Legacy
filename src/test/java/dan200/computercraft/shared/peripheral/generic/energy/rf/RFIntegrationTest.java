package dan200.computercraft.shared.peripheral.generic.energy.rf;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import org.junit.jupiter.api.Test;

import dan200.computercraft.ComputerCraft;
import dan200.computercraft.shared.peripheral.generic.GenericPeripheralProvider;
import dan200.computercraft.shared.peripheral.generic.IEnergyAdapterFactory;

/**
 * Regression tests for optional CoFH RF class loading.
 *
 * <p>
 * {@link RFIntegration} must decide whether CoFH is present <em>without</em> resolving any
 * {@code cofh.api.energy.*} class, because those references live in {@link RFEnergyAdapterFactory}
 * and {@link RFEnergyStorageAdapter} and would fail to link in a runtime without CoFH Core.
 * </p>
 *
 * <p>
 * The availability probe asks FML whether the {@code CoFHCore} modid is loaded rather than
 * class-loading the API. That is stricter about not touching the API classes, but it means the
 * probe itself depends on FML's {@code Loader} being populated — which is only true inside a
 * running game. In a bare unit-test JVM {@code Loader.instance()} is null, so the probe throws;
 * {@code RFIntegration} treats that as "not available" rather than propagating. This class
 * therefore also pins that a throwing probe is tolerated, which is the difference between this
 * working in tests and not.
 * </p>
 *
 * <p>
 * Registration goes into the mod-wide factory list ({@link ComputerCraft#getEnergyAdapterFactories()})
 * rather than a provider instance, so these assertions look for a factory of this package by name
 * instead of asserting the list is empty — other tests in the same JVM may legitimately have
 * registered one.
 * </p>
 *
 * <p>
 * <b>Not covered here: the modid string itself.</b> Because the probe throws before the modid is
 * ever compared in a bare JVM, no unit test here can distinguish a correct modid from a wrong one,
 * and substituting a wrong one leaves every test in this class green. The value was taken from
 * CoFH Core's own {@code mcmod.info} ({@code "modid": "CoFHCore"}). A regression there is
 * <em>silent</em> — RF support would simply stop registering in a live game with CoFH installed —
 * so verifying an RF peripheral against real CoFH in game is the only check that covers it.
 * </p>
 */
class RFIntegrationTest {

    @Test
    void missingRFAccessDoesNotCrashGenericPeripheralLookup() {
        assumeFalse(cofhApiIsPresent(), "CoFH API is present in this test runtime");

        RFIntegration.register();

        GenericPeripheralProvider provider = new GenericPeripheralProvider();
        World world = mock(World.class);
        TileEntity tile = mock(TileEntity.class);
        when(world.getTileEntity(0, 0, 0)).thenReturn(tile);

        assertDoesNotThrow(() -> provider.getPeripheral(world, 0, 0, 0, 0));
    }

    @Test
    void noRFEnergyFactoryIsRegisteredWhenCofhIsAbsent() {
        assumeFalse(cofhApiIsPresent(), "CoFH API is present in this test runtime");

        RFIntegration.register();

        // Registering the factory is what would pull the cofh classes into the picture, so with
        // CoFH absent none of them may be an RF adapter.
        assertFalse(
            anyRFFactory(),
            "no RF adapter factory should be registered without CoFH, but the list is " + factories());
    }

    @Test
    void aThrowingAvailabilityProbeIsTreatedAsUnavailable() {
        // Documented contract: the probe is allowed to blow up (no FML Loader outside a game) and
        // must degrade to "not available" rather than propagating. This is what keeps the
        // unit tests above meaningful in a JVM with no FML bootstrap at all.
        RFIntegration.register();

        assertFalse(anyRFFactory(), "a failing probe must not register the factory");
    }

    private static boolean anyRFFactory() {
        for (IEnergyAdapterFactory factory : ComputerCraft.getEnergyAdapterFactories()) {
            if (factory != null && factory.getClass()
                .getName()
                .startsWith("dan200.computercraft.shared.peripheral.generic.energy.rf.")) {
                return true;
            }
        }
        return false;
    }

    private static String factories() {
        StringBuilder builder = new StringBuilder();
        for (IEnergyAdapterFactory factory : ComputerCraft.getEnergyAdapterFactories()) {
            builder.append(
                factory == null ? "null"
                    : factory.getClass()
                        .getName())
                .append(' ');
        }
        return builder.toString();
    }

    private static boolean cofhApiIsPresent() {
        try {
            Class.forName("cofh.api.energy.IEnergyReceiver", false, RFIntegrationTest.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError ignored) {
            return false;
        }
    }
}
