package dan200.computercraft.compat.fmp;

import net.minecraft.block.Block;
import net.minecraft.util.Facing;
import net.minecraft.util.IIcon;
import net.minecraft.world.IBlockAccess;

import codechicken.lib.vec.Cuboid6;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dan200.computercraft.ComputerCraft;
import dan200.computercraft.client.render.FixedRenderBlocks;

/** Static world renderer for {@link PartModem}. */
@SideOnly(Side.CLIENT)
final class FmpModemRenderer {

    private static ModemRenderBlocks s_renderBlocks;

    private FmpModemRenderer() {}

    static void draw(PartModem part) {
        if (part.world() == null || ComputerCraft.Blocks.cable == null) {
            return;
        }
        if (s_renderBlocks == null) {
            s_renderBlocks = new ModemRenderBlocks();
        }
        s_renderBlocks.draw(part);
    }

    private static final class ModemRenderBlocks extends FixedRenderBlocks {

        private PartModem m_part;

        void draw(PartModem part) {
            this.m_part = part;
            IBlockAccess world = part.world();
            int x = part.x();
            int y = part.y();
            int z = part.z();
            Block block = ComputerCraft.Blocks.cable;
            this.setWorld(world);

            Cuboid6 bounds = part.getBounds();
            this.setRenderBounds(bounds.min.x, bounds.min.y, bounds.min.z, bounds.max.x, bounds.max.y, bounds.max.z);
            this.renderStandardBlock(block, x, y, z);
            this.m_part = null;
        }

        @Override
        public IIcon getBlockIcon(Block block, IBlockAccess world, int x, int y, int z, int side) {
            PartModem part = this.m_part;
            if (part == null) {
                return TileCableIcons.modemFace(0);
            }
            int dir = part.getDirection();
            int anim = part.getAnim();
            if (side == dir) {
                return TileCableIcons.modemSide(anim);
            } else if (dir == 0 || dir == 1 || side == Facing.oppositeSide[dir]) {
                return TileCableIcons.modemFace(anim);
            } else if (side == 2 || side == 5) {
                return TileCableIcons.modemSide(anim);
            }
            return TileCableIcons.modemFace(anim);
        }
    }
}
