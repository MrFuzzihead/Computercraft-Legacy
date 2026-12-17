package dan200.computercraft.compat.fmp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import net.minecraft.client.particle.EffectRenderer;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.Facing;
import net.minecraft.util.IIcon;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;

import codechicken.lib.data.MCDataInput;
import codechicken.lib.data.MCDataOutput;
import codechicken.lib.raytracer.IndexedCuboid6;
import codechicken.lib.vec.Cuboid6;
import codechicken.lib.vec.Vector3;
import codechicken.multipart.IconHitEffects;
import codechicken.multipart.JCuboidPart;
import codechicken.multipart.JIconHitEffects;
import codechicken.multipart.JNormalOcclusion;
import codechicken.multipart.NormalOcclusionTest;
import codechicken.multipart.PartMap;
import codechicken.multipart.TMultiPart;
import codechicken.multipart.TSlottedPart;
import codechicken.multipart.TileMultipart;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.shared.peripheral.PeripheralType;
import dan200.computercraft.shared.peripheral.common.PeripheralItemFactory;
import dan200.computercraft.shared.peripheral.modem.IWiredNode;
import dan200.computercraft.shared.peripheral.modem.TileCableBridge;
import dan200.computercraft.shared.peripheral.modem.WiredNodes;
import dan200.computercraft.shared.peripheral.modem.WiredPacket;

/**
 * ForgeMultipart cable part matching the center-slot cable portion of the {@code CC-Cable} block.
 *
 * <p>
 * The part occupies {@link PartMap#CENTER} (slot 6). It is a conduit node in the shared wired graph; a co-located
 * {@link PartModem} joins it through a cost-0 internal edge. Arm visibility uses the same occlusion-probe concept as
 * CCTweaks: the part temporarily returns an arm occlusion box and asks {@code tile().canReplacePart(this, this)} so a
 * cover or microblock in the way suppresses that connection.
 * </p>
 */
public class PartCable extends JCuboidPart implements TSlottedPart, JNormalOcclusion, JIconHitEffects, IWiredNode {

    public static final String TYPE = "computercraft:cable";

    public static final double MIN = 0.375;
    public static final double MAX = 0.625;

    /** Set only while probing occlusion for one direction; -1 outside a probe. */
    private int m_connectionTestSide = -1;
    private int m_connectionMask = 0;
    private String m_label;
    private boolean m_destroyed = false;
    /** Virtual bridge edges attached to this node. Server-thread only; never persisted. */
    private final List<TileCableBridge> m_bridges = new ArrayList<>();
    /** Synced bitmask of faces that should render an arm toward a bridged non-cable block. */
    private int m_visibleBridgeFaces = 0;

    public PartCable() {}

    public String getLabel() {
        return this.m_label != null && this.m_label.length() > 0 ? this.m_label : null;
    }

    public void setLabel(String label) {
        this.m_label = label;
    }

    public int getConnectionMask() {
        return this.m_connectionMask;
    }

    @Override
    public String getType() {
        return TYPE;
    }

    @Override
    public int getSlotMask() {
        return 1 << PartMap.CENTER.i;
    }

    // ---------------------------------------------------------------------
    // Geometry, occlusion, rendering
    // ---------------------------------------------------------------------

    public static Cuboid6 centerBox() {
        return new Cuboid6(MIN, MIN, MIN, MAX, MAX, MAX);
    }

    public static Cuboid6 armBox(int side) {
        switch (side) {
            case 0:
            default:
                return new Cuboid6(MIN, 0.0, MIN, MAX, MIN, MAX);
            case 1:
                return new Cuboid6(MIN, MAX, MIN, MAX, 1.0, MAX);
            case 2:
                return new Cuboid6(MIN, MIN, 0.0, MAX, MAX, MIN);
            case 3:
                return new Cuboid6(MIN, MIN, MAX, MAX, MAX, 1.0);
            case 4:
                return new Cuboid6(0.0, MIN, MIN, MIN, MAX, MAX);
            case 5:
                return new Cuboid6(MAX, MIN, MIN, 1.0, MAX, MAX);
        }
    }

