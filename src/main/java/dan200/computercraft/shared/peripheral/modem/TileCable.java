package dan200.computercraft.shared.peripheral.modem;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

import net.minecraft.client.renderer.texture.IIconRegister;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.Facing;
import net.minecraft.util.IIcon;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import com.google.common.base.Objects;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.filesystem.IMount;
import dan200.computercraft.api.filesystem.IWritableMount;
import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.api.network.IWiredNetworkBridge;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IMultiTypePeripheral;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralTargeted;
import dan200.computercraft.api.peripheral.PeripheralTypes;
import dan200.computercraft.shared.common.BlockGeneric;
import dan200.computercraft.shared.peripheral.PeripheralType;
import dan200.computercraft.shared.peripheral.common.BlockCable;
import dan200.computercraft.shared.peripheral.common.PeripheralItemFactory;
import dan200.computercraft.shared.util.IDAssigner;
import dan200.computercraft.shared.util.PeripheralUtil;

public class TileCable extends TileModemBase implements INetwork, IWiredNode, IWiredModemHost {

    private static final IIcon[] s_modemIcons = new IIcon[8];
    private static final IIcon[] s_cableIcons = new IIcon[2];
    private Map<Integer, Set<IReceiver>> m_receivers = new HashMap<>();
    private Queue<TileCable.Packet> m_transmitQueue = new LinkedList<>();
    private final ModemState m_modemState = new ModemState();
    private boolean m_peripheralAccessAllowed = false;
    private int m_attachedPeripheralID = -1;
    private Map<String, IPeripheral> m_peripheralsByName = new HashMap<>();
    private final Set<TileCable.Peripheral> m_attachedPeripherals = new HashSet<>();
    private boolean m_peripheralsKnown = false;
    private boolean m_destroyed = false;
    /**
     * Virtual bridge edges attached to this node. Server-thread only; never persisted.
     */
    private final List<TileCableBridge> m_bridges = new ArrayList<>();

    /**
     * Bitmask of faces that should render a cable arm toward a bridged non-cable block. Transient: updated from
     * attached bridges on the server and synced to clients in the tile description packet.
     */
    private int m_visibleBridgeFaces = 0;

    /**
     * The peripheral adjacent to this modem, resolved by {@link #refreshLocalPeripheral()} on the server thread.
     *
     * <p>
     * It is cached because the alternative is resolving it wherever it is asked for, and one of those callers is
     * {@code TileCable.Peripheral.attach}, which runs on a Computer Worker thread (peripheral attach work is queued
     * through {@code ComputerThread}). Resolving there reached {@code World.getBlockMetadata},
     * {@code World.getTileEntity}, the whole peripheral provider and decorator chain, and
     * {@code TileComputerBase.createServerComputer()} &mdash; which registers a {@code ServerComputer} in the global
     * registry. That is a world read, an off-thread chunk lookup, and a concurrent map write from a worker, and it is
     * what produced both the registry's {@code ConcurrentModificationException} and the null-{@code getBlock()} NPE
     * during turtle destruction. The {@code IDAssigner.getNextIDFromFile} call in the name build was a disk read on
     * the same thread.
     * </p>
     *
     * <p>
     * Volatile because the server thread writes it and Computer Worker threads read it through
     * {@link #getConnectedPeripheral()} / {@link #getConnectedPeripheralName()}.
     * </p>
     */
    private volatile IPeripheral m_localPeripheral;
    private volatile String m_localPeripheralName;

    /**
     * Set whenever the resolved peripheral may have changed; consumed by {@link #updateEntity()} on the server thread.
     *
     * <p>
     * Volatile rather than strictly "server thread only" as a guard: every current caller of {@code networkChanged()}
     * is server-side, but this flag is a hint that can be set from any thread without harm, and a set that never became
     * visible would leave a stale peripheral exposed on the network indefinitely.
     * </p>
     */
    private volatile boolean m_localPeripheralDirty = true;

    @SideOnly(Side.CLIENT)
    public static void registerIcons(IIconRegister iconRegister) {
        s_modemIcons[0] = iconRegister.registerIcon("computercraft:wiredModemFace");
        s_modemIcons[1] = iconRegister.registerIcon("computercraft:wiredModemSide");
        s_modemIcons[2] = iconRegister.registerIcon("computercraft:wiredModemFaceOn");
        s_modemIcons[3] = iconRegister.registerIcon("computercraft:wiredModemSideOn");
        s_modemIcons[4] = iconRegister.registerIcon("computercraft:wiredModemFacePeripheral");
        s_modemIcons[5] = iconRegister.registerIcon("computercraft:wiredModemSidePeripheral");
        s_modemIcons[6] = iconRegister.registerIcon("computercraft:wiredModemFacePeripheralOn");
        s_modemIcons[7] = iconRegister.registerIcon("computercraft:wiredModemSidePeripheralOn");
        s_cableIcons[0] = iconRegister.registerIcon("computercraft:cableSide");
        s_cableIcons[1] = iconRegister.registerIcon("computercraft:cableCore");
    }

    public static IIcon getModemItemTexture(int side, boolean on) {
        return side != 2 && side != 5 ? s_modemIcons[on ? 2 : 0] : s_modemIcons[on ? 3 : 1];
    }

