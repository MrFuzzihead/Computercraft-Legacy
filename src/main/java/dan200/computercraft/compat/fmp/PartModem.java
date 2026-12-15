package dan200.computercraft.compat.fmp;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

import net.minecraft.client.particle.EffectRenderer;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.Facing;
import net.minecraft.util.IIcon;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import codechicken.lib.data.MCDataInput;
import codechicken.lib.data.MCDataOutput;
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
import dan200.computercraft.shared.peripheral.modem.INetwork;
import dan200.computercraft.shared.peripheral.modem.IReceiver;
import dan200.computercraft.shared.peripheral.modem.IWiredModemHost;
import dan200.computercraft.shared.peripheral.modem.IWiredNode;
import dan200.computercraft.shared.peripheral.modem.ModemState;
import dan200.computercraft.shared.peripheral.modem.TileCable;
import dan200.computercraft.shared.peripheral.modem.WiredNodes;
import dan200.computercraft.shared.peripheral.modem.WiredPacket;
import dan200.computercraft.shared.util.IDAssigner;
import dan200.computercraft.shared.util.PeripheralUtil;

/**
 * ForgeMultipart wall modem part matching the modem portion of the {@code CC-Cable} block.
 *
 * <p>
 * It occupies the face slot matching its direction and exposes its modem peripheral only on that face. The part is a
 * non-conduit wired node; it joins the network through the co-located {@link PartCable} at cost 0, so a bare
 * {@code PartModem} behaves like a bare wall modem block (local only, no network peripheral exposure).
 * </p>
 */
