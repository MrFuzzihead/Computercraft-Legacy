package dan200.computercraft.compat.fmp;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import codechicken.multipart.TMultiPart;
import codechicken.multipart.TileMultipart;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralProvider;

/**
 * Peripheral provider for the modem part in a multipart tile. Only the modem part whose direction matches the queried
 * face returns a peripheral; cables never do.
 */
final class FmpPeripheralProvider implements IPeripheralProvider {

    @Override
    public IPeripheral getPeripheral(World world, int x, int y, int z, int side) {
        try {
            if (world == null || y < 0 || y >= world.getHeight() || !world.blockExists(x, y, z)) {
                return null;
            }
            TileEntity tile = world.getTileEntity(x, y, z);
            if (!(tile instanceof TileMultipart)) {
                return null;
            }
            TileMultipart multipart = (TileMultipart) tile;
            for (TMultiPart part : multipart.jPartList()) {
                if (part instanceof PartModemWithCableIntermediate) {
                    IPeripheral peripheral = ((PartModemWithCableIntermediate) part).getPeripheral(side);
                    if (peripheral != null) {
                        return peripheral;
                    }
                } else if (part instanceof PartModem) {
                    PartModem modem = (PartModem) part;
                    if (modem.getDirection() == side) {
                        return modem.getPeripheral(side);
                    }
                }
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
