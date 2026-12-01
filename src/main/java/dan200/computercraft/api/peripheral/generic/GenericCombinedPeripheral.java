package dan200.computercraft.api.peripheral.generic;

import java.util.List;

import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.IFluidHandler;

import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IMultiTypePeripheral;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralTargeted;

/**
 * Aggregating peripheral that merges an ordered list of {@link IPeripheral} modules into a
 * single peripheral surface. Method indices are partitioned by module in the order they were
 * supplied; dispatch is delegated to the owning module with the index adjusted to that
 * module's local zero-based range.
 *
 * <p>
 * The peripheral type is taken from the first module. The {@link IPeripheralTargeted#getTarget()}
 * value is supplied explicitly at construction time (typically the underlying
 * {@link net.minecraft.tileentity.TileEntity}) so that other peripherals can resolve
 * the target object via the standard {@code IPeripheralTargeted} contract (e.g. for
 * cross-peripheral item transfer).
 * </p>
 *
 * <p>
 * To add a new capability module (e.g. {@code EnergyStoragePeripheral}), simply append it
 * to the module list passed to this constructor — no changes to this class are required.
 * </p>
 */
public class GenericCombinedPeripheral implements IMultiTypePeripheral, IPeripheralTargeted {

    /**
     * Merges an ordered list of peripherals into one.
     *
     * <p>
     * This is the supported way for an add-on to extend a peripheral it does not own — the usual pattern is
     * {@code create(Arrays.asList(base, myModule), target)}, where {@code base} came from
     * {@link dan200.computercraft.api.ComputerCraftAPI#getPeripheralAt}. It keeps the three things a hand-written
     * wrapper gets wrong: {@link #getTarget()} is forwarded (item and fluid transfer between peripherals resolve
     * their peer through it), {@link #getTypes()} carries every module's type so {@code peripheral.find} still
     * matches, and {@link #equals} is based on the target so a peripheral rebuilt on every lookup does not cause
     * attach/detach churn.
     * </p>
     *
     * <p>
     * The result also implements {@link IFluidHandlerPeripheral} when a fluid module is present, so the
     * {@code instanceof} check in {@code pushFluid}/{@code pullFluid} only passes when fluid transfer is actually
     * supported.
     * </p>
     *
     * @param modules ordered modules, most specific first; must not be empty
     * @param target  the object returned by {@link #getTarget()}, typically the tile entity
     * @return the merged peripheral
     * @throws IllegalArgumentException when two modules expose a method with the same name, because the loser would
     *                                  be silently unreachable
     */
    public static GenericCombinedPeripheral create(List<IPeripheral> modules, Object target) {
        checkNoDuplicateMethods(modules);

        boolean hasFluid = false;
        for (IPeripheral module : modules) {
            if (module instanceof IFluidHandlerPeripheral) {
                hasFluid = true;
                break;
            }
        }
        return hasFluid ? new WithFluid(modules, target) : new GenericCombinedPeripheral(modules, target);
    }

    /**
     * A duplicate method name would make one module's method unreachable — {@code PeripheralWrapper} maps a name to
     * the last index that declares it — so refuse the merge instead of losing a method without a trace.
     */
    private static void checkNoDuplicateMethods(List<IPeripheral> modules) {
        java.util.Map<String, IPeripheral> seen = new java.util.HashMap<>();
        java.util.List<String> duplicates = new java.util.ArrayList<>();
        for (IPeripheral module : modules) {
            String[] names = module.getMethodNames();
            if (names == null) {
                continue;
            }
            for (String name : names) {
                if (name == null) {
                    continue;
                }
                IPeripheral previous = seen.put(name, module);
                if (previous != null && previous != module && !duplicates.contains(name)) {
                    duplicates.add(name);
                }
            }
        }
        if (!duplicates.isEmpty()) {
            java.util.Collections.sort(duplicates);
            throw new IllegalArgumentException(
                "Cannot merge peripherals with duplicate method names " + duplicates
                    + "; rename one of them, or drop the module that does not own the name");
        }
    }

    protected final List<IPeripheral> m_modules;
    /** Inclusive start index (in the merged array) of each module's methods. */
    private final int[] m_moduleStart;
    private final String[] m_methodNames;
    private final String[] m_types;
    private final Object m_target;