    /**
     * Returns the modem face icon for an animation state (0 = off, 1 = on, 2 = peripheral, 3 = on + peripheral).
     * Used by the full wired modem, whose six faces all use the face texture. Icons are only populated on the client;
     * callers rendering on a server get {@code null}, as with any other block icon.
     */
    public static IIcon getModemFaceTexture(int anim) {
        return s_modemIcons[clampAnim(anim) * 2];
    }

    /**
     * Returns the modem <em>side</em> icon for an animation state. This is the odd-indexed half of the icon table that
     * {@link #getModemFaceTexture(int)} does not expose; renderers that draw a modem's edge (rather than its plug face)
     * need it. Icons are only populated on the client; callers rendering on a server get {@code null}.
     */
    public static IIcon getModemSideTexture(int anim) {
        return s_modemIcons[clampAnim(anim) * 2 + 1];
    }

    private static int clampAnim(int anim) {
        return Math.max(0, Math.min(3, anim));
    }

    /**
     * The id assigned to the peripheral this modem is attached to, or {@code -1} if it has never been assigned one
     * (which is also what an unattached modem reports). Persisted as {@code peripheralID}.
     */
    public int getAttachedPeripheralID() {
        return this.m_attachedPeripheralID;
    }

    /**
     * Whether this modem exposes its attached peripheral on the network. Persisted as {@code peripheralAccess} and
     * toggled by {@link #togglePeripheralAccess()}.
     */
    public boolean isPeripheralAccessAllowed() {
        return this.m_peripheralAccessAllowed;
    }

    /**
     * Whether a peripheral is a wired modem. Wired modems must not be exposed as local peripherals of another modem.
     */
    public static boolean isWiredModemPeripheral(IPeripheral peripheral) {
        return peripheral instanceof IWiredModemPeripheral || peripheral instanceof TileCable.Peripheral;
    }

    public static IIcon getCableItemTexture(int side) {
        return side != 2 && side != 3 ? s_cableIcons[0] : s_cableIcons[1];
    }

    public TileCable() {
        super(s_modemIcons);
    }

    /**
     * Internal entry point for {@code ComputerCraft.createWiredNetworkBridge}; addons use
     * {@link dan200.computercraft.api.ComputerCraftAPI#createWiredNetworkBridge} instead.
     */
    public static IWiredNetworkBridge createWiredNetworkBridge(TileEntity a, TileEntity b) {
        return TileCableBridge.create(a, b);
    }

    /**
     * Internal entry point for the visual-face overload of {@code createWiredNetworkBridge}.
     */
    public static IWiredNetworkBridge createWiredNetworkBridge(TileEntity a, TileEntity b,
        ForgeDirection visibleFaceAtA, ForgeDirection visibleFaceAtB) {
        return TileCableBridge.create(a, b, faceToSide(visibleFaceAtA), faceToSide(visibleFaceAtB));
    }

    private static int faceToSide(ForgeDirection face) {
        if (face == null || face == ForgeDirection.UNKNOWN) {
            return TileCableBridge.NO_VISIBLE_FACE;
        }
        return face.ordinal();
    }

    @Override
    public ModemState getModemState() {
        return this.m_modemState;
    }

    @Override
    public void destroy() {
        if (!this.m_destroyed) {
            this.m_destroyed = true;
            this.detachBridges();
            // A worker can still ask this tile for its local peripheral while the destruction task unwinds; clear the
            // cache rather than letting it report a peripheral whose block is gone.
            this.m_localPeripheral = null;
            this.m_localPeripheralName = null;
            this.networkChanged();
        }

        super.destroy();
    }

    @Override
    public void onChunkUnload() {
        super.onChunkUnload();
        if (this.worldObj != null && !this.worldObj.isRemote) {
            this.detachBridges();
        }
    }

