package dan200.computercraft.api;

import java.lang.reflect.Method;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import dan200.computercraft.api.filesystem.IMount;
import dan200.computercraft.api.filesystem.IWritableMount;
import dan200.computercraft.api.media.IMediaProvider;
import dan200.computercraft.api.network.IWiredNetworkBridge;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralDecorator;
import dan200.computercraft.api.peripheral.IPeripheralProvider;
import dan200.computercraft.api.peripheral.generic.IEnergyAdapterFactory;
import dan200.computercraft.api.permissions.ITurtlePermissionProvider;
import dan200.computercraft.api.pocket.IPocketUpgrade;
import dan200.computercraft.api.redstone.IBundledRedstoneProvider;
import dan200.computercraft.api.turtle.ITurtleUpgrade;
import dan200.computercraft.api.turtle.TurtleRefuelHandler;

public final class ComputerCraftAPI {

    private static boolean ccSearched = false;
    private static Class computerCraft = null;
    private static Method computerCraft_getVersion = null;
    private static Method computerCraft_createUniqueNumberedSaveDir = null;
    private static Method computerCraft_createSaveDirMount = null;
    private static Method computerCraft_createResourceMount = null;
    private static Method computerCraft_registerPeripheralProvider = null;
    private static Method computerCraft_registerTurtleUpgrade = null;
    private static Method computerCraft_registerBundledRedstoneProvider = null;
    private static Method computerCraft_getDefaultBundledRedstoneOutput = null;
    private static Method computerCraft_registerMediaProvider = null;
    private static Method computerCraft_registerPermissionProvider = null;
    private static Method computerCraft_registerRefuelHandler = null;
    private static Method computerCraft_registerPocketUpgrade = null;
    private static Method computerCraft_registerEnergyAdapterFactory = null;
    private static Method computerCraft_getPeripheralAt = null;
    private static Method computerCraft_registerPeripheralDecorator = null;
    private static Method computerCraft_createWiredNetworkBridge = null;
    private static Method computerCraft_createWiredNetworkBridgeWithFaces = null;

    public static boolean isInstalled() {
        findCC();
        return computerCraft != null;
    }

    public static String getInstalledVersion() {
        findCC();
        if (computerCraft_getVersion != null) {
            try {
                return (String) computerCraft_getVersion.invoke(null);
            } catch (Exception var1) {}
        }

        return "";
    }

    public static String getAPIVersion() {
        return "2.0";
    }

    public static int createUniqueNumberedSaveDir(World world, String parentSubPath) {
        findCC();
        if (computerCraft_createUniqueNumberedSaveDir != null) {
            try {
                return (Integer) computerCraft_createUniqueNumberedSaveDir.invoke(null, world, parentSubPath);
            } catch (Exception var3) {}
        }

        return -1;
    }

    public static IWritableMount createSaveDirMount(World world, String subPath, long capacity) {
        findCC();
        if (computerCraft_createSaveDirMount != null) {
            try {
                return (IWritableMount) computerCraft_createSaveDirMount.invoke(null, world, subPath, capacity);
            } catch (Exception var5) {}
        }

        return null;
    }

    public static IMount createResourceMount(Class modClass, String domain, String subPath) {
        findCC();
        if (computerCraft_createResourceMount != null) {
            try {
                return (IMount) computerCraft_createResourceMount.invoke(null, modClass, domain, subPath);
            } catch (Exception var4) {}
        }

        return null;
    }

    public static void registerPeripheralProvider(IPeripheralProvider handler) {
        findCC();
        if (computerCraft_registerPeripheralProvider != null) {
            try {
                computerCraft_registerPeripheralProvider.invoke(null, handler);
            } catch (Exception var2) {}
        }
    }

    public static void registerTurtleUpgrade(ITurtleUpgrade upgrade) {
        if (upgrade != null) {
            findCC();
            if (computerCraft_registerTurtleUpgrade != null) {
                try {
                    computerCraft_registerTurtleUpgrade.invoke(null, upgrade);
                } catch (Exception var2) {}
            }
        }
    }

    public static void registerBundledRedstoneProvider(IBundledRedstoneProvider handler) {
        findCC();
        if (computerCraft_registerBundledRedstoneProvider != null) {
            try {
                computerCraft_registerBundledRedstoneProvider.invoke(null, handler);
            } catch (Exception var2) {}
        }
    }