    /**
     * @param modules ordered list of peripheral modules to merge; must not be empty
     * @param target  the object returned by {@link #getTarget()} — typically the tile entity
     */
    public GenericCombinedPeripheral(List<IPeripheral> modules, Object target) {
        if (modules.isEmpty()) {
            throw new IllegalArgumentException("GenericCombinedPeripheral requires at least one module");
        }
        m_modules = modules;
        m_target = target;

        // Collect one type string per module.
        m_types = new String[modules.size()];
        for (int i = 0; i < modules.size(); i++) {
            m_types[i] = modules.get(i)
                .getType();
        }

        // Pre-compute the merged method name array and per-module start offsets.
        int total = 0;
        for (IPeripheral module : modules) {
            total += module.getMethodNames().length;
        }

        m_methodNames = new String[total];
        m_moduleStart = new int[modules.size()];
        int offset = 0;
        for (int i = 0; i < modules.size(); i++) {
            m_moduleStart[i] = offset;
            String[] names = modules.get(i)
                .getMethodNames();
            System.arraycopy(names, 0, m_methodNames, offset, names.length);
            offset += names.length;
        }
    }

    @Override
    public String getType() {
        // Use the first module's type as the primary type.
        return m_types[0];
    }

    @Override
    public String[] getTypes() {
        return m_types;
    }

    @Override
    public Object getTarget() {
        return m_target;
    }

    @Override
    public String[] getMethodNames() {
        return m_methodNames;
    }

    @Override
    public Object[] callMethod(IComputerAccess computer, ILuaContext context, int method, Object[] args)
        throws LuaException, InterruptedException {
        // Find the owning module by scanning start offsets in reverse so the last
        // module whose start is <= method wins.
        int moduleIndex = 0;
        for (int i = m_moduleStart.length - 1; i >= 0; i--) {
            if (method >= m_moduleStart[i]) {
                moduleIndex = i;
                break;
            }
        }
        int localMethod = method - m_moduleStart[moduleIndex];
        return m_modules.get(moduleIndex)
            .callMethod(computer, context, localMethod, args);
    }

    @Override
    public void attach(IComputerAccess computer) {
        for (IPeripheral module : m_modules) {
            module.attach(computer);
        }
    }

    @Override
    public void detach(IComputerAccess computer) {
        for (IPeripheral module : m_modules) {
            module.detach(computer);
        }
    }

    /**
     * Identity is the target, the module shape and the visible method set.
     *
     * <p>
     * The method set is part of it on purpose. {@code Computer.setPeripheral} keeps the <em>existing</em> peripheral
     * while {@code equals} holds, and {@code PeripheralWrapper} caches the type and method names at attach, so a merge
     * whose modules changed (a config toggle, a capability appearing) but whose target did not would never be
     * re-attached and the new methods would be invisible. Comparing the class too keeps the fluid variant distinct, as
     * that changes whether {@code pushFluid} can see a handler.
     * </p>
     */
    @Override
    public boolean equals(IPeripheral other) {
        if (!(other instanceof GenericCombinedPeripheral)) {
            return false;
        }
        GenericCombinedPeripheral that = (GenericCombinedPeripheral) other;
        return that.getClass() == this.getClass() && that.m_target == this.m_target
            && java.util.Arrays.equals(that.m_methodNames, this.m_methodNames)
            && java.util.Arrays.equals(that.m_types, this.m_types);
    }

    /**
     * Subtype of {@link GenericCombinedPeripheral} that additionally implements
     * {@link IFluidHandlerPeripheral}. Only created by {@link #create} when at least one of the
     * merged modules is a fluid module, so {@code instanceof IFluidHandlerPeripheral} is a
     * reliable capability check with no risk of a {@code null} handler.
     */
    private static final class WithFluid extends GenericCombinedPeripheral implements IFluidHandlerPeripheral {

        WithFluid(List<IPeripheral> modules, Object target) {
            super(modules, target);
        }

        @Override
        public IFluidHandler getHandler() {
            for (IPeripheral module : m_modules) {
                if (module instanceof IFluidHandlerPeripheral) {
                    return ((IFluidHandlerPeripheral) module).getHandler();
                }
            }
            // Unreachable: WithFluid is only created when a fluid module is present.
            throw new IllegalStateException("WithFluid has no IFluidHandlerPeripheral module");
        }

        @Override
        public ForgeDirection getFace() {
            for (IPeripheral module : m_modules) {
                if (module instanceof IFluidHandlerPeripheral) {
                    return ((IFluidHandlerPeripheral) module).getFace();
                }
            }
            return ForgeDirection.UNKNOWN;
        }
    }
}