    @Override
    public boolean occlusionTest(TMultiPart npart) {
        return NormalOcclusionTest.apply(this, npart) && super.occlusionTest(npart);
    }

    @Override
    public Iterable<Cuboid6> getOcclusionBoxes() {
        if (this.m_connectionTestSide >= 0 && this.m_connectionTestSide < 6) {
            if (this.tile() == null) {
                return Collections.emptyList();
            }
            return Collections.singletonList(armBox(this.m_connectionTestSide));
        }
        return Collections.singletonList(centerBox());
    }

    public boolean hasRenderArm(int side) {
        if (!this.canConnect(side)) {
            return false;
        }
        if (this.hasCoLocatedModemOnSide(side)) {
            return true;
        }
        if (this.isBridgeFaceVisible(side)) {
            return true;
        }
        return this.neighborIsCable(side);
    }

    /**
     * Whether this cable should render an arm toward the given side because a bridged non-cable block was made
     * visible there. Unlike {@link #canConnect(int)}, this never affects traversal.
     */
    public boolean isBridgeFaceVisible(int side) {
        return side >= 0 && side < 6 && (this.m_visibleBridgeFaces & (1 << side)) != 0;
    }

    private boolean neighborIsCable(int side) {
        World world = this.world();
        if (world == null) {
            return false;
        }
        int nx = this.x() + Facing.offsetsXForSide[side];
        int ny = this.y() + Facing.offsetsYForSide[side];
        int nz = this.z() + Facing.offsetsZForSide[side];
        if (ny < 0 || ny >= world.getHeight() || !world.blockExists(nx, ny, nz)) {
            return false;
        }
        return WiredNodes.isCable(world, nx, ny, nz);
    }

    protected boolean hasCoLocatedModemOnSide(int side) {
        TileMultipart tile = this.tile();
        if (tile == null) {
            return false;
        }
        TMultiPart face = tile.partMap(side);
        if (face instanceof PartModem) {
            return ((PartModem) face).getDirection() == side;
        }
        if (face instanceof PartModemWithCableIntermediate) {
            return ((PartModemWithCableIntermediate) face).getModemDirection() == side;
        }
        return false;
    }

    @Override
    public Cuboid6 getBounds() {
        Cuboid6 bounds = centerBox();
        if (this.tile() != null) {
            for (int side = 0; side < 6; side++) {
                if (this.hasRenderArm(side)) {
                    bounds.enclose(armBox(side));
                }
            }
        }
        return bounds;
    }

    @Override
    public Iterable<IndexedCuboid6> getSubParts() {
        List<IndexedCuboid6> parts = new ArrayList<>(7);
        parts.add(new IndexedCuboid6(PartMap.CENTER.i, centerBox()));
        if (this.tile() != null) {
            for (int side = 0; side < 6; side++) {
                if (this.hasRenderArm(side)) {
                    parts.add(new IndexedCuboid6(side, armBox(side)));
                }
            }
        }
        return parts;
    }

