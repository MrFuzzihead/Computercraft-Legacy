package dan200.computercraft.compat.fmp;

import java.util.Collections;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import codechicken.lib.vec.BlockCoord;
import codechicken.multipart.MultiPartRegistry;
import codechicken.multipart.TMultiPart;
import dan200.computercraft.ComputerCraft;
import dan200.computercraft.shared.peripheral.PeripheralType;
import dan200.computercraft.shared.peripheral.modem.TileCable;

/**
 * Converts existing {@code CC-Cable} blocks lazily when an FMP part is placed against or into their block space.
 *
 * <p>
 * The callback may be invoked repeatedly as a probe, so it only reads source state and always returns a fresh, unbound
 * part. It never replaces the tile or mutates the source.
 * </p>
 */
final class FmpConverter implements MultiPartRegistry.IPartConverter {

    @Override
    public Iterable<Block> blockTypes() {
        Block cable = ComputerCraft.Blocks.cable;
        return cable != null ? Collections.singletonList(cable) : Collections.<Block>emptyList();
    }

    @Override
    public TMultiPart convert(World world, BlockCoord pos) {
        if (world == null || pos == null || ComputerCraft.Blocks.cable == null) {
            return null;
        }
        Block block = world.getBlock(pos.x, pos.y, pos.z);
        if (block != ComputerCraft.Blocks.cable) {
            return null;
        }

        int metadata = world.getBlockMetadata(pos.x, pos.y, pos.z);
        PeripheralType type = ComputerCraft.Blocks.cable.getPeripheralType(metadata);

        TileEntity tile = world.getTileEntity(pos.x, pos.y, pos.z);
        TileCable cable = tile instanceof TileCable ? (TileCable) tile : null;
        String label = cable != null ? cable.getLabel() : null;
        boolean access = cable != null && cable.isPeripheralAccessAllowed();
        int peripheralID = cable != null ? cable.getAttachedPeripheralID() : -1;

        switch (type) {
            case Cable: {
                PartCable part = new PartCable();
                part.setLabel(label);
                return part;
            }
            case WiredModem: {
                int direction = metadata >= 0 && metadata < 6 ? metadata : 2;
                PartModem part = new PartModem(direction);
                part.setLabel(label);
                part.restoreState(access, peripheralID);
                return part;
            }
            case WiredModemWithCable: {
                int direction = metadata >= 6 && metadata < 12 ? metadata - 6 : 2;
                PartModemWithCableIntermediate part = new PartModemWithCableIntermediate();
                part.configureModem(direction, access, peripheralID, label);
                return part;
            }
            default:
                return null;
        }
    }
}
