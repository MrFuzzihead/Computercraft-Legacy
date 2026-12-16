package dan200.computercraft.compat.fmp;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;

import codechicken.lib.data.MCDataInput;
import codechicken.lib.data.MCDataOutput;
import codechicken.lib.raytracer.IndexedCuboid6;
import codechicken.lib.vec.BlockCoord;
import codechicken.lib.vec.Cuboid6;
import codechicken.lib.vec.Vector3;
import codechicken.multipart.TileMultipart;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.shared.peripheral.PeripheralType;
import dan200.computercraft.shared.peripheral.common.PeripheralItemFactory;
import dan200.computercraft.shared.peripheral.modem.IWiredNode;

/**
 * Transitional converter part representing a {@code WiredModemWithCable} block. It occupies the cable center slot and
 * the modem face slot for one scheduled tick, then splits into separate {@link PartModem} and {@link PartCable} parts
 * while preserving the modem's direction, label, access flag, and peripheral id.
 */
public class PartModemWithCableIntermediate extends PartCable {

    public static final String TYPE = "computercraft:wired_modem_cable";

    private final PartModem m_modem = new PartModem();

    public PartModemWithCableIntermediate() {}

    public int getModemDirection() {
        return this.m_modem.getDirection();
    }

    public PartModem getModemPart() {
        return this.m_modem;
    }

    public void configureModem(int direction, boolean accessAllowed, int attachedPeripheralID, String label) {
        this.m_modem.setDirection(direction);
        this.m_modem.setLabel(label);
        this.m_modem.restoreState(accessAllowed, attachedPeripheralID);
    }

    @Override
    public String getType() {
        return TYPE;
    }

    @Override
    public int getSlotMask() {
        return super.getSlotMask() | (1 << this.m_modem.getDirection());
    }

    @Override
    public boolean doesTick() {
        // Splitting uses scheduleTick/scheduledTick, not the regular TMultiPart.update path.
        return false;
    }

    @Override
    public void bind(TileMultipart tile) {
        super.bind(tile);
        if (this.m_modem != null) {
            this.m_modem.bind(tile);
        }
    }

    @Override
    public Iterable<Cuboid6> getOcclusionBoxes() {
        List<Cuboid6> boxes = new ArrayList<>(2);
        for (Cuboid6 box : super.getOcclusionBoxes()) {
            boxes.add(box);
        }
        boxes.add(this.m_modem.getBounds());
        return boxes;
    }

    @Override
    public Iterable<IndexedCuboid6> getSubParts() {
        List<IndexedCuboid6> parts = new ArrayList<>(8);
        for (IndexedCuboid6 part : super.getSubParts()) {
            parts.add(part);
        }
        parts.add(new IndexedCuboid6(this.m_modem.getDirection(), this.m_modem.getBounds()));
        return parts;
    }

    @Override
    public Cuboid6 getBounds() {
        return super.getBounds().copy()
            .enclose(this.m_modem.getBounds());
    }

    public IPeripheral getPeripheral(int side) {
        return this.m_modem.getPeripheral(side);
    }

    @Override
    public Iterable<ItemStack> getDrops() {
        List<ItemStack> drops = new ArrayList<>(2);
        ItemStack modem = PeripheralItemFactory.create(PeripheralType.WiredModem, this.m_modem.getLabel(), 1);
        if (modem != null) {
            drops.add(modem);
        }
        ItemStack cable = PeripheralItemFactory.create(PeripheralType.Cable, this.getLabel(), 1);
        if (cable != null) {
            drops.add(cable);
        }
        return drops;
    }

    @Override
    public ItemStack pickItem(MovingObjectPosition hit) {
        return PeripheralItemFactory.create(PeripheralType.WiredModem, this.m_modem.getLabel(), 1);
    }

    @Override
    public void onAdded() {
        super.onAdded();
        if (this.world() != null && !this.world().isRemote) {
            this.scheduleTick(0);
        }
    }

    @Override
    public void onWorldJoin() {
        super.onWorldJoin();
        this.m_modem.onWorldJoin();
    }

    @Override
    public void onWorldSeparate() {
        super.onWorldSeparate();
        this.m_modem.onWorldSeparate();
        this.m_modem.tile_$eq(null);
    }

    @Override
    public void onNeighborChanged() {
        super.onNeighborChanged();
    }

    @Override
    public void getInternalNeighbors(List<IWiredNode> out) {
        super.getInternalNeighbors(out);
        if (this.m_modem != null && this.m_modem.isNodeValid() && !out.contains(this.m_modem)) {
            out.add(this.m_modem);
        }
    }

    @Override
    @SideOnly(Side.CLIENT)
    public boolean renderStatic(Vector3 pos, int pass) {
        boolean rendered = super.renderStatic(pos, pass);
        if (rendered) {
            this.m_modem.renderStatic(pos, pass);
        }
        return rendered;
    }

    @Override
    public void scheduledTick() {
        if (this.world() == null || this.world().isRemote) {
            return;
        }
        TileMultipart tile = this.tile();
        if (tile == null) {
            return;
        }

        int direction = this.m_modem.getDirection();
        boolean access = this.m_modem.isPeripheralAccessAllowed();
        int peripheralID = this.m_modem.getAttachedPeripheralID();
        String modemLabel = this.m_modem.getLabel();
        String cableLabel = this.getLabel();
        int x = this.x();
        int y = this.y();
        int z = this.z();
        World world = this.world();

        PartModem newModem = new PartModem(direction);
        newModem.setLabel(modemLabel);
        newModem.restoreState(access, peripheralID);

        PartCable newCable = new PartCable();
        newCable.setLabel(cableLabel);

        // Remove the intermediate first, then install the two real parts at the same position.
        tile.remPart(this);
        TileMultipart.addPart(world, new BlockCoord(x, y, z), newModem);
        TileMultipart.addPart(world, new BlockCoord(x, y, z), newCable);
    }

    @Override
    public void writeDesc(MCDataOutput packet) {
        super.writeDesc(packet);
        this.m_modem.writeDesc(packet);
    }

    @Override
    public void readDesc(MCDataInput packet) {
        super.readDesc(packet);
        this.m_modem.readDesc(packet);
    }

    @Override
    public void save(NBTTagCompound tag) {
        super.save(tag);
        NBTTagCompound modemTag = new NBTTagCompound();
        this.m_modem.save(modemTag);
        tag.setTag("modem", modemTag);
    }

    @Override
    public void load(NBTTagCompound tag) {
        super.load(tag);
        if (tag.hasKey("modem")) {
            this.m_modem.load(tag.getCompoundTag("modem"));
        }
    }

    @Override
    public void invalidateConvertedTile() {
        // Copied state is held in the contained modem; the source TileCable drops nothing when FMP replaces it.
    }
}
