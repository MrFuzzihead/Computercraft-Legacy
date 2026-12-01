package dan200.computercraft.shared.peripheral.generic;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.IFluidHandler;

import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralProvider;
import dan200.computercraft.api.peripheral.generic.GenericCombinedPeripheral;
import dan200.computercraft.api.peripheral.generic.IEnergyAdapterFactory;
import dan200.computercraft.api.peripheral.generic.IEnergyStorageAdapter;
import dan200.computercraft.shared.peripheral.inventory.InventoryPeripheral;

/**
 * The generic, capability-driven peripherals: {@code inventory} for any {@link IInventory},
 * {@code fluid_storage} for any {@link IFluidHandler}, {@code energy_storage} for whatever an
 * {@link IEnergyAdapterFactory} claims, merged into one peripheral when a tile has several.
 *
 * <h2>Why this is a provider of its own</h2>
 * <p>
 * It used to be part of {@link dan200.computercraft.shared.peripheral.common.DefaultPeripheralProvider}, registered
 * with ComputerCraft's own blocks. That meant every block a mod was likely to want to adapt itself — any machine with
 * an inventory — was already claimed by the time its provider ran, and there was no way to add a method to the
 * result.
 * </p>
 * <p>
 * CC: Tweaked resolves in the order <em>explicit peripheral, then registered providers, then the generic lookups</em>
 * ({@code impl.Peripherals#getPeripheral}). This class is that last step. {@link ComputerCraft#getPeripheralAt}
 * consults these providers in a second pass, so the order does not depend on when a mod happened to register: an
 * add-on's provider is always asked before the generic capabilities are.
 * </p>
 * <p>
 * {@code ComputerCraft.peripheralGenericProviderLast} (config {@code peripheral.genericProviderLast}) restores the
 * old behaviour by registering this provider in the ordinary list instead, for packs that depend on an add-on
 * provider never seeing an inventory tile.
 * </p>
 */
public class GenericPeripheralProvider implements IPeripheralProvider {

    @Override
    public IPeripheral getPeripheral(World world, int x, int y, int z, int side) {
        TileEntity tile = world.getTileEntity(x, y, z);
        if (tile == null) {
            return null;
        }

        ForgeDirection face = ForgeDirection.getOrientation(side);

        // Build the list of applicable capability modules. Add a new capability here.
        List<IPeripheral> modules = new ArrayList<>();
        if (tile instanceof IInventory) {
            modules.add(new InventoryPeripheral(tile));
        }
        if (tile instanceof IFluidHandler) {
            modules.add(new GenericFluidPeripheral((IFluidHandler) tile, face));
        }
        // Energy: the first factory that recognises the tile wins, as before.
        for (IEnergyAdapterFactory factory : ComputerCraft.getEnergyAdapterFactories()) {
            IEnergyStorageAdapter adapter = factory.tryAdapt(tile);
            if (adapter != null) {
                modules.add(new EnergyStoragePeripheral(adapter));
                break;
            }
        }

        if (modules.size() > 1) {
            return GenericCombinedPeripheral.create(modules, tile);
        }
        if (modules.size() == 1) {
            return modules.get(0);
        }
        return null;
    }
}