    @Override
    public void invalidate() {
        if (this.worldObj != null && !this.worldObj.isRemote) {
            this.detachBridges();
        }
        super.invalidate();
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

    /**
     * Whether this cable should render an arm, extend its bounds, and orient its texture toward the given
     * {@code Facing} side even though no physical cable block is adjacent there.
     */
    public boolean isBridgeFaceVisible(int side) {
        return side >= 0 && side < 6 && (this.m_visibleBridgeFaces & (1 << side)) != 0;
    }

    private void recomputeVisibleBridgeFaces() {
        int mask = TileCableBridge.collectVisibleFaceMask(this, this.m_bridges);
        if (mask == this.m_visibleBridgeFaces) {
            return;
        }
        this.m_visibleBridgeFaces = mask;
        if (this.worldObj != null && !this.worldObj.isRemote) {
            this.updateBlock();
        }
    }

    private boolean hasCableConnection(int side) {
        if (this.isBridgeFaceVisible(side)) {
            return true;
        }
        int x = this.xCoord + Facing.offsetsXForSide[side];
        int y = this.yCoord + Facing.offsetsYForSide[side];
        int z = this.zCoord + Facing.offsetsZForSide[side];
        return BlockCable.isCable(this.worldObj, x, y, z);
    }

    boolean isDestroyed() {
        return this.m_destroyed;
    }

    @Override
    public boolean isNodeDestroyed() {
        return this.m_destroyed;
    }

    @Override
    public World getWorld() {
        return this.worldObj;
    }

    @Override
    public int getX() {
        return this.xCoord;
    }

    @Override
    public int getY() {
        return this.yCoord;
    }

    @Override
    public int getZ() {
        return this.zCoord;
    }

    @Override
    public boolean isNodeValid() {
        if (this.worldObj == null || this.m_destroyed || this.isInvalid()) {
            return false;
        }
        if (this.yCoord < 0 || this.yCoord >= this.worldObj.getHeight()) {
            return false;
        }
        return WiredNodes.isPositionLoaded(this.worldObj, this.xCoord, this.yCoord, this.zCoord);
    }

    @Override
    public boolean isConduit() {
        return this.worldObj != null && WiredNodes.isBlockConduit(this.worldObj, this.xCoord, this.yCoord, this.zCoord);
    }

    @Override
    public boolean canConnect(int direction) {
        return this.isConduit();
    }

    @Override
    public void getBridgeNeighbors(List<IWiredNode> out) {
        TileCableBridge.collectBridgeNeighbors(this, this.m_bridges, out);
    }

    @Override
    public INetwork getWiredNetwork() {
        return this;
    }

    @Override
    public Vec3 getModemPosition(int side) {
        int direction = side >= 0 ? side : this.getDirection();
        int x = this.xCoord + Facing.offsetsXForSide[direction];
        int y = this.yCoord + Facing.offsetsYForSide[direction];
        int z = this.zCoord + Facing.offsetsZForSide[direction];
        return Vec3.createVectorHelper(x + 0.5, y + 0.5, z + 0.5);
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

    /**
     * Whether this tile is still a loaded server-side cable node that can participate in a bridge.
     */
    boolean isValidBridgeEndpoint() {
        return TileCableBridge.isValidEndpoint(this);
    }

    private void detachBridges() {
        TileCableBridge.detachAll(this.m_bridges);
    }

    /**
     * The modem's facing, cached from its block metadata.
     *
     * <p>
     * {@link #getDirection()} is reachable from a Computer Worker thread: {@code TileCable.Peripheral.getPosition()}
     * (the wired {@code transmit} path) and {@code getLocalPeripheralName()} both call it while servicing Lua. Reading
     * block metadata there is an off-thread world read, and on a cold chunk it can trigger a chunk lookup. The value
     * only changes through {@link #setDirection(int)} or block placement, so it is cached; it is first resolved from a
     * server-side caller (renderer bounds, {@code TileModemBase.getPeripheral}, neighbour changes, the tick below),
     * which is always before a computer can call into this tile's peripheral.
     * </p>
     */
    private volatile int m_direction = -1;

    @Override
    public int getDirection() {
        int direction = this.m_direction;
        if (direction < 0) {
            direction = this.resolveDirection();
            this.m_direction = direction;
        }
        return direction;
    }

    private int resolveDirection() {
        int metadata = this.getMetadata();
        if (metadata < 6) {
            return metadata;
        } else {
            return metadata < 12 ? metadata - 6 : 2;
        }
    }

    @Override
    public void setDirection(int dir) {
        int metadata = this.getMetadata();
        if (metadata < 6) {
            this.setMetadata(dir);
        } else if (metadata < 12) {
            this.setMetadata(dir + 6);
        }

        // Re-read rather than trusting `dir`: a metadata value outside the two writable ranges is left untouched, and
        // the cache must agree with what the block actually holds.
        this.m_direction = this.resolveDirection();

        // The face the modem looks at moved, so the peripheral it exposes did too. Server thread, by construction.
        this.m_localPeripheralDirty = true;
    }

    @Override
    public void getDroppedItems(List<ItemStack> drops, int fortune, boolean creative, boolean silkTouch) {
        if (!creative) {
            PeripheralType type = this.getPeripheralType();
            switch (type) {
                case Cable:
                case WiredModem:
                    drops.add(PeripheralItemFactory.create(type, this.getLabel(), 1));
                    break;
                case WiredModemWithCable:
                    drops.add(PeripheralItemFactory.create(PeripheralType.WiredModem, this.getLabel(), 1));
                    drops.add(PeripheralItemFactory.create(PeripheralType.Cable, null, 1));
            }
        }
    }

    @Override
    public ItemStack getPickedItem() {
        return this.getPeripheralType() == PeripheralType.WiredModemWithCable
            ? PeripheralItemFactory.create(PeripheralType.WiredModem, this.getLabel(), 1)
            : super.getPickedItem();
    }

    @Override
    public void onNeighbourChange() {
        int dir = this.getDirection();
        if (!this.worldObj.isSideSolid(
            this.xCoord + Facing.offsetsXForSide[dir],
            this.yCoord + Facing.offsetsYForSide[dir],
            this.zCoord + Facing.offsetsZForSide[dir],
            ForgeDirection.getOrientation(Facing.oppositeSide[dir]))) {
            switch (this.getPeripheralType()) {
                case WiredModem:
                    ((BlockGeneric) this.getBlockType())
                        .dropAllItems(this.worldObj, this.xCoord, this.yCoord, this.zCoord, 0, false, false);
                    this.worldObj.setBlockToAir(this.xCoord, this.yCoord, this.zCoord);
                    break;
                case WiredModemWithCable:
                    ((BlockGeneric) this.getBlockType()).dropItem(
                        this.worldObj,
                        this.xCoord,
                        this.yCoord,
                        this.zCoord,
                        PeripheralItemFactory.create(PeripheralType.WiredModem, this.getLabel(), 1));
                    this.setLabel(null);
                    this.worldObj.setBlockMetadataWithNotify(this.xCoord, this.yCoord, this.zCoord, 13, 3);
            }
        }

        if (!this.worldObj.isRemote) {
            // The neighbour may now be, or no longer be, the peripheral this modem exposes. Refresh it on this
            // (server) thread; the attach task that reads it runs on a worker and must not do the resolving itself.
            this.m_localPeripheralDirty = true;

            if (this.m_peripheralAccessAllowed) {
                // 1.7.10 does not tell us which neighbour changed, so re-scan the network when this modem is acting as
                // a hub. This is what lets a chest placed next to an already-enabled modem become visible.
                this.networkChanged();
            }
        }
    }

    public AxisAlignedBB getModemBounds() {
        return super.getBounds();
    }

    public AxisAlignedBB getCableBounds() {
        double xMin = 0.375;
        double yMin = 0.375;
        double zMin = 0.375;
        double xMax = 0.625;
        double yMax = 0.625;
        double zMax = 0.625;
        if (this.hasCableConnection(4)) {
            xMin = 0.0;
        }

        if (this.hasCableConnection(5)) {
            xMax = 1.0;
        }

        if (this.hasCableConnection(0)) {
            yMin = 0.0;
        }

        if (this.hasCableConnection(1)) {
            yMax = 1.0;
        }

        if (this.hasCableConnection(2)) {
            zMin = 0.0;
        }

        if (this.hasCableConnection(3)) {
            zMax = 1.0;
        }

        return AxisAlignedBB.getBoundingBox(xMin, yMin, zMin, xMax, yMax, zMax);
    }

    @Override
    public AxisAlignedBB getBounds() {
        PeripheralType type = this.getPeripheralType();
        if (BlockCable.renderAsModem) {
            type = PeripheralType.WiredModem;
        }

        switch (type) {
            case Cable:
                return this.getCableBounds();
            case WiredModem:
            default:
                return this.getModemBounds();
            case WiredModemWithCable:
                AxisAlignedBB modem = this.getModemBounds();
                AxisAlignedBB cable = this.getCableBounds();
                return AxisAlignedBB.getBoundingBox(
                    Math.min(modem.minX, cable.minX),
                    Math.min(modem.minY, cable.minY),
                    Math.min(modem.minZ, cable.minZ),
                    Math.max(modem.maxX, cable.maxX),
                    Math.max(modem.maxY, cable.maxY),
                    Math.max(modem.maxZ, cable.maxZ));
        }
    }

    @Override
    public void getCollisionBounds(List<AxisAlignedBB> bounds) {
        PeripheralType type = this.getPeripheralType();
        if (type == PeripheralType.WiredModem || type == PeripheralType.WiredModemWithCable) {
            bounds.add(this.getModemBounds());
        }

        if (type == PeripheralType.Cable || type == PeripheralType.WiredModemWithCable) {
            bounds.add(this.getCableBounds());
        }
    }

    @Override
    public boolean onActivate(EntityPlayer player, int side, float hitX, float hitY, float hitZ) {
        if (this.getPeripheralType() == PeripheralType.WiredModemWithCable && !player.isSneaking()) {
            if (this.worldObj.isRemote) {
                return true;
            }

            String oldPeriphName = this.getConnectedPeripheralName();
            this.togglePeripheralAccess();
            String periphName = this.getConnectedPeripheralName();
            if (!Objects.equal(periphName, oldPeriphName)) {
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

                return true;
            }
        }

        return false;
    }

    @Override
    public void readFromNBT(NBTTagCompound nbttagcompound) {
        super.readFromNBT(nbttagcompound);
        this.m_peripheralAccessAllowed = nbttagcompound.getBoolean("peripheralAccess");
        this.m_attachedPeripheralID = nbttagcompound.getInteger("peripheralID");
        // The restored id and access flag change what name the cache would produce, so it must be rebuilt on the next
        // server tick rather than inherited from whatever this tile object held before.
        this.m_localPeripheralDirty = true;
        this.m_localPeripheral = null;
        this.m_localPeripheralName = null;
    }

    @Override
    public void writeToNBT(NBTTagCompound nbttagcompound) {
        super.writeToNBT(nbttagcompound);
        nbttagcompound.setBoolean("peripheralAccess", this.m_peripheralAccessAllowed);
        nbttagcompound.setInteger("peripheralID", this.m_attachedPeripheralID);
    }

    @Override
    public void writeDescription(NBTTagCompound nbttagcompound) {
        super.writeDescription(nbttagcompound);
        nbttagcompound.setInteger("bridgeVisibleFaces", this.m_visibleBridgeFaces);
    }

    @Override
    public void readDescription(NBTTagCompound nbttagcompound) {
        super.readDescription(nbttagcompound);
        int mask = nbttagcompound.hasKey("bridgeVisibleFaces") ? nbttagcompound.getInteger("bridgeVisibleFaces") & 0x3F
            : 0;
        if (mask != this.m_visibleBridgeFaces) {
            this.m_visibleBridgeFaces = mask;
            this.updateBlock();
        }
    }

    @Override
    protected ModemPeripheral createPeripheral() {
        return new TileCable.Peripheral(this);
    }

    @Override
    protected void updateAnim() {
        int anim = 0;
        if (this.getModem()
            .isActive()) {
            anim++;
        }

        if (this.m_peripheralAccessAllowed) {
            anim += 2;
        }

        this.setAnim(anim);
    }

    @Override
    public IIcon getTexture(int side) {
        PeripheralType type = this.getPeripheralType();
        if (BlockCable.renderAsModem) {
            type = PeripheralType.WiredModem;
        }

        switch (type) {
            case Cable:
            case WiredModemWithCable:
                int dir = -1;
                if (type == PeripheralType.WiredModemWithCable) {
                    dir = this.getDirection();
                    dir -= dir % 2;
                }

                if (this.hasCableConnection(4) || this.hasCableConnection(5)) {
                    if (dir != -1 && dir != 4) {
                        dir = -2;
                    } else {
                        dir = 4;
                    }
                }

                if (this.hasCableConnection(0) || this.hasCableConnection(1)) {
                    if (dir != -1 && dir != 0) {
                        dir = -2;
                    } else {
                        dir = 0;
                    }
                }

                if (this.hasCableConnection(2) || this.hasCableConnection(3)) {
                    if (dir != -1 && dir != 2) {
                        dir = -2;
                    } else {
                        dir = 2;
                    }
                }

                if (dir == -1) {
                    dir = 2;
                }

                if (dir < 0 || side != dir && side != Facing.oppositeSide[dir]) {
                    return s_cableIcons[0];
                }

                return s_cableIcons[1];
            case WiredModem:
            default:
                return super.getTexture(side);
        }
    }

    @Override
    public IPeripheral getPeripheral(int side) {
        return this.getPeripheralType() != PeripheralType.Cable ? super.getPeripheral(side) : null;
    }

    @Override
    public void updateEntity() {
        super.updateEntity();
        if (!this.worldObj.isRemote) {
            // Refresh the cached local peripheral before anything reads it. This is the only place the world is read
            // for it, and it runs on the server thread.
            if (this.m_localPeripheralDirty) {
                this.refreshLocalPeripheral();
            }

            synchronized (this.m_peripheralsByName) {
                if (!this.m_peripheralsKnown) {
                    this.findPeripherals();
                    this.m_peripheralsKnown = true;
                }
            }

            synchronized (this.m_transmitQueue) {
                while (this.m_transmitQueue.peek() != null) {
                    TileCable.Packet p = this.m_transmitQueue.remove();
                    if (p != null) {
                        this.dispatchPacket(p);
                    }
                }
            }
        }
    }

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
            }
        }
    }

    @Override
    public void transmit(int channel, int replyChannel, Object payload, double range, double xPos, double yPos,
        double zPos, Object senderObject) {
        TileCable.Packet p = new TileCable.Packet();
        p.channel = channel;
        p.replyChannel = replyChannel;
        p.payload = payload;
        p.senderObject = senderObject;
        synchronized (this.m_transmitQueue) {
            this.m_transmitQueue.offer(p);
        }
    }

    @Override
    public boolean isWireless() {
        return false;
    }

    /**
     * The current network-wide peripheral map. A copy is returned so callers can use it without holding the map
     * lock while peripherals attach or detach.
     */
    @Override
    public Map<String, IPeripheral> getNetworkPeripherals() {
        synchronized (this.m_peripheralsByName) {
            return new HashMap<>(this.m_peripheralsByName);
        }
    }

    /**
     * The local peripheral name a modem on the given side must not see as a remote peripheral.
     */
    @Override
    public String getLocalPeripheralNameForSide(int side) {
        return this.getConnectedPeripheralName();
    }

    /**
     * Add this node's local peripherals to the network map.
     */
    @Override
    public void collectLocalPeripherals(Map<String, IPeripheral> peripherals) {
        IPeripheral peripheral = this.getConnectedPeripheral();
        String name = this.getConnectedPeripheralName();
        if (peripheral != null && name != null) {
            peripherals.put(name, peripheral);
        }
    }

    /**
     * Whether this node exposes local peripherals to the wired network.
     */
    @Override
    public boolean canExposePeripheral() {
        return this.getPeripheralType() == PeripheralType.WiredModemWithCable;
    }

    @Override
    public void markNetworkChanged() {
        synchronized (this.m_peripheralsByName) {
            this.m_peripheralsKnown = false;
            // The network membership changed, so every node's cached local peripheral may have moved with it.
            // Marked here, refreshed on each tile's next server tick.
            this.m_localPeripheralDirty = true;
        }
    }

    public void networkChanged() {
        WiredNodes.notifyNetworkChanged(this);
    }

    private void dispatchPacket(final TileCable.Packet packet) {
        WiredNodes.dispatchPacket(this, packet);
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

    private void findPeripherals() {
        Map<String, IPeripheral> newPeripheralsByName = WiredNodes.collectNetworkPeripherals(this);

        synchronized (this.m_peripheralsByName) {
            this.m_peripheralsByName.clear();
            this.m_peripheralsByName.putAll(newPeripheralsByName);
        }

        this.onNetworkPeripheralsChanged(newPeripheralsByName);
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

    public void togglePeripheralAccess() {
        if (!this.m_peripheralAccessAllowed) {
            this.m_peripheralAccessAllowed = true;
            // Resolve now, on this thread: the caller is deciding whether the modem has anything to expose, and this
            // is a server-side interaction, so this is also where the cache must be brought up to date.
            this.refreshLocalPeripheral();
            if (this.m_localPeripheral == null) {
                this.m_peripheralAccessAllowed = false;
                return;
            }
        } else {
            this.m_peripheralAccessAllowed = false;
            this.refreshLocalPeripheral();
        }

        this.updateAnim();
        this.networkChanged();
    }

    /**
     * Re-resolves the peripheral this modem exposes. Server thread only: it reads block metadata, the tile entity and
     * the provider/decorator chain, and it may allocate a peripheral id from disk.
     */
    @Override
    public void refreshLocalPeripheral() {
        this.m_localPeripheralDirty = false;

        IPeripheral peripheral = null;
        if (this.m_peripheralAccessAllowed && this.getPeripheralType() == PeripheralType.WiredModemWithCable) {
            int dir = this.getDirection();
            int x = this.xCoord + Facing.offsetsXForSide[dir];
            int y = this.yCoord + Facing.offsetsYForSide[dir];
            int z = this.zCoord + Facing.offsetsZForSide[dir];
            if (this.worldObj.blockExists(x, y, z)) {
                peripheral = PeripheralUtil.getPeripheral(this.worldObj, x, y, z, Facing.oppositeSide[dir]);
            }
        }

        this.m_localPeripheral = peripheral;
        this.m_localPeripheralName = peripheral != null ? this.computeLocalPeripheralName(peripheral) : null;
    }

    private String computeLocalPeripheralName(IPeripheral peripheral) {
        String type = peripheral.getType();
        if (this.m_attachedPeripheralID < 0) {
            this.m_attachedPeripheralID = IDAssigner.getNextIDFromFile(
                new File(ComputerCraft.getWorldDir(this.worldObj), "computer/lastid_" + type + ".txt"));
        }

        return type + "_" + this.m_attachedPeripheralID;
    }

    /**
     * The {@code type_id} name of the peripheral this modem exposes, or {@code null}.
     *
     * <p>
     * Answers from the cache refreshed in {@link #updateEntity()}, so it is safe to call from a Computer Worker thread
     * (which is what {@code TileCable.Peripheral.attach} does). It never reads the world and never touches disk.
     * </p>
     */
    public String getConnectedPeripheralName() {
        return this.m_localPeripheralName;
    }

    protected IPeripheral getConnectedPeripheral() {
        return this.m_localPeripheral;
    }

    public class Packet extends WiredPacket {

        private Packet() {}
    }

    /**
     * The types a wired modem reports: {@code "modem"} first, then {@code "peripheral_hub"}.
     *
     * <p>
     * {@code "peripheral_hub"} is what modern CraftOS programs check before looking for
     * {@code getNamesRemote} and friends, so a program written against CC:Tweaked can detect this
     * peripheral without probing for methods. The first entry stays {@code "modem"} for code that
     * only reads the first return value.
     * </p>
     */
    public static final String[] PERIPHERAL_TYPES = { "modem", "peripheral_hub" };

    public static class Peripheral extends ModemPeripheral
        implements IMultiTypePeripheral, IPeripheralTargeted, IWiredModemPeripheral {

        private final IWiredModemHost m_host;
        private final int m_side;
        private final Map<String, TileCable.RemotePeripheralWrapper> m_peripheralWrappersByName = new HashMap<>();

        public Peripheral(TileCable entity) {
            this(entity, -1, entity != null ? entity.getModemState() : new ModemState());
        }

        public Peripheral(TileCable entity, int side) {
            this(entity, side, entity != null ? entity.getModemState() : new ModemState());
        }

        public Peripheral(TileCable entity, int side, ModemState state) {
            this((IWiredModemHost) entity, side, state);
        }

        private Peripheral(IWiredModemHost host, int side, ModemState state) {
            super(state);
            this.m_host = host;
            this.m_side = side;
        }

        /**
         * Creates a wired modem peripheral for a non-block host such as a future multipart modem part.
         */
        public static Peripheral create(IWiredModemHost host) {
            return new Peripheral(host, -1, host != null ? host.getModemState() : new ModemState());
        }

        /**
         * Creates a wired modem peripheral for a non-block host on a specific face.
         */
        public static Peripheral create(IWiredModemHost host, int side) {
            return new Peripheral(host, side, host != null ? host.getModemState() : new ModemState());
        }

        /**
         * Creates a wired modem peripheral for a non-block host with an explicit modem state.
         */
        public static Peripheral create(IWiredModemHost host, int side, ModemState state) {
            return new Peripheral(host, side, state);
        }

        @Override
        public String[] getTypes() {
            return PERIPHERAL_TYPES;
        }

        @Override
        protected double getTransmitRange() {
            return 256.0;
        }

        @Override
        protected INetwork getNetwork() {
            return this.m_host != null ? this.m_host.getWiredNetwork() : null;
        }

        @Override
        protected Vec3 getPosition() {
            return this.m_host != null ? this.m_host.getModemPosition(this.m_side) : null;
        }

        private String getLocalPeripheralName() {
            // No getDirection() fallback: this runs on a Computer Worker thread during attach, and the wall modem's
            // getLocalPeripheralNameForSide ignores the side anyway (the full modem always passes a real one). The old
            // fallback read block metadata off-thread and threw it away.
            return this.m_host != null ? this.m_host.getLocalPeripheralNameForSide(this.m_side) : null;
        }

        private String[] getTypesRemote(String remoteName) {
            synchronized (this) {
                TileCable.RemotePeripheralWrapper wrapper = this.m_peripheralWrappersByName.get(remoteName);
                return wrapper != null ? wrapper.getTypes() : null;
            }
        }

        private String getTypeRemote(String remoteName) {
            String[] types = this.getTypesRemote(remoteName);
            return types != null ? String.join(";", types) : null;
        }

        private String[] getMethodNamesRemote(String remoteName) {
            synchronized (this) {
                TileCable.RemotePeripheralWrapper wrapper = this.m_peripheralWrappersByName.get(remoteName);
                return wrapper != null ? wrapper.getMethodNames() : null;
            }
        }

        private Object[] callMethodRemote(String remoteName, ILuaContext context, String method, Object[] arguments)
            throws LuaException, InterruptedException {
            TileCable.RemotePeripheralWrapper wrapper;
            synchronized (this) {
                wrapper = this.m_peripheralWrappersByName.get(remoteName);
            }

            if (wrapper != null) {
                return wrapper.callMethod(context, method, arguments);
            } else {
                throw new LuaException("No peripheral: " + remoteName);
            }
        }

        public void syncPeripherals(Map<String, IPeripheral> peripherals) {
            String localName = this.getLocalPeripheralName();
            synchronized (this) {
                Iterator<Map.Entry<String, TileCable.RemotePeripheralWrapper>> it = this.m_peripheralWrappersByName
                    .entrySet()
                    .iterator();
                while (it.hasNext()) {
                    Map.Entry<String, TileCable.RemotePeripheralWrapper> entry = it.next();
                    IPeripheral target = peripherals.get(entry.getKey());
                    if (target == null || !entry.getValue()
                        .isFor(target)) {
                        entry.getValue()
                            .detach();
                        it.remove();
                    }
                }

                for (Map.Entry<String, IPeripheral> entry : peripherals.entrySet()) {
                    if (entry.getKey()
                        .equals(localName)) continue;
                    if (!this.m_peripheralWrappersByName.containsKey(entry.getKey())) {
                        TileCable.RemotePeripheralWrapper wrapper = new TileCable.RemotePeripheralWrapper(
                            entry.getValue(),
                            this.getComputer(),
                            entry.getKey(),
                            this.m_host);
                        this.m_peripheralWrappersByName.put(entry.getKey(), wrapper);
                        wrapper.attach();
                    }
                }
            }
        }

        @Override
        public String[] getMethodNames() {
            String[] methods = super.getMethodNames();
            String[] newMethods = new String[methods.length + 7];
            System.arraycopy(methods, 0, newMethods, 0, methods.length);
            newMethods[methods.length] = "getNamesRemote";
            newMethods[methods.length + 1] = "isPresentRemote";
            newMethods[methods.length + 2] = "getTypeRemote";
            newMethods[methods.length + 3] = "getMethodsRemote";
            newMethods[methods.length + 4] = "callRemote";
            newMethods[methods.length + 5] = "hasTypeRemote";
            newMethods[methods.length + 6] = "getNameLocal";
            return newMethods;
        }

        private String parseString(Object[] arguments, int index) throws LuaException {
            if (arguments.length >= index + 1 && arguments[index] instanceof String) {
                return (String) arguments[index];
            } else {
                throw new LuaException("Expected string");
            }
        }

        @Override
        public Object[] callMethod(IComputerAccess computer, ILuaContext context, int method, Object[] arguments)
            throws LuaException, InterruptedException {
            String[] methods = super.getMethodNames();
            switch (method - methods.length) {
                case 0:
                    synchronized (this) {
                        int idx = 1;
                        Map<Object, Object> table = new HashMap<>();

                        for (String name : this.m_peripheralWrappersByName.keySet()) {
                            table.put(idx++, name);
                        }

                        return new Object[] { table };
                    }
                case 1:
                    String type = this.getTypeRemote(this.parseString(arguments, 0));
                    return new Object[] { type != null };
                case 2: {
                    // Multiple return values, primary type first, exactly like peripheral.getType
                    // does for a directly attached peripheral.
                    String[] typeParts = this.getTypesRemote(this.parseString(arguments, 0));
                    if (typeParts == null) return null;
                    Object[] typeResult = new Object[typeParts.length];
                    System.arraycopy(typeParts, 0, typeResult, 0, typeParts.length);
                    return typeResult;
                }
                case 3:
                    String[] methodNames = this.getMethodNamesRemote(this.parseString(arguments, 0));
                    if (methodNames == null) {
                        return null;
                    }

                    Map<Object, Object> table = new HashMap<>();

                    for (int i = 0; i < methodNames.length; i++) {
                        table.put(i + 1, methodNames[i]);
                    }

                    return new Object[] { table };
                case 4:
                    String remoteName = this.parseString(arguments, 0);
                    String methodName = this.parseString(arguments, 1);
                    Object[] methodArgs = new Object[arguments.length - 2];
                    System.arraycopy(arguments, 2, methodArgs, 0, arguments.length - 2);
                    return this.callMethodRemote(remoteName, context, methodName, methodArgs);
                case 5: {
                    String remoteName5 = this.parseString(arguments, 0);
                    String checkType5 = this.parseString(arguments, 1);
                    String[] types5 = this.getTypesRemote(remoteName5);
                    if (types5 == null) {
                        throw new LuaException("No peripheral: " + remoteName5);
                    }
                    for (String t : types5) {
                        if (t.equals(checkType5)) return new Object[] { true };
                    }
                    return new Object[] { false };
                }
                case 6: {
                    String localName = this.getLocalPeripheralName();
                    return localName != null ? new Object[] { localName } : null;
                }
                default:
                    return super.callMethod(computer, context, method, arguments);
            }
        }

        @Override
        public void attach(IComputerAccess computer) {
            super.attach(computer);
            if (this.m_host != null) {
                this.m_host.addAttachedModem(this);
                this.syncPeripherals(this.m_host.getNetworkPeripherals());
            }
        }

        @Override
        public void detach(IComputerAccess computer) {
            synchronized (this) {
                for (TileCable.RemotePeripheralWrapper wrapper : this.m_peripheralWrappersByName.values()) {
                    wrapper.detach();
                }
                this.m_peripheralWrappersByName.clear();
            }

            if (this.m_host != null) {
                this.m_host.removeAttachedModem(this);
            }

            super.detach(computer);
        }

        @Override
        public boolean equals(IPeripheral other) {
            if (other instanceof TileCable.Peripheral) {
                TileCable.Peripheral otherModem = (TileCable.Peripheral) other;
                return otherModem.m_host == this.m_host;
            } else {
                return false;
            }
        }

        @Override
        public Object getTarget() {
            return this.m_host != null ? this.m_host.getPeripheralTarget() : null;
        }
    }

    private static class RemotePeripheralWrapper implements IComputerAccess {

        private IPeripheral m_peripheral;
        private IComputerAccess m_computer;
        private String m_name;
        private String m_type;
        private String[] m_types;
        private String[] m_methods;
        private Map<String, Integer> m_methodMap;
        private IWiredModemHost m_host;

        public RemotePeripheralWrapper(IPeripheral peripheral, IComputerAccess computer, String name,
            IWiredModemHost host) {
            this.m_peripheral = peripheral;
            this.m_computer = computer;
            this.m_name = name;
            this.m_host = host;
            this.m_type = peripheral.getType();
            // A remote peripheral may declare more than one type, through IMultiTypePeripheral or through the
            // CC: Tweaked getAdditionalTypes(); the primary one stays first so getTypeRemote's first return value is
            // unchanged.
            String[] declared = PeripheralTypes.typesOf(peripheral);
            this.m_types = declared.length > 0 ? declared : new String[] { this.m_type };
            this.m_methods = peripheral.getMethodNames();

            assert this.m_type != null;

            assert this.m_methods != null;

            this.m_methodMap = new HashMap<>();

            for (int i = 0; i < this.m_methods.length; i++) {
                if (this.m_methods[i] != null) {
                    this.m_methodMap.put(this.m_methods[i], i);
                }
            }
        }

        public void attach() {
            this.m_peripheral.attach(this);
            this.m_computer.queueEvent("peripheral", new Object[] { this.getAttachmentName() });
        }

        public void detach() {
            this.m_peripheral.detach(this);
            this.m_computer.queueEvent("peripheral_detach", new Object[] { this.getAttachmentName() });
        }

        public String getType() {
            return this.m_type;
        }

        /**
         * Every type this remote peripheral reports, primary first.
         *
         * @return the type strings; never {@code null}, and never empty
         */
        public String[] getTypes() {
            return this.m_types != null && this.m_types.length > 0 ? this.m_types : new String[] { this.m_type };
        }

        public String[] getMethodNames() {
            return this.m_methods;
        }

        public boolean isFor(IPeripheral peripheral) {
            return this.m_peripheral == peripheral || this.m_peripheral.equals(peripheral);
        }

        public Object[] callMethod(ILuaContext context, String methodName, Object[] arguments)
            throws LuaException, InterruptedException {
            if (this.m_methodMap.containsKey(methodName)) {
                int method = this.m_methodMap.get(methodName);
                return this.m_peripheral.callMethod(this, context, method, arguments);
            } else {
                throw new LuaException("No such method " + methodName);
            }
        }

        @Override
        public String mount(String desiredLocation, IMount mount) {
            return this.m_computer.mount(desiredLocation, mount, this.m_name);
        }

        @Override
        public String mount(String desiredLocation, IMount mount, String driveName) {
            return this.m_computer.mount(desiredLocation, mount, driveName);
        }

        @Override
        public String mountWritable(String desiredLocation, IWritableMount mount) {
            return this.m_computer.mountWritable(desiredLocation, mount, this.m_name);
        }

        @Override
        public String mountWritable(String desiredLocation, IWritableMount mount, String driveName) {
            return this.m_computer.mountWritable(desiredLocation, mount, driveName);
        }

        @Override
        public void unmount(String location) {
            this.m_computer.unmount(location);
        }

        @Override
        public int getID() {
            return this.m_computer.getID();
        }

        @Override
        public void queueEvent(String event, Object[] arguments) {
            this.m_computer.queueEvent(event, arguments);
        }

        @Override
        public String getAttachmentName() {
            return this.m_name;
        }

        @Override
        public Map<String, IPeripheral> getAvailablePeripherals() {
            Map<String, IPeripheral> peripherals = new HashMap<>(this.m_computer.getAvailablePeripherals());
            peripherals.putAll(this.m_host.getNetworkPeripherals());
            return Collections.unmodifiableMap(peripherals);
        }

        @Override
        public IPeripheral getAvailablePeripheral(String name) {
            IPeripheral peripheral = this.m_host.getNetworkPeripherals()
                .get(name);
            if (peripheral != null) {
                return peripheral;
            }
            return this.m_computer.getAvailablePeripheral(name);
        }
    }

}