    public static int getBundledRedstoneOutput(World world, int x, int y, int z, int side) {
        findCC();
        if (computerCraft_getDefaultBundledRedstoneOutput != null) {
            try {
                return (Integer) computerCraft_getDefaultBundledRedstoneOutput.invoke(null, world, x, y, z, side);
            } catch (Exception var6) {}
        }

        return -1;
    }

    public static void registerMediaProvider(IMediaProvider handler) {
        findCC();
        if (computerCraft_registerMediaProvider != null) {
            try {
                computerCraft_registerMediaProvider.invoke(null, handler);
            } catch (Exception var2) {}
        }
    }

    public static void registerPermissionProvider(ITurtlePermissionProvider handler) {
        findCC();
        if (computerCraft_registerPermissionProvider != null) {
            try {
                computerCraft_registerPermissionProvider.invoke(null, handler);
            } catch (Exception var2) {}
        }
    }

    /**
     * Register a source of turtle fuel other than an item's furnace burn time, such as a charged battery. Handlers are
     * consulted in registration order by {@code turtle.refuel()}, and the first to accept an item supplies its fuel.
     *
     * @param handler the handler to add
     * @see TurtleRefuelHandler#refuel(dan200.computercraft.api.turtle.ITurtleAccess, net.minecraft.item.ItemStack, int,
     *      int)
     */
    public static void registerRefuelHandler(TurtleRefuelHandler handler) {
        if (handler != null) {
            findCC();
            if (computerCraft_registerRefuelHandler != null) {
                try {
                    computerCraft_registerRefuelHandler.invoke(null, handler);
                } catch (Exception var2) {}
            }
        }
    }

    /**
     * Register a peripheral that can be fitted to the back of a pocket computer.
     *
     * <p>
     * The upgrade's id must be at least {@link IPocketUpgrade#FIRST_MOD_UPGRADE_ID}; ids below that belong to
     * ComputerCraft and are stored in saved items. Registering a duplicate id is an error.
     * </p>
     *
     * @param upgrade the upgrade to add
     * @see IPocketUpgrade
     */
    public static void registerPocketUpgrade(IPocketUpgrade upgrade) {
        if (upgrade != null) {
            findCC();
            if (computerCraft_registerPocketUpgrade != null) {
                try {
                    computerCraft_registerPocketUpgrade.invoke(null, upgrade);
                } catch (Exception var2) {}
            }
        }
    }

    /**
     * Registers a factory that adapts tiles into an {@code energy_storage} peripheral.
     *
     * <p>
     * ComputerCraft owns the {@code energy_storage} type, so an add-on that adds an energy system it does not know
     * about (EU, MJ, ...) does not have to shadow the type or replace the peripheral: it registers a factory and the
     * generic provider merges the result like it merges CoFH RF. Factories are asked in registration order and the
     * first one that recognises a tile wins, so register the more specific one first.
     * </p>
     *
     * <p>
     * The factory is also safe to register from {@code preInit}: the registry is mod-wide rather than owned by the
     * provider, so registration order relative to ComputerCraft's own init does not matter.
     * </p>
     *
     * @param factory the factory to add; ignored when null
     * @see IEnergyAdapterFactory
     * @see dan200.computercraft.api.peripheral.generic.IEnergyStorageAdapter
     */
    public static void registerEnergyAdapterFactory(IEnergyAdapterFactory factory) {
        if (factory != null) {
            findCC();
            if (computerCraft_registerEnergyAdapterFactory != null) {
                try {
                    computerCraft_registerEnergyAdapterFactory.invoke(null, factory);
                } catch (Exception var2) {}
            }
        }
    }

    /**
     * Resolves the peripheral ComputerCraft would attach at a position, without a computer.
     *
     * <p>
     * This is the provider chain an add-on needs when it builds a composite or a proxy block: it answers "what would
     * {@code peripheral.wrap} give me here", including whatever an earlier provider claimed. Not part of CC:
     * Tweaked's API; there the equivalent ({@code impl.Peripherals#getPeripheral}) is internal.
     * </p>
     *
     * @param world the world
     * @param x     block x
     * @param y     block y
     * @param z     block z
     * @param side  the face of the block the peripheral is attached from
     * @return the peripheral, or null when nothing claims that position
     */
    public static IPeripheral getPeripheralAt(World world, int x, int y, int z, int side) {
        findCC();
        if (computerCraft_getPeripheralAt != null) {
            try {
                return (IPeripheral) computerCraft_getPeripheralAt.invoke(null, world, x, y, z, side);
            } catch (Exception var6) {}
        }
        return null;
    }