public class PartModem extends JCuboidPart
    implements TSlottedPart, JNormalOcclusion, JIconHitEffects, IWiredNode, IWiredModemHost, INetwork {

    public static final String TYPE = "computercraft:wired_modem";

    private int m_direction;
    private String m_label;
    private boolean m_peripheralAccessAllowed = false;
    private int m_attachedPeripheralID = -1;
    private int m_anim = 0;
    private boolean m_destroyed = false;

    private final ModemState m_modemState = new ModemState();
    private TileCable.Peripheral m_peripheral;

    private final Map<Integer, Set<IReceiver>> m_receivers = new HashMap<>();
    private final Queue<WiredPacket> m_transmitQueue = new ArrayDeque<>();
    private final Map<String, IPeripheral> m_peripheralsByName = new HashMap<>();
    private final Set<TileCable.Peripheral> m_attachedPeripherals = new HashSet<>();
    private boolean m_peripheralsKnown = false;

    private volatile IPeripheral m_localPeripheral;
    private volatile String m_localPeripheralName;
    private volatile boolean m_localPeripheralDirty = true;

    public PartModem() {
        this(2);
    }

    public PartModem(int direction) {
        this.m_direction = clampDirection(direction);
    }

    private static int clampDirection(int direction) {
        return direction >= 0 && direction < 6 ? direction : 2;
    }

    public String getLabel() {
        return this.m_label != null && this.m_label.length() > 0 ? this.m_label : null;
    }

    public void setLabel(String label) {
        this.m_label = label;
    }

    public int getDirection() {
        return this.m_direction;
    }

    public void setDirection(int direction) {
        this.m_direction = clampDirection(direction);
    }

    public int getAnim() {
        return this.m_anim;
    }

    public boolean isPeripheralAccessAllowed() {
        return this.m_peripheralAccessAllowed;
    }

    public int getAttachedPeripheralID() {
        return this.m_attachedPeripheralID;
    }

    /** Restores persisted access/id state copied during conversion or part splitting. */
    public void restoreState(boolean accessAllowed, int attachedPeripheralID) {
        this.m_peripheralAccessAllowed = accessAllowed;
        this.m_attachedPeripheralID = attachedPeripheralID;
        this.m_localPeripheralDirty = true;
        this.m_localPeripheral = null;
        this.m_localPeripheralName = null;
    }

    @Override
    public String getType() {
        return TYPE;
    }

    @Override
    public int getSlotMask() {
        return 1 << this.m_direction;
    }

    // ---------------------------------------------------------------------
    // Geometry, occlusion, rendering
    // ---------------------------------------------------------------------

    @Override
    public Cuboid6 getBounds() {
        switch (this.m_direction) {
            case 0:
            default:
                return new Cuboid6(0.125, 0.0, 0.125, 0.875, 0.1875, 0.875);
            case 1:
                return new Cuboid6(0.125, 0.8125, 0.125, 0.875, 1.0, 0.875);
            case 2:
                return new Cuboid6(0.125, 0.125, 0.0, 0.875, 0.875, 0.1875);
            case 3:
                return new Cuboid6(0.125, 0.125, 0.8125, 0.875, 0.875, 1.0);
            case 4:
                return new Cuboid6(0.0, 0.125, 0.125, 0.1875, 0.875, 0.875);
            case 5:
                return new Cuboid6(0.8125, 0.125, 0.125, 1.0, 0.875, 0.875);
        }
    }

    @Override
    public Iterable<Cuboid6> getOcclusionBoxes() {
        return Collections.singletonList(this.getBounds());
    }

    @Override
    public boolean occlusionTest(TMultiPart npart) {
        return NormalOcclusionTest.apply(this, npart) && super.occlusionTest(npart);
    }

    @Override
    @SideOnly(Side.CLIENT)
    public IIcon getBrokenIcon(int side) {
        return TileCableIcons.modemFace(this.m_anim);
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
        FmpModemRenderer.draw(this);
        return true;
    }

    // ---------------------------------------------------------------------
    // Peripheral and activation
    // ---------------------------------------------------------------------

    public IPeripheral getPeripheral(int side) {
        return side == this.m_direction ? this.getModem() : null;
    }

    private TileCable.Peripheral getModem() {
        if (this.m_peripheral == null) {
            this.m_peripheral = TileCable.Peripheral.create(this, -1, this.m_modemState);
        }
        return this.m_peripheral;
    }

    @Override
    public boolean activate(EntityPlayer player, MovingObjectPosition hit, ItemStack item) {
        if (player == null || player.isSneaking()) {
            return false;
        }
        if (this.world() == null) {
            return false;
        }
        if (this.world().isRemote) {
            return this.canExposePeripheral();
        }
        if (!this.canExposePeripheral()) {
            return false;
        }

        String oldPeriphName = this.getConnectedPeripheralName();
        this.togglePeripheralAccess();
        String periphName = this.getConnectedPeripheralName();
        if (!java.util.Objects.equals(periphName, oldPeriphName)) {
            if (oldPeriphName != null) {
                player.addChatMessage(
                    new ChatComponentTranslation(
                        "gui.computercraft:wired_modem.peripheral_disconnected",
                        new Object[] { oldPeriphName }));
            }
            if (periphName != null) {
                player.addChatMessage(
                    new ChatComponentTranslation(
                        "gui.computercraft:wired_modem.peripheral_connected",
                        new Object[] { periphName }));
            }
            this.syncState();
            return true;
        }
        return false;
    }

    public void togglePeripheralAccess() {
        if (!this.m_peripheralAccessAllowed) {
            this.m_peripheralAccessAllowed = true;
            this.refreshLocalPeripheral();
            if (this.m_localPeripheral == null) {
                this.m_peripheralAccessAllowed = false;
                this.updateAnim();
                return;
            }
        } else {
            this.m_peripheralAccessAllowed = false;
            this.refreshLocalPeripheral();
        }
        this.updateAnim();
        this.markDirtyAndSync();
        WiredNodes.notifyNetworkChanged(this);
    }

    private void syncState() {
        this.updateAnim();
        this.markDirtyAndSync();
    }

    private void markDirtyAndSync() {
        TileMultipart tile = this.tile();
        if (tile != null && this.world() != null && !this.world().isRemote) {
            tile.markDirty();
            this.sendDescUpdate();
        }
    }

    private int computeAnim() {
        int anim = 0;
        if (this.m_peripheral != null && this.m_peripheral.isActive()) {
            anim++;
        }
        if (this.m_peripheralAccessAllowed) {
            anim += 2;
        }
        return anim;
    }

    private void updateAnim() {
        int anim = this.computeAnim();
        if (anim != this.m_anim) {
            this.m_anim = anim;
        }
    }

    // ---------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------

    @Override
    public void onWorldJoin() {
        this.m_destroyed = false;
        this.m_localPeripheralDirty = true;
        this.m_peripheralsKnown = false;
        synchronized (this.m_peripheralsByName) {
            this.m_peripheralsByName.clear();
        }
        this.updateAnim();
        if (this.world() != null && !this.world().isRemote) {
            WiredNodes.notifyNetworkChanged(this);
        }
    }

    @Override
    public void onWorldSeparate() {
        this.m_destroyed = true;
        if (this.world() != null && !this.world().isRemote) {
            WiredNodes.notifyNetworkChanged(this);
        }

        // Tell any attached modem peripheral to detach its remote wrappers before dropping the cached map.
        this.onNetworkPeripheralsChanged(Collections.emptyMap());

        synchronized (this.m_receivers) {
            this.m_receivers.clear();
        }
        synchronized (this.m_transmitQueue) {
            this.m_transmitQueue.clear();
        }
        synchronized (this.m_attachedPeripherals) {
            this.m_attachedPeripherals.clear();
        }
        synchronized (this.m_peripheralsByName) {
            this.m_peripheralsByName.clear();
        }
        this.m_peripheralsKnown = false;
        this.m_localPeripheral = null;
        this.m_localPeripheralName = null;
        this.m_localPeripheralDirty = true;
        if (this.m_peripheral != null) {
            this.m_peripheral.destroy();
            this.m_peripheral = null;
        }
    }

    @Override
    public void onPartChanged(TMultiPart part) {
        if (this.world() != null && this.world().isRemote) {
            this.updateAnim();
            return;
        }

        if (!this.canExposePeripheral()) {
            // Losing the co-located cable detaches this modem from the network: drop access and all cached chat state.
            this.m_peripheralAccessAllowed = false;
            this.m_localPeripheralDirty = true;
            this.refreshLocalPeripheral();
            synchronized (this.m_peripheralsByName) {
                this.m_peripheralsByName.clear();
            }
            this.m_peripheralsKnown = false;
            this.onNetworkPeripheralsChanged(Collections.emptyMap());
            this.updateAnim();
            this.markDirtyAndSync();
        } else {
            this.m_localPeripheralDirty = true;
            this.m_peripheralsKnown = false;
        }
        if (this.world() != null && !this.world().isRemote) {
            WiredNodes.notifyNetworkChanged(this);
        }
    }

    @Override
    public void onNeighborChanged() {
        if (this.world() == null || this.world().isRemote) {
            return;
        }

        if (!this.isSupportValid()) {
            this.dropAndRemove();
            return;
        }

        this.m_localPeripheralDirty = true;
        WiredNodes.notifyNetworkChanged(this);
    }

    private boolean isSupportValid() {
        World world = this.world();
        if (world == null) {
            return false;
        }
        int dir = this.m_direction;
        int sx = this.x() + Facing.offsetsXForSide[dir];
        int sy = this.y() + Facing.offsetsYForSide[dir];
        int sz = this.z() + Facing.offsetsZForSide[dir];
        if (sy < 0 || sy >= world.getHeight() || !world.blockExists(sx, sy, sz)) {
            return false;
        }
        return world.isSideSolid(sx, sy, sz, ForgeDirection.getOrientation(Facing.oppositeSide[dir]));
    }

    private void dropAndRemove() {
        TileMultipart tile = this.tile();
        World world = this.world();
        if (tile == null || world == null) {
            return;
        }
        if (!world.isRemote) {
            for (ItemStack stack : this.getDrops()) {
                if (stack != null) {
                    TileMultipart.dropItem(stack, world, Vector3.fromTileEntityCenter(tile));
                }
            }
            tile.remPart(this);
        }
    }

    @Override
    public void update() {
        if (this.world() == null || this.world().isRemote || this.m_destroyed) {
            return;
        }

        if (this.m_localPeripheralDirty) {
            this.refreshLocalPeripheral();
        }

        if (!this.m_peripheralsKnown) {
            this.m_peripheralsKnown = true;
            this.findPeripherals();
        }

        synchronized (this.m_transmitQueue) {
            while (this.m_transmitQueue.peek() != null) {
                WiredPacket packet = this.m_transmitQueue.remove();
                if (packet != null) {
                    WiredNodes.dispatchPacket(this, packet);
                }
            }
        }

        if (this.m_peripheral != null && this.m_peripheral.pollChanged()) {
            this.updateAnim();
            this.markDirtyAndSync();
        }
    }

    @Override
    public boolean doesTick() {
        return true;
    }

    // ---------------------------------------------------------------------
    // Drops
    // ---------------------------------------------------------------------

    @Override
    public Iterable<ItemStack> getDrops() {
        ItemStack stack = PeripheralItemFactory.create(PeripheralType.WiredModem, this.getLabel(), 1);
        return stack != null ? Collections.singletonList(stack) : Collections.<ItemStack>emptyList();
    }

    @Override
    public ItemStack pickItem(MovingObjectPosition hit) {
        return PeripheralItemFactory.create(PeripheralType.WiredModem, this.getLabel(), 1);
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
    // NBT and description sync
    // ---------------------------------------------------------------------

    @Override
    public void save(NBTTagCompound tag) {
        tag.setInteger("dir", this.m_direction);
        tag.setBoolean("peripheralAccess", this.m_peripheralAccessAllowed);
        tag.setInteger("peripheralID", this.m_attachedPeripheralID);
        if (this.m_label != null && this.m_label.length() > 0) {
            tag.setString("label", this.m_label);
        }
    }

    @Override
    public void load(NBTTagCompound tag) {
        this.m_direction = clampDirection(tag.hasKey("dir") ? tag.getInteger("dir") : 2);
        this.m_peripheralAccessAllowed = tag.getBoolean("peripheralAccess");
        this.m_attachedPeripheralID = tag.hasKey("peripheralID") ? tag.getInteger("peripheralID") : -1;
        this.m_label = tag.hasKey("label") ? tag.getString("label") : null;
        this.m_destroyed = false;
        this.m_localPeripheralDirty = true;
        this.m_localPeripheral = null;
        this.m_localPeripheralName = null;
        this.m_peripheralsKnown = false;
    }

    @Override
    public void writeDesc(MCDataOutput packet) {
        packet.writeByte(this.m_direction);
        packet.writeByte(this.computeAnim());
        packet.writeBoolean(this.m_peripheralAccessAllowed);
    }

    @Override
    public void readDesc(MCDataInput packet) {
        this.m_direction = clampDirection(packet.readByte());
        this.m_anim = packet.readByte() & 3;
        this.m_peripheralAccessAllowed = packet.readBoolean();
        this.m_localPeripheralDirty = true;
    }

    @Override
    public void invalidateConvertedTile() {
        // State was copied into this fresh part; the source TileCable drops nothing when FMP replaces its block.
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
        return false;
    }

    @Override
    public boolean canConnect(int direction) {
        return false;
    }

    @Override
    public void getInternalNeighbors(List<IWiredNode> out) {
        TileMultipart tile = this.tile();
        if (tile == null) {
            return;
        }
        for (TMultiPart part : tile.jPartList()) {
            if (part instanceof PartCable && part != this) {
                out.add((PartCable) part);
            }
        }
    }

    @Override
    public void markNetworkChanged() {
        synchronized (this.m_peripheralsByName) {
            this.m_peripheralsKnown = false;
            this.m_localPeripheralDirty = true;
        }
    }

    @Override
    public boolean canExposePeripheral() {
        TileMultipart tile = this.tile();
        if (tile == null || this.m_destroyed) {
            return false;
        }
        return tile.partMap(PartMap.CENTER.i) instanceof PartCable;
    }

    @Override
    public void refreshLocalPeripheral() {
        this.m_localPeripheralDirty = false;

        IPeripheral peripheral = null;
        if (this.m_peripheralAccessAllowed && this.canExposePeripheral()) {
            World world = this.world();
            if (world != null) {
                int dir = this.m_direction;
                int px = this.x() + Facing.offsetsXForSide[dir];
                int py = this.y() + Facing.offsetsYForSide[dir];
                int pz = this.z() + Facing.offsetsZForSide[dir];
                if (world.blockExists(px, py, pz)) {
                    peripheral = PeripheralUtil.getPeripheral(world, px, py, pz, Facing.oppositeSide[dir]);
                }
            }
        }

        this.m_localPeripheral = peripheral;
        this.m_localPeripheralName = peripheral != null ? this.computeLocalPeripheralName(peripheral) : null;
    }

    private String computeLocalPeripheralName(IPeripheral peripheral) {
        String type = peripheral.getType();
        if (this.m_attachedPeripheralID < 0) {
            World world = this.world();
            if (world != null) {
                this.m_attachedPeripheralID = IDAssigner
                    .getNextIDFromFile(new File(ComputerCraft.getWorldDir(world), "computer/lastid_" + type + ".txt"));
            }
        }
        return type + "_" + this.m_attachedPeripheralID;
    }

    public String getConnectedPeripheralName() {
        return this.m_localPeripheralName;
    }

    protected IPeripheral getConnectedPeripheral() {
        return this.m_localPeripheral;
    }

    @Override
    public void collectLocalPeripherals(Map<String, IPeripheral> peripherals) {
        IPeripheral peripheral = this.m_localPeripheral;
        String name = this.m_localPeripheralName;
        if (peripheral != null && name != null) {
            peripherals.put(name, peripheral);
        }
    }

    private void findPeripherals() {
        Map<String, IPeripheral> newPeripherals = WiredNodes.collectNetworkPeripherals(this);
        synchronized (this.m_peripheralsByName) {
            this.m_peripheralsByName.clear();
            this.m_peripheralsByName.putAll(newPeripherals);
        }
        this.onNetworkPeripheralsChanged(newPeripherals);
    }

    @Override
    public void onNetworkPeripheralsChanged(Map<String, IPeripheral> peripherals) {
        List<TileCable.Peripheral> attached;
        synchronized (this.m_attachedPeripherals) {
            attached = new ArrayList<>(this.m_attachedPeripherals);
        }
        for (TileCable.Peripheral peripheral : attached) {
            peripheral.syncPeripherals(peripherals);
        }
    }

    @Override
    public Map<String, IPeripheral> getNetworkPeripherals() {
        synchronized (this.m_peripheralsByName) {
            return new HashMap<>(this.m_peripheralsByName);
        }
    }

    @Override
    public void receivePacket(WiredPacket packet, int distanceTravelled) {
        synchronized (this.m_receivers) {
            Set<IReceiver> receivers = this.m_receivers.get(packet.channel);
            if (receivers != null) {
                for (IReceiver receiver : receivers) {
                    receiver.receive(packet.replyChannel, packet.payload, distanceTravelled, packet.senderObject);
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // IWiredModemHost
    // ---------------------------------------------------------------------

    @Override
    public ModemState getModemState() {
        return this.m_modemState;
    }

    @Override
    public INetwork getWiredNetwork() {
        return this;
    }

    @Override
    public Vec3 getModemPosition(int side) {
        int direction = this.m_direction;
        int px = this.x() + Facing.offsetsXForSide[direction];
        int py = this.y() + Facing.offsetsYForSide[direction];
        int pz = this.z() + Facing.offsetsZForSide[direction];
        return Vec3.createVectorHelper(px + 0.5, py + 0.5, pz + 0.5);
    }

    @Override
    public String getLocalPeripheralNameForSide(int side) {
        return this.m_localPeripheralName;
    }

    @Override
    public void addAttachedModem(TileCable.Peripheral modem) {
        synchronized (this.m_attachedPeripherals) {
            this.m_attachedPeripherals.add(modem);
        }
    }

    @Override
    public void removeAttachedModem(TileCable.Peripheral modem) {
        synchronized (this.m_attachedPeripherals) {
            this.m_attachedPeripherals.remove(modem);
        }
    }

    @Override
    public Object getPeripheralTarget() {
        return this;
    }

    // ---------------------------------------------------------------------
    // INetwork
    // ---------------------------------------------------------------------

    @Override
    public void addReceiver(IReceiver receiver) {
        synchronized (this.m_receivers) {
            int channel = receiver.getChannel();
            Set<IReceiver> receivers = this.m_receivers.get(channel);
            if (receivers == null) {
                receivers = new HashSet<>();
                this.m_receivers.put(channel, receivers);
            }
            receivers.add(receiver);
        }
    }

    @Override
    public void removeReceiver(IReceiver receiver) {
        synchronized (this.m_receivers) {
            int channel = receiver.getChannel();
            Set<IReceiver> receivers = this.m_receivers.get(channel);
            if (receivers != null) {
                receivers.remove(receiver);
                if (receivers.isEmpty()) {
                    this.m_receivers.remove(channel);
                }
            }
        }
    }

    @Override
    public void transmit(int channel, int replyChannel, Object payload, double range, double xPos, double yPos,
        double zPos, Object senderObject) {
        WiredPacket packet = new WiredPacket();
        packet.channel = channel;
        packet.replyChannel = replyChannel;
        packet.payload = payload;
        packet.senderObject = senderObject;
        synchronized (this.m_transmitQueue) {
            this.m_transmitQueue.offer(packet);
        }
    }

    @Override
    public boolean isWireless() {
        return false;
    }
}