    @Override
    @SideOnly(Side.CLIENT)
    public IIcon getBrokenIcon(int side) {
        return TileCableIcons.cableIcon(side);
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void addHitEffects(MovingObjectPosition hit, EffectRenderer effectRenderer) {
        IconHitEffects.addHitEffects(this, hit, effectRenderer);
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void addDestroyEffects(MovingObjectPosition hit, EffectRenderer effectRenderer) {
        IconHitEffects.addDestroyEffects(this, effectRenderer);
    }

    @SideOnly(Side.CLIENT)
    @Override
    public boolean renderStatic(Vector3 pos, int pass) {
        if (pass != 0 || this.world() == null) {
            return false;
        }
        FmpCableRenderer.draw(this);
        return true;
    }

    @Override
    public void drawBreaking(RenderBlocks renderBlocks) {
        super.drawBreaking(renderBlocks);
    }

    // ---------------------------------------------------------------------
    // Drops and hardness
    // ---------------------------------------------------------------------

    @Override
    public Iterable<ItemStack> getDrops() {
        ItemStack stack = PeripheralItemFactory.create(PeripheralType.Cable, this.getLabel(), 1);
        return stack != null ? Collections.singletonList(stack) : Collections.<ItemStack>emptyList();
    }

    @Override
    public ItemStack pickItem(MovingObjectPosition hit) {
        return PeripheralItemFactory.create(PeripheralType.Cable, this.getLabel(), 1);
    }

    @Override
    public float getStrength(MovingObjectPosition hit, EntityPlayer player) {
        World world = this.world();
        if (world != null && player != null && ComputerCraft.Blocks.cable != null) {
            return ComputerCraft.Blocks.cable
                .getPlayerRelativeBlockHardness(player, world, this.x(), this.y(), this.z()) * 30.0F;
        }
        return 1.5F;
    }

    // ---------------------------------------------------------------------
    // Lifecycle and connection state
    // ---------------------------------------------------------------------

    @Override
    public void onAdded() {
        super.onAdded();
    }

    @Override
    public void onWorldJoin() {
        this.m_destroyed = false;
        this.rebuildConnections();
        if (this.world() != null && !this.world().isRemote) {
            WiredNodes.notifyNetworkChanged(this);
        }
    }

    @Override
    public void onWorldSeparate() {
        this.m_destroyed = true;
        this.detachBridges();
        if (this.world() != null && !this.world().isRemote) {
            WiredNodes.notifyNetworkChanged(this);
        }
        this.m_connectionMask = 0;
        this.m_visibleBridgeFaces = 0;
    }

    @Override
    public boolean doesTick() {
        return false;
    }

    @Override
    public void onPartChanged(TMultiPart part) {
        boolean changed = this.rebuildConnections();
        if (changed && this.tile() != null && this.world() != null && this.world().isRemote) {
            this.tile()
                .markRender();
        }
        if (this.world() != null && !this.world().isRemote) {
            WiredNodes.notifyNetworkChanged(this);
        }
    }

    @Override
    public void onNeighborChanged() {
        boolean changed = this.rebuildConnections();
        if (changed && this.tile() != null && this.world() != null && this.world().isRemote) {
            this.tile()
                .markRender();
        }
        if (this.world() != null && !this.world().isRemote) {
            WiredNodes.notifyNetworkChanged(this);
        }
    }

    /**
     * Recomputes which faces are not blocked by another part in the same block. Returns true when the mask changed.
     */
    protected boolean rebuildConnections() {
        int mask = 0;
        TileMultipart tile = this.tile();
        if (tile != null && !this.m_destroyed) {
            for (int side = 0; side < 6; side++) {
                if (this.hasCoLocatedModemOnSide(side)) {
                    // The wall modem on this face is part of the cable block, not an occluder. The cable arm must
                    // reach the modem instead of being suppressed by the modem's own occlusion box.
                    mask |= 1 << side;
                    continue;
                }
                this.m_connectionTestSide = side;
                boolean allowed;
                try {
                    allowed = tile.canReplacePart(this, this);
                } catch (Throwable ignored) {
                    // If another part's occlusion check fails, keep the cable usable rather than rejecting it.
                    allowed = true;
                }
                if (allowed) {
                    mask |= 1 << side;
                }
            }
            this.m_connectionTestSide = -1;
        }
        boolean changed = mask != this.m_connectionMask;
        this.m_connectionMask = mask;
        return changed;
    }

    @Override
    public void writeDesc(MCDataOutput packet) {
        packet.writeByte(this.m_connectionMask & 0x3F);
        packet.writeByte(this.m_visibleBridgeFaces & 0x3F);
        packet.writeBoolean(this.m_label != null);
        if (this.m_label != null) {
            packet.writeString(this.m_label);
        }
    }

    @Override
    public void readDesc(MCDataInput packet) {
        this.m_connectionMask = packet.readByte() & 0x3F;
        this.m_visibleBridgeFaces = packet.readByte() & 0x3F;
        this.m_label = packet.readBoolean() ? packet.readString() : null;
    }

    @Override
    public void save(NBTTagCompound tag) {
        if (this.m_label != null && this.m_label.length() > 0) {
            tag.setString("label", this.m_label);
        }
    }

    @Override
    public void load(NBTTagCompound tag) {
        this.m_label = tag.hasKey("label") ? tag.getString("label") : null;
        this.m_destroyed = false;
    }

    // ---------------------------------------------------------------------
    // IWiredNode
    // ---------------------------------------------------------------------

    @Override
    public World getWorld() {
        return this.world();
    }

    @Override
    public int getX() {
        TileMultipart tile = this.tile();
        return tile != null ? tile.xCoord : 0;
    }

    @Override
    public int getY() {
        TileMultipart tile = this.tile();
        return tile != null ? tile.yCoord : 0;
    }

    @Override
    public int getZ() {
        TileMultipart tile = this.tile();
        return tile != null ? tile.zCoord : 0;
    }

    @Override
    public boolean isNodeDestroyed() {
        return this.m_destroyed;
    }

    @Override
    public boolean isNodeValid() {
        if (this.m_destroyed) {
            return false;
        }
        TileMultipart tile = this.tile();
        if (tile == null || tile.isInvalid()) {
            return false;
        }
        World world = tile.getWorldObj();
        if (world == null) {
            return false;
        }
        int y = tile.yCoord;
        if (y < 0 || y >= world.getHeight()) {
            return false;
        }
        return world.blockExists(tile.xCoord, y, tile.zCoord);
    }

    @Override
    public boolean isConduit() {
        return this.isNodeValid();
    }

    @Override
    public boolean canConnect(int direction) {
        if (direction < 0 || direction >= 6 || !this.isConduit()) {
            return false;
        }
        if (this.hasCoLocatedModemOnSide(direction)) {
            return true;
        }
        return (this.m_connectionMask & (1 << direction)) != 0;
    }

    @Override
    public void addBridge(TileCableBridge bridge) {
        if (!this.m_bridges.contains(bridge)) {
            this.m_bridges.add(bridge);
            this.recomputeVisibleBridgeFaces();
        }
    }

    @Override
    public void removeBridge(TileCableBridge bridge) {
        if (this.m_bridges.remove(bridge)) {
            this.recomputeVisibleBridgeFaces();
        }
    }

    private void recomputeVisibleBridgeFaces() {
        int mask = TileCableBridge.collectVisibleFaceMask(this, this.m_bridges);
        if (mask == this.m_visibleBridgeFaces) {
            return;
        }
        this.m_visibleBridgeFaces = mask;
        if (this.world() != null && !this.world().isRemote && this.tile() != null) {
            this.sendDescUpdate();
        }
    }

    @Override
    public void getBridgeNeighbors(List<IWiredNode> out) {
        TileCableBridge.collectBridgeNeighbors(this, this.m_bridges, out);
    }

    private void detachBridges() {
        TileCableBridge.detachAll(this.m_bridges);
    }

    @Override
    public void getInternalNeighbors(List<IWiredNode> out) {
        TileMultipart tile = this.tile();
        if (tile == null) {
            return;
        }
        for (TMultiPart part : tile.jPartList()) {
            if (part instanceof PartModem && part != this) {
                out.add((PartModem) part);
            }
        }
    }

    @Override
    public void markNetworkChanged() {
        // The cable node holds no cached peripheral or receiver state.
    }

    @Override
    public boolean canExposePeripheral() {
        return false;
    }

    @Override
    public void refreshLocalPeripheral() {}

    @Override
    public void collectLocalPeripherals(Map<String, IPeripheral> peripherals) {}

    @Override
    public String getLocalPeripheralNameForSide(int side) {
        return null;
    }

    @Override
    public void onNetworkPeripheralsChanged(Map<String, IPeripheral> peripherals) {}

    @Override
    public Map<String, IPeripheral> getNetworkPeripherals() {
        return Collections.emptyMap();
    }

    @Override
    public void receivePacket(WiredPacket packet, int distanceTravelled) {}

    @Override
    public void invalidateConvertedTile() {
        // The source TileCable drops nothing when FMP replaces its block; no transfer is needed here.
    }
}
