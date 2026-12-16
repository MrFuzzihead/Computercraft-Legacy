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

/** Static world renderer for {@link PartCable} and the cable half of {@link PartModemWithCableIntermediate}. */
@SideOnly(Side.CLIENT)
final class FmpCableRenderer {

    private static CableRenderBlocks s_renderBlocks;

    private FmpCableRenderer() {}

    static void draw(PartCable part) {
        if (part.world() == null || ComputerCraft.Blocks.cable == null) {
            return;
        }
        if (s_renderBlocks == null) {
            s_renderBlocks = new CableRenderBlocks();
        }
        s_renderBlocks.draw(part);
    }

    private static final class CableRenderBlocks extends FixedRenderBlocks {

        private PartCable m_part;

        void draw(PartCable part) {
            this.m_part = part;
            IBlockAccess world = part.world();
            int x = part.x();
            int y = part.y();
            int z = part.z();
            Block block = ComputerCraft.Blocks.cable;
            this.setWorld(world);

            this.setRenderBounds(
                PartCable.MIN,
                PartCable.MIN,
                PartCable.MIN,
                PartCable.MAX,
                PartCable.MAX,
                PartCable.MAX);
            this.renderStandardBlock(block, x, y, z);

            for (int side = 0; side < 6; side++) {
                if (!part.hasRenderArm(side)) {
                    continue;
                }
                Cuboid6 arm = PartCable.armBox(side);
                this.setRenderBounds(arm.min.x, arm.min.y, arm.min.z, arm.max.x, arm.max.y, arm.max.z);
                this.renderStandardBlock(block, x, y, z);
            }
            this.m_part = null;
        }

        @Override
        public IIcon getBlockIcon(Block block, IBlockAccess world, int x, int y, int z, int side) {
            int dir = -1;
            PartCable part = this.m_part;
            if (part != null && part.tile() != null) {
                if (part.hasRenderArm(4) || part.hasRenderArm(5)) {
                    dir = 4;
                }
                if (part.hasRenderArm(0) || part.hasRenderArm(1)) {
                    dir = dir == -1 ? 0 : -2;
                }
                if (part.hasRenderArm(2) || part.hasRenderArm(3)) {
                    dir = dir == -1 ? 2 : -2;
                }
            }
            if (dir == -1) {
                dir = 2;
            }

            if (dir < 0 || (side != dir && side != Facing.oppositeSide[dir])) {
                return TileCableIcons.cableSideIcon();
            }
            return TileCableIcons.cableCoreIcon();
        }
    }
}