    /**
     * Creates a virtual wired-network edge between two loaded ComputerCraft cable nodes.
     *
     * <p>
     * The edge merges packet routing, remote peripheral discovery, distance calculation, and invalidation propagation
     * without changing either network's physical topology. Multiple bridges between the same components are
     * deduplicated by the visited-set traversal, so parallel bridges and cycles cannot duplicate packets or loop.
     * </p>
     *
     * <p>
     * Server-thread only. Returns {@code null} when either argument is not a loaded server-side ComputerCraft wired
     * cable node, when both arguments are the same tile, or when the API implementation is unavailable. The caller
     * owns the returned handle and must call {@link IWiredNetworkBridge#detach()} when the link is removed.
     * ComputerCraft
     * does not persist bridges; they invalidate automatically when either endpoint tile is destroyed, invalidated, or
     * unloaded, and the caller recreates them after reload.
     * </p>
     *
     * @param a first endpoint tile
     * @param b second endpoint tile, in any loaded server-side world/dimension
     * @return a bridge handle, or {@code null} if the endpoints are invalid
     */
    public static IWiredNetworkBridge createWiredNetworkBridge(TileEntity a, TileEntity b) {
        if (a == null || b == null) {
            return null;
        }
        findCC();
        if (computerCraft_createWiredNetworkBridge != null) {
            try {
                return (IWiredNetworkBridge) computerCraft_createWiredNetworkBridge.invoke(null, a, b);
            } catch (Exception var3) {}
        }
        return null;
    }

    /**
     * Creates a virtual wired-network edge with optional visual arms at each endpoint.
     *
     * <p>
     * This is the visual-connection variant of {@link #createWiredNetworkBridge(TileEntity, TileEntity)}. The faces
     * only make the endpoint cables render an arm, extend their bounds, and orient their texture as if a cable
     * continued in that direction; they do not add a physical network edge in that direction or change traversal.
     * Use it when an add-on joins two cables through a non-cable block (for example a tunnel or a door) and wants the
     * cable to appear connected to that block. The endpoint tiles are still the cable nodes themselves.
     * </p>
     *
     * <p>
     * Each face is a {@code Facing}/ForgeDirection side (0-5) pointing from the endpoint cable toward the block it
     * should visually connect to. Passing {@code null} or {@link ForgeDirection#UNKNOWN} means no visible arm on that
     * endpoint, matching the behavior of the two-argument overload. The visual mask is transient, synced to clients
     * with the cable tile's description packet, and cleared automatically when the bridge detaches or either endpoint
     * unloads or invalidates.
     * </p>
     *
     * @param a              first endpoint cable tile
     * @param b              second endpoint cable tile
     * @param visibleFaceAtA face at {@code a} toward the block it should visually connect to, or null/UNKNOWN for none
     * @param visibleFaceAtB face at {@code b} toward the block it should visually connect to, or null/UNKNOWN for none
     * @return a bridge handle, or {@code null} if the endpoints are invalid
     */
    public static IWiredNetworkBridge createWiredNetworkBridge(TileEntity a, TileEntity b,
        ForgeDirection visibleFaceAtA, ForgeDirection visibleFaceAtB) {
        if (a == null || b == null) {
            return null;
        }
        findCC();
        if (computerCraft_createWiredNetworkBridgeWithFaces != null) {
            try {
                return (IWiredNetworkBridge) computerCraft_createWiredNetworkBridgeWithFaces.invoke(
                    null,
                    a,
                    b,
                    visibleFaceAtA == null ? ForgeDirection.UNKNOWN : visibleFaceAtA,
                    visibleFaceAtB == null ? ForgeDirection.UNKNOWN : visibleFaceAtB);
            } catch (Exception var5) {}
        }
        return null;
    }

