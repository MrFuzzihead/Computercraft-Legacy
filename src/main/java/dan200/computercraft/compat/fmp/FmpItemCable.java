package dan200.computercraft.compat.fmp;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Facing;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import codechicken.lib.vec.BlockCoord;
import codechicken.lib.vec.Vector3;
import codechicken.multipart.JItemMultiPart;
import codechicken.multipart.TItemMultiPart;
import codechicken.multipart.TMultiPart;
import dan200.computercraft.shared.peripheral.PeripheralType;
import dan200.computercraft.shared.peripheral.common.ItemCable;

/**
 * Cable item selected when ForgeMultipart compatibility is active. It keeps the block item registry name and metadata
 * semantics while placing multipart cable and modem parts through FMP, falling back to the existing block placement and
 * upgrade behavior when FMP placement is rejected.
 */
public class FmpItemCable extends ItemCable implements TItemMultiPart {

    private static final ThreadLocal<PlacementContext> s_placementContext = new ThreadLocal<>();

    public FmpItemCable(Block block) {
        super(block);
    }

    @Override
    public boolean onItemUse(ItemStack stack, EntityPlayer player, World world, int x, int y, int z, int side,
        float hitX, float hitY, float hitZ) {
        if (FmpCompat.isActive() && world != null && player != null) {
            PlacementContext previous = s_placementContext.get();
            s_placementContext.set(new PlacementContext(x, y, z, side));
            try {
                if (JItemMultiPart.onItemUse(this, stack, player, world, x, y, z, side, hitX, hitY, hitZ)) {
                    return true;
                }
            } finally {
                if (previous == null) {
                    s_placementContext.remove();
                } else {
                    s_placementContext.set(previous);
                }
            }
        }
        return super.onItemUse(stack, player, world, x, y, z, side, hitX, hitY, hitZ);
    }

    @Override
    public TMultiPart newPart(ItemStack item, EntityPlayer player, World world, BlockCoord pos, int side,
        Vector3 vhit) {
        if (item == null || pos == null) {
            return null;
        }
        PeripheralType type = this.getPeripheralType(item);
        if (type == PeripheralType.Cable) {
            return new PartCable();
        }
        if (type != PeripheralType.WiredModem) {
            return null;
        }

        int direction = this.resolveModemDirection(world, pos, side);
        if (direction < 0) {
            return null;
        }
        return new PartModem(direction);
    }

    private int resolveModemDirection(World world, BlockCoord pos, int side) {
        if (world == null || side < 0 || side >= 6) {
            return -1;
        }
        PlacementContext context = s_placementContext.get();
        if (context != null) {
            boolean sameBlock = pos.x == context.x && pos.y == context.y && pos.z == context.z;
            int direction = sameBlock ? side : Facing.oppositeSide[side];
            return isSupport(world, pos, direction) ? direction : -1;
        }

        // Direct callers (including previews and tests) do not have click context. Pick whichever adjacent block can
        // support a wall modem, preferring the standard offset-block placement.
        int offsetDirection = Facing.oppositeSide[side];
        if (isSupport(world, pos, offsetDirection)) {
            return offsetDirection;
        }
        return isSupport(world, pos, side) ? side : -1;
    }

    private static boolean isSupport(World world, BlockCoord pos, int direction) {
        int sx = pos.x + Facing.offsetsXForSide[direction];
        int sy = pos.y + Facing.offsetsYForSide[direction];
        int sz = pos.z + Facing.offsetsZForSide[direction];
        if (sy < 0 || sy >= world.getHeight()) {
            return false;
        }
        return world.isSideSolid(sx, sy, sz, ForgeDirection.getOrientation(Facing.oppositeSide[direction]));
    }

    private static final class PlacementContext {

        final int x;
        final int y;
        final int z;
        final int side;

        PlacementContext(int x, int y, int z, int side) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.side = side;
        }
    }
}
