package dan200.computercraft.api.peripheral;

import net.minecraft.world.World;

/**
 * Wraps a peripheral ComputerCraft has already resolved, so an add-on can add methods to something it does not own.
 *
 * <h2>What this is for</h2>
 * <p>
 * A provider can only ever <em>answer</em> for a block: the first provider to return non-null wins, and nothing can
 * change that result afterwards. That leaves no way to add a method to ComputerCraft's own {@code inventory},
 * {@code fluid_storage} or {@code energy_storage} peripheral, to a monitor, or to another mod's peripheral — other
 * than replacing it and reimplementing what it already did.
 * </p>
 * <p>
 * A decorator runs after the provider chain has produced a peripheral, and may return a replacement. The usual body is
 * one line:
 * </p>
 *
 * <pre>
 * {@code
 * public IPeripheral decorate(World world, int x, int y, int z, int side, IPeripheral base) {
 *     TileEntity tile = world.getTileEntity(x, y, z);
 *     IPeripheral machine = myMachineModule(tile);
 *     if (machine == null) return base;
 *     return GenericCombinedPeripheral.create(Arrays.asList(base, machine), tile);
 * }
 * }
 * </pre>
 *
 * <p>
 * Use {@link dan200.computercraft.api.peripheral.generic.GenericCombinedPeripheral#create} rather than writing the
 * wrapper by hand: it forwards {@link IPeripheralTargeted#getTarget()} (item and fluid transfer between peripherals
 * resolve their peer through it), reports every module's type, and keeps {@code equals} stable across the objects a
 * lookup builds. A hand-written wrapper that forgets the first of those breaks transfer with no error at all.
 * </p>
 *
 * <h2>Rules</h2>
 * <ul>
 * <li>{@link #decorate} is only called when {@code base} is non-null; a decorator never manufactures a peripheral from
 * nothing. Return {@code base} (or {@code null}) to leave it unchanged.</li>
 * <li>It runs on every resolution — once per side per neighbour change — so keep it cheap and free of per-instance
 * state. The merge primitive is cheap because it only concatenates method-name arrays.</li>
 * <li><strong>It does not always run on the server thread.</strong> A wired modem resolving the peripheral attached to
 * it does so inside {@code IPeripheral.attach} / {@code detach}, which ComputerCraft runs on a Computer Worker thread
 * so that a slow peripheral cannot stall the server tick. A decorator must therefore be safe to call from any thread
 * that can reach {@code ComputerCraft.getPeripheralAt}: do not mutate the world, do not load chunks, do not touch
 * another tile's state, and do not assume {@code MinecraftServer.getServer().isCallingFromMinecraftThread()
 * == true}. Reading a tile entity at the given coordinates and building a module from it is fine — that is what every
 * decorator does — but anything that would need the main thread belongs in the peripheral's own method calls, which
 * are always made on the computer's worker lane.</li>
 * <li>{@code equals} must change when the visible method set changes. {@code Computer.setPeripheral} keeps the
 * <em>existing</em> peripheral object while {@code equals} holds, and {@code PeripheralWrapper} caches the method list
 * at attach, so a decorator that hides a changed method set behind a stable {@code equals} is never re-attached.</li>
 * <li>A decorator that throws is logged once and skipped; it cannot break the computer.</li>
 * </ul>
 *
 * @see dan200.computercraft.api.ComputerCraftAPI#registerPeripheralDecorator
 */
public interface IPeripheralDecorator {

    /**
     * Ordering within the decorator chain: higher runs first, and ties keep registration order.
     *
     * <p>
     * The result of one decorator is the input to the next, so a decorator that must see another's methods should have
     * a lower priority than it.
     * </p>
     *
     * <p>
     * Defaults to {@code 0}, so a decorator with no ordering requirement is a lambda:
     * {@code (world, x, y, z, side, base) -> merged}.
     * </p>
     *
     * @return the priority; any int
     */
    default int getPriority() {
        return 0;
    }

    /**
     * Returns the peripheral to expose, given the one ComputerCraft resolved.
     *
     * @param world the world
     * @param x     block x of the peripheral
     * @param y     block y of the peripheral
     * @param z     block z of the peripheral
     * @param side  the face of the block the peripheral is attached from
     * @param base  the peripheral the provider chain produced; never null
     * @return the peripheral to use, or {@code base}/{@code null} to leave it unchanged
     */
    IPeripheral decorate(World world, int x, int y, int z, int side, IPeripheral base);
}