    /**
     * Registers a decorator, which may wrap a peripheral ComputerCraft has already resolved.
     *
     * <p>
     * A provider answers for a block and the first non-null result wins, so nothing can add a method to an existing
     * peripheral through that route. A decorator runs afterwards and may return a replacement — the one-line body is
     * {@code GenericCombinedPeripheral.create(Arrays.asList(base, myModule), tile)}, which keeps the target, the type
     * list and {@code equals} correct.
     * </p>
     *
     * <p>
     * Safe to call from {@code preInit}: the chain is stored mod-wide, not owned by a provider, and it is consulted
     * after the whole provider chain regardless of registration time.
     * </p>
     *
     * @param decorator the decorator to add; ignored when null
     * @see IPeripheralDecorator
     */
    public static void registerPeripheralDecorator(IPeripheralDecorator decorator) {
        if (decorator != null) {
            findCC();
            if (computerCraft_registerPeripheralDecorator != null) {
                try {
                    computerCraft_registerPeripheralDecorator.invoke(null, decorator);
                } catch (Exception var2) {}
            }
        }
    }

    private static void findCC() {
        if (!ccSearched) {
            try {
                computerCraft = Class.forName("dan200.computercraft.ComputerCraft");
                computerCraft_getVersion = findCCMethod("getVersion", new Class[0]);
                computerCraft_createUniqueNumberedSaveDir = findCCMethod(
                    "createUniqueNumberedSaveDir",
                    new Class[] { World.class, String.class });
                computerCraft_createSaveDirMount = findCCMethod(
                    "createSaveDirMount",
                    new Class[] { World.class, String.class, long.class });
                computerCraft_createResourceMount = findCCMethod(
                    "createResourceMount",
                    new Class[] { Class.class, String.class, String.class });
                computerCraft_registerPeripheralProvider = findCCMethod(
                    "registerPeripheralProvider",
                    new Class[] { IPeripheralProvider.class });
                computerCraft_registerTurtleUpgrade = findCCMethod(
                    "registerTurtleUpgrade",
                    new Class[] { ITurtleUpgrade.class });
                computerCraft_registerBundledRedstoneProvider = findCCMethod(
                    "registerBundledRedstoneProvider",
                    new Class[] { IBundledRedstoneProvider.class });
                computerCraft_getDefaultBundledRedstoneOutput = findCCMethod(
                    "getDefaultBundledRedstoneOutput",
                    new Class[] { World.class, int.class, int.class, int.class, int.class });
                computerCraft_registerMediaProvider = findCCMethod(
                    "registerMediaProvider",
                    new Class[] { IMediaProvider.class });
                computerCraft_registerPermissionProvider = findCCMethod(
                    "registerPermissionProvider",
                    new Class[] { ITurtlePermissionProvider.class });
                computerCraft_registerRefuelHandler = findCCMethod(
                    "registerRefuelHandler",
                    new Class[] { TurtleRefuelHandler.class });
                computerCraft_registerPocketUpgrade = findCCMethod(
                    "registerPocketUpgrade",
                    new Class[] { IPocketUpgrade.class });
                computerCraft_registerEnergyAdapterFactory = findCCMethod(
                    "registerEnergyAdapterFactory",
                    new Class[] { IEnergyAdapterFactory.class });
                computerCraft_getPeripheralAt = findCCMethod(
                    "getPeripheralAt",
                    new Class[] { World.class, int.class, int.class, int.class, int.class });
                computerCraft_registerPeripheralDecorator = findCCMethod(
                    "registerPeripheralDecorator",
                    new Class[] { IPeripheralDecorator.class });
                computerCraft_createWiredNetworkBridge = findCCMethod(
                    "createWiredNetworkBridge",
                    new Class[] { TileEntity.class, TileEntity.class });
                computerCraft_createWiredNetworkBridgeWithFaces = findCCMethod(
                    "createWiredNetworkBridge",
                    new Class[] { TileEntity.class, TileEntity.class, ForgeDirection.class, ForgeDirection.class });
            } catch (Exception var4) {
                // Do not reference ComputerCraft.logger here: this lookup also runs when the mod is absent.
                org.apache.logging.log4j.LogManager.getLogger("ComputerCraftAPI")
                    .warn("ComputerCraftAPI: ComputerCraft not found.", var4);
            } finally {
                ccSearched = true;
            }
        }
    }

    private static Method findCCMethod(String name, Class[] args) {
        try {
            return computerCraft != null ? computerCraft.getMethod(name, args) : null;
        } catch (NoSuchMethodException var3) {
            org.apache.logging.log4j.LogManager.getLogger("ComputerCraftAPI")
                .warn("ComputerCraftAPI: ComputerCraft method " + name + " not found.", var3);
            return null;
        }
    }
}
