package dan200.computercraft.compat.fmp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import codechicken.multipart.TMultiPart;
import codechicken.multipart.TileMultipart;
import dan200.computercraft.shared.peripheral.modem.IWiredNode;
import dan200.computercraft.shared.peripheral.modem.IWiredNodeLookup;

/**
 * Node lookup for ForgeMultipart cable and modem parts.
 *
 * <p>
 * This is called from client rendering and bounds paths through {@code BlockCable.isCable}, so it only reads loaded
 * tile/part state and never mutates the world, loads chunks, or throws.
 * </p>
 */
final class FmpNodeLookup implements IWiredNodeLookup {

    @Override
    public List<IWiredNode> getNodes(IBlockAccess world, int x, int y, int z) {
        try {
            if (world == null) {
                return Collections.emptyList();
            }
            if (world instanceof World && !((World) world).blockExists(x, y, z)) {
                return Collections.emptyList();
            }
            TileEntity tile = world.getTileEntity(x, y, z);
            if (!(tile instanceof TileMultipart)) {
                return Collections.emptyList();
            }

            TileMultipart multipart = (TileMultipart) tile;
            List<IWiredNode> nodes = new ArrayList<>(4);
            for (TMultiPart part : multipart.jPartList()) {
                if (part instanceof PartModemWithCableIntermediate) {
                    PartModemWithCableIntermediate intermediate = (PartModemWithCableIntermediate) part;
                    if (intermediate.isNodeValid()) {
                        nodes.add(intermediate);
                    }
                    PartModem modem = intermediate.getModemPart();
                    if (modem != null && modem.isNodeValid() && !nodes.contains(modem)) {
                        nodes.add(modem);
                    }
                } else if (part instanceof PartModem) {
                    PartModem modem = (PartModem) part;
                    if (modem.isNodeValid()) {
                        nodes.add(modem);
                    }
                } else if (part instanceof PartCable) {
                    PartCable cable = (PartCable) part;
                    if (cable.isNodeValid()) {
                        nodes.add(cable);
                    }
                }
            }
            return nodes;
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
    }
}
