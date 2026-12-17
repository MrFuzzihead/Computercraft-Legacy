package dan200.computercraft;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.config.Property;
import net.minecraftforge.common.util.ForgeDirection;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.Mod.EventHandler;
import cpw.mods.fml.common.Mod.Instance;
import cpw.mods.fml.common.SidedProxy;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartedEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.event.FMLServerStoppedEvent;
import cpw.mods.fml.common.network.FMLEventChannel;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import cpw.mods.fml.relauncher.Side;
import dan200.computercraft.api.filesystem.IMount;
import dan200.computercraft.api.filesystem.IWritableMount;
import dan200.computercraft.api.media.IMedia;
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
import dan200.computercraft.core.filesystem.ComboMount;
import dan200.computercraft.core.filesystem.FileMount;
import dan200.computercraft.core.filesystem.JarMount;
import dan200.computercraft.impl.TurtleRefuelHandlers;
import dan200.computercraft.shared.common.DefaultBundledRedstoneProvider;
import dan200.computercraft.shared.computer.blocks.BlockCommandComputer;
import dan200.computercraft.shared.computer.blocks.BlockComputer;
import dan200.computercraft.shared.computer.blocks.TileComputer;
import dan200.computercraft.shared.computer.core.ClientComputerRegistry;
import dan200.computercraft.shared.computer.core.ComputerFamily;
import dan200.computercraft.shared.computer.core.ServerComputerRegistry;
import dan200.computercraft.shared.media.items.ItemDiskExpanded;
import dan200.computercraft.shared.media.items.ItemDiskLegacy;
import dan200.computercraft.shared.media.items.ItemPrintout;
import dan200.computercraft.shared.media.items.ItemTreasureDisk;
import dan200.computercraft.shared.network.ComputerCraftPacket;
import dan200.computercraft.shared.network.FileUploadPacket;
import dan200.computercraft.shared.network.PacketHandler;
import dan200.computercraft.shared.peripheral.chatbox.BlockChatBox;
import dan200.computercraft.shared.peripheral.common.BlockCable;
import dan200.computercraft.shared.peripheral.common.BlockPeripheral;
import dan200.computercraft.shared.peripheral.diskdrive.TileDiskDrive;
import dan200.computercraft.shared.peripheral.modem.BlockAdvancedWirelessModem;
import dan200.computercraft.shared.peripheral.modem.BlockWiredModemFull;
import dan200.computercraft.shared.peripheral.modem.TileCable;
import dan200.computercraft.shared.peripheral.printer.TilePrinter;
import dan200.computercraft.shared.peripheral.redstone.BlockRedstoneRelay;
import dan200.computercraft.shared.peripheral.speaker.BlockSpeaker;
import dan200.computercraft.shared.pocket.PocketUpgrades;
import dan200.computercraft.shared.pocket.items.ItemPocketComputer;
import dan200.computercraft.shared.proxy.ICCTurtleProxy;
import dan200.computercraft.shared.proxy.IComputerCraftProxy;
import dan200.computercraft.shared.turtle.blocks.BlockTurtle;
import dan200.computercraft.shared.turtle.blocks.TileTurtle;
import dan200.computercraft.shared.turtle.core.FurnaceRefuelHandler;
import dan200.computercraft.shared.turtle.refuel.ElectricRefuelIntegration;
import dan200.computercraft.shared.turtle.upgrades.TurtleAxe;
import dan200.computercraft.shared.turtle.upgrades.TurtleChatBox;
import dan200.computercraft.shared.turtle.upgrades.TurtleCraftingTable;
import dan200.computercraft.shared.turtle.upgrades.TurtleHoe;
import dan200.computercraft.shared.turtle.upgrades.TurtleModem;
import dan200.computercraft.shared.turtle.upgrades.TurtleShovel;
import dan200.computercraft.shared.turtle.upgrades.TurtleSpeaker;
import dan200.computercraft.shared.turtle.upgrades.TurtleSword;
import dan200.computercraft.shared.turtle.upgrades.TurtleTool;
import dan200.computercraft.shared.util.Colour;
import dan200.computercraft.shared.util.CreativeTabMain;
import dan200.computercraft.shared.util.IDAssigner;
import dan200.computercraft.shared.util.IEntityDropConsumer;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

// The mod ships Java 17+ bytecode, so every client and server that runs it is already on lwjgl3ify
// (which is what makes LWJGL2/Forge 1.7.10 work on a modern JVM). Declaring it here makes that
// explicit, and guarantees LWJGL3 - and so the SDL3 classes behind file drag-and-drop - is present.
@Mod(
    modid = ComputerCraft.MODID,
    name = ComputerCraft.MODID,
    version = Tags.VERSION,
    dependencies = "required-after:lwjgl3ify;after:ForgeMultipart")
public class ComputerCraft {

    public static final String MODID = "ComputerCraft";
    public static final Logger logger = LogManager.getLogger(MODID);

    public static final int diskDriveGUIID = 100;
    public static final int computerGUIID = 101;
    public static final int printerGUIID = 102;
    public static final int turtleGUIID = 103;
    public static final int printoutGUIID = 105;
    public static final int pocketComputerGUIID = 106;
    public static boolean http_enable = true;
    public static String http_whitelist = "*";
    public static String http_blacklist = "";
    public static int http_max_requests = 16;
    public static int http_max_websockets = 4;
    public static int http_max_download = 16 * 1024 * 1024;
    public static int http_threads = 8;
    public static int http_timeout = 30000;
    public static boolean http_allow_local = false;
    public static int upload_size_limit = 512 * 1024;
    public static boolean disable_lua51_features = false;
    public static boolean enableCommandBlock = false;
    public static boolean turtlesNeedFuel = true;
    public static int turtleFuelLimit = 20000;
    public static int advancedTurtleFuelLimit = 100000;
    public static boolean turtlesObeyBlockProtection = true;
    public static boolean turtlesCanPush = true;
    public static int monitorLightLevel = 7;
    public static int advancedMonitorLightLevel = 10;
    public static boolean funNames = true;
    public static String[] turtleDisabledActions = new String[0];
    /**
     * EU a turtle pays for one unit of fuel when refuelling from an IC2 electric item, e.g. 25 means a 10000 EU
     * battery is worth 400 fuel. Zero or less disables IC2 refuelling.
     */
    public static int turtleEuRefuelAmount = 25;
    /**
     * RF a turtle pays for one unit of fuel when refuelling from a CoFH energy item, e.g. 100 means a 1,000,000 RF
     * capacitor is worth 10,000 fuel (capped by the turtle's own tank). Zero or less disables RF refuelling.
     */
    public static int turtleRfRefuelAmount = 100;
    public static int computerThreadTimeout = 7000;
    public static int computerThreads = 4;
    public static String biosPath = "/assets/computercraft/lua/bios.lua";
    public static final String BIOS_PATH = "/assets/computercraft/lua/bios.lua";
    public static boolean bigInteger = false;
    public static boolean bitop = false;
    public static int maxFilesHandles = 1024;
    public static boolean timeoutError = false;
    public static boolean debug = false;
    public static boolean enableTurtles = true;
    public static String cc_default_settings = "";
    public static final int terminalWidth_computer = 51;
    public static final int terminalHeight_computer = 19;
    public static final int terminalWidth_turtle = 39;
    public static final int terminalHeight_turtle = 13;
    public static final int terminalWidth_pocketComputer = 26;
    public static final int terminalHeight_pocketComputer = 20;
    public static int modem_range = 64;
    public static int modem_highAltitudeRange = 384;
    public static int modem_rangeDuringStorm = 16;
    public static int modem_highAltitudeRangeDuringStorm = 96;
    public static int speaker_max_notes_per_tick = 8;
    public static int speaker_audio_range = 256;
    public static String speaker_transport_format = "dfpwm";
    public static int chatbox_max_range = -1;
    /**
     * Whether the generic capability providers ({@code inventory} / {@code fluid_storage} / {@code energy_storage})
     * are consulted after every registered provider, as CC: Tweaked does, instead of at the point ComputerCraft
     * registers them.
     *
     * <p>
     * When true (the default), an add-on provider always sees a machine tile before it becomes {@code inventory},
     * which is what lets an add-on extend that machine. When false, the old behaviour is restored: a block mods are
     * likely to adapt is already wrapped by the time their provider runs. Config key
     * {@code peripheral.genericProviderLast}.
     * </p>
     */
    public static boolean peripheralGenericProviderLast = true;
    /**
     * Whether the optional ForgeMultipart integration (multipart cables and wired modems) is enabled when a supported
     * ForgeMultipart (2.0.0+) is installed. Config key {@code peripheral.enableForgeMultipart}.
     */
    public static boolean enableForgeMultipart = true;
    public static int npc_detector_max_range = 64;
    public static int computerSpaceLimit = 1000000;
    public static int floppySpaceLimit = 125000;
    public static int treasureDiskLootFrequency = 1;
    public static ClientComputerRegistry clientComputerRegistry = new ClientComputerRegistry();
    public static ServerComputerRegistry serverComputerRegistry = new ServerComputerRegistry();
    public static FMLEventChannel networkEventChannel;
    public static CreativeTabMain mainCreativeTab;
    private static List<IPeripheralProvider> peripheralProviders = new ArrayList<>();
    /**
     * Providers consulted only after every entry in {@link #peripheralProviders} has said no, so that the generic
     * capability peripherals never shadow an add-on's result. See {@link #peripheralGenericProviderLast}.
     */
    private static List<IPeripheralProvider> genericPeripheralProviders = new ArrayList<>();
    /**
     * Copy-on-write list: read on every peripheral lookup, written only during init.
     *
     * @see #registerEnergyAdapterFactory
     */
    private static volatile List<IEnergyAdapterFactory> energyAdapterFactories = java.util.Collections.emptyList();
    /** Highest priority first; ties keep registration order. See {@link #registerPeripheralDecorator}. */
    private static volatile List<IPeripheralDecorator> peripheralDecorators = java.util.Collections.emptyList();
    /**
     * Set while a decorator is running, so a decorator that calls back into {@link #getPeripheralAt} for the same
     * position gets the undecorated peripheral instead of recursing until the stack ends.
     */
    private static final ThreadLocal<Boolean> s_decorating = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static List<IBundledRedstoneProvider> bundledRedstoneProviders = new ArrayList<>();
    private static List<IMediaProvider> mediaProviders = new ArrayList<>();
    private static List<ITurtlePermissionProvider> permissionProviders = new ArrayList<>();
    @Instance(value = ComputerCraft.MODID)
    public static ComputerCraft instance;
    @SidedProxy(
        clientSide = "dan200.computercraft.client.proxy.ComputerCraftProxyClient",
        serverSide = "dan200.computercraft.server.proxy.ComputerCraftProxyServer")
    public static IComputerCraftProxy proxy;
    @SidedProxy(
        clientSide = "dan200.computercraft.client.proxy.CCTurtleProxyClient",
        serverSide = "dan200.computercraft.server.proxy.CCTurtleProxyServer")
    public static ICCTurtleProxy turtleProxy;

    @EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        Configuration config = new Configuration(event.getSuggestedConfigurationFile());
        config.load();
        Property prop = config.get("general", "http_enable", http_enable);
        prop.comment = "Enable the \"http\" API on Computers (see \"http_whitelist\" for more fine grained control than this)";
        http_enable = prop.getBoolean(http_enable);
        prop = config.get("general", "http_whitelist", http_whitelist);
        prop.comment = "A semicolon limited list of wildcards for domains that can be accessed through the \"http\" API on Computers. Set this to \"*\" to access to the entire internet. Example: \"*.pastebin.com;*.github.com;*.computercraft.info\" will restrict access to just those 3 domains.";
        http_whitelist = prop.getString();
        prop = config.get("general", "http_blacklist", http_blacklist);
        prop.comment = "A semicolon limited list of wildcards for domains that can NOT be accessed through the \"http\" API on Computers, even if they are also whitelisted. Example: \"*.storage.googleapis.com\" will block access to just that domain.";
        http_blacklist = prop.getString();
        dan200.computercraft.core.apis.HTTPRequest.prepareDomainPatterns();
        prop = config.get("general", "http_max_requests", http_max_requests);
        prop.comment = "The maximum number of HTTP requests a computer can have in flight at one time. Set to 0 for no limit.";
        http_max_requests = Math.max(0, prop.getInt());
        prop = config.get("general", "http_max_websockets", http_max_websockets);
        prop.comment = "The maximum number of websocket connections a computer can have open at one time. Set to 0 for no limit.";
        http_max_websockets = Math.max(0, prop.getInt());
        prop = config.get("general", "http_max_download", http_max_download);
        prop.comment = "The maximum size (in bytes) of a HTTP response body. Requests whose response exceeds this limit are aborted. Set to 0 for no limit.";
        http_max_download = Math.max(0, prop.getInt());
        prop = config.get("general", "http_threads", http_threads);
        prop.comment = "The number of threads shared by all computers for performing HTTP requests. Requests above this number are queued until a thread is free.";
        http_threads = Math.max(1, prop.getInt());
        prop = config.get("general", "http_timeout", http_timeout);
        prop.comment = "The default time (in milliseconds) to wait for a HTTP request before giving up. Set to 0 for no timeout.";
        http_timeout = Math.max(0, prop.getInt());
        prop = config.get("general", "http_allow_local", http_allow_local);
        prop.comment = "Allow HTTP and websocket requests to private, loopback, link-local and CGNAT addresses. Leave false to stop computers reaching the server's own network (routers, cloud metadata, LAN services).";
        http_allow_local = prop.getBoolean(http_allow_local);
        prop = config.get("general", "upload_size_limit", upload_size_limit);
        prop.comment = "The maximum size (in bytes) of the files a player may drop onto a computer, in total and per file. Applies to the drag-and-drop upload from a lwjgl3ify client; set to 0 to disable file uploads entirely.";
        upload_size_limit = Math.max(0, prop.getInt());
        prop = config.get("general", "disable_lua51_features", disable_lua51_features);
        prop.comment = "Set this to true to disable Lua 5.1 functions that will be removed in a future update. Useful for ensuring forward compatibility of your programs now.";
        disable_lua51_features = prop.getBoolean(disable_lua51_features);
        prop = config.get("general", "enableCommandBlock", enableCommandBlock);
        prop.comment = "Enable Command Block peripheral support";
        enableCommandBlock = prop.getBoolean(enableCommandBlock);
        prop = config.get("general", "modem_range", modem_range);
        prop.comment = "The range of Wireless Modems at low altitude in clear weather, in meters";
        modem_range = Math.min(prop.getInt(), 100000);
        prop = config.get("general", "modem_highAltitudeRange", modem_highAltitudeRange);
        prop.comment = "The range of Wireless Modems at maximum altitude in clear weather, in meters";
        modem_highAltitudeRange = Math.min(prop.getInt(), 100000);
        prop = config.get("general", "modem_rangeDuringStorm", modem_rangeDuringStorm);
        prop.comment = "The range of Wireless Modems at low altitude in stormy weather, in meters";
        modem_rangeDuringStorm = Math.min(prop.getInt(), 100000);
        prop = config.get("general", "modem_highAltitudeRangeDuringStorm", modem_highAltitudeRangeDuringStorm);
        prop.comment = "The range of Wireless Modems at maximum altitude in stormy weather, in meters";
        modem_highAltitudeRangeDuringStorm = Math.min(prop.getInt(), 100000);
        prop = config.get("general", "speaker_max_notes_per_tick", speaker_max_notes_per_tick);
        prop.comment = "The maximum number of notes a Speaker can play per game tick";
        speaker_max_notes_per_tick = Math.max(1, prop.getInt());
        prop = config.get("general", "speaker_audio_range", speaker_audio_range);
        prop.comment = "The range (in blocks) over which Speaker audio packets are sent; approximates chunk-tracking (default 256 ≈ 16 chunks)";
        speaker_audio_range = Math.max(1, prop.getInt());
        prop = config.get("general", "chatbox_max_range", chatbox_max_range);
        prop.comment = "Maximum range (in blocks) for the Chat Box say/tell methods. -1 = infinite.";
        chatbox_max_range = prop.getInt();
        prop = config.get("peripheral", "npc_detector_max_range", npc_detector_max_range);
        prop.comment = "Maximum scan radius (in blocks) for the NPC Detector peripheral.";
        npc_detector_max_range = Math.max(1, Math.min(prop.getInt(), 256));
        prop = config.get("general", "computerSpaceLimit", computerSpaceLimit);
        prop.comment = "The disk space limit for computers and turtles, in bytes";
        computerSpaceLimit = prop.getInt();
        prop = config.get("general", "floppySpaceLimit", floppySpaceLimit);
        prop.comment = "The disk space limit for floppy disks, in bytes";
        floppySpaceLimit = prop.getInt();
        prop = config.get("general", "treasureDiskLootFrequency", treasureDiskLootFrequency);
        prop.comment = "The frequency that treasure disks will be found in dungeon chests, from 0 to 100. Increase this value if running a modpack with lots of mods that add dungeon loot, or you just want more treasure disks. Set to 0 to disable treasure disks.";
        treasureDiskLootFrequency = prop.getInt();
        prop = config.get("general", "turtlesNeedFuel", turtlesNeedFuel);
        prop.comment = "Set whether Turtles require fuel to move";
        turtlesNeedFuel = prop.getBoolean(turtlesNeedFuel);
        prop = config.get("general", "turtleFuelLimit", turtleFuelLimit);
        prop.comment = "The fuel limit for Turtles";
        turtleFuelLimit = prop.getInt(turtleFuelLimit);
        prop = config.get("general", "advancedTurtleFuelLimit", advancedTurtleFuelLimit);
        prop.comment = "The fuel limit for Advanced Turtles";
        advancedTurtleFuelLimit = prop.getInt(advancedTurtleFuelLimit);
        prop = config.get("general", "turtlesObeyBlockProtection", turtlesObeyBlockProtection);
        prop.comment = "If set to true, Turtles will be unable to build, dig, or enter protected areas (such as near the server spawn point)";
        turtlesObeyBlockProtection = prop.getBoolean(turtlesObeyBlockProtection);
        prop = config.get("general", "turtlesCanPush", turtlesCanPush);
        prop.comment = "If set to true, Turtles will push entities out of the way instead of stopping if there is space to do so";
        turtlesCanPush = prop.getBoolean(turtlesCanPush);
        prop = config.get("general", "monitorLightLevel", monitorLightLevel);
        prop.comment = "The light level emitted by normal monitors";
        monitorLightLevel = prop.getInt(monitorLightLevel);
        prop = config.get("general", "advancedMonitorLightLevel", advancedMonitorLightLevel);
        prop.comment = "The light level emitted by advanced monitors";
        advancedMonitorLightLevel = prop.getInt(advancedMonitorLightLevel);
        prop = config.get("general", "funNames", funNames);
        prop.comment = "Fun actions for turtle names";
        funNames = prop.getBoolean(funNames);
        prop = config.get("general", "turtleDisabledActions", turtleDisabledActions);
        prop.comment = "Disabled turtle actions: (compare, compareTo, craft, detect, dig, drop, equip, inspect, move, place, refuel, select, suck, tool, turn).";
        turtleDisabledActions = prop.getStringList();
        prop = config.get("general", "turtleEuRefuelAmount", turtleEuRefuelAmount);
        prop.comment = "EU required for one unit of turtle fuel when refuelling from an IC2 electric item. 0 disables IC2 refuelling.";
        turtleEuRefuelAmount = prop.getInt(turtleEuRefuelAmount);
        prop = config.get("general", "turtleRfRefuelAmount", turtleRfRefuelAmount);
        prop.comment = "RF required for one unit of turtle fuel when refuelling from a CoFH energy item. 0 disables RF refuelling.";
        turtleRfRefuelAmount = prop.getInt(turtleRfRefuelAmount);
        prop = config.get("general", "computerThreadTimeout", computerThreadTimeout);
        prop.comment = "The maximum time (in milliseconds) a computer thread is allowed to run before being considered crashed";
        computerThreadTimeout = prop.getInt();
        prop = config.get("general", "computerThreads", computerThreads);
        prop.comment = "The number of computer executor threads. Tasks are still serialized per computer, but more threads let more computers run concurrently.";
        computerThreads = Math.max(1, prop.getInt());
        prop = config.get("general", "biosPath", biosPath);
        prop.comment = "The path to the bios file loaded into computers and turtles";
        biosPath = prop.getString();
        prop = config.get("general", "bigInteger", bigInteger);
        prop.comment = "Enable the BigInteger API in Lua.";
        bigInteger = prop.getBoolean();
        if (config.hasKey("general", "cobalt")) {
            logger.warn(
                "The 'cobalt' config key in ComputerCraft.cfg is no longer recognised. "
                    + "Cobalt is now always the active Lua engine. You can safely remove this key.");
        }
        prop = config.get("general", "bitop", bitop);
        prop.comment = "Enable the BitOp API in Lua.";
        bitop = prop.getBoolean();
        prop = config.get("general", "maxFilesHandles", maxFilesHandles);
        prop.comment = "Maximum number of file handles a single computer can have open";
        maxFilesHandles = prop.getInt();
        prop = config.get("general", "timeoutError", timeoutError);
        prop.comment = "Error much earlier on a timeout. Note: This only applies to the Cobalt VM.";
        timeoutError = prop.getBoolean();
        prop = config.get("general", "debug", debug);
        prop.comment = "Enable the debug API. This is NOT recommended for servers, use at your own risk. It should be safe on servers if using Cobalt though.";
        debug = prop.getBoolean();
        prop = config.get("general", "enableTurtles", enableTurtles);
        prop.comment = "Set to false to disable turtles entirely";
        enableTurtles = prop.getBoolean(enableTurtles);
        prop = config.get("general", "cc_default_settings", cc_default_settings);
        prop.comment = "A comma-separated list of default settings to apply when the settings API is loaded, e.g. \"shell.autocomplete=false,lua.autocomplete=false\". Populates the _CC_DEFAULT_SETTINGS Lua global.";
        cc_default_settings = prop.getString();
        prop = config.get("general", "speaker_transport_format", speaker_transport_format);
        prop.comment = "The format to use for transmitting audio from speakers: 'dfpwm' (compressed, default) or 'pcm' (lossless).";
        speaker_transport_format = prop.getString();
        prop = config.get("peripheral", "genericProviderLast", peripheralGenericProviderLast);
        prop.comment = "Consult the generic inventory/fluid_storage/energy_storage provider after every registered "
            + "peripheral provider (CC: Tweaked's order) instead of at ComputerCraft's registration point. Setting "
            + "this to false restores the old behaviour, where an add-on provider never sees an inventory tile.";
        peripheralGenericProviderLast = prop.getBoolean(peripheralGenericProviderLast);
        prop = config.get("peripheral", "enableForgeMultipart", enableForgeMultipart);
        prop.comment = "Enable ForgeMultipart integration (multipart cables and wired modems) when ForgeMultipart 2.0.0 or newer is installed.";
        enableForgeMultipart = prop.getBoolean(enableForgeMultipart);
        config.save();
        networkEventChannel = NetworkRegistry.INSTANCE.newEventDrivenChannel("CC");
        networkEventChannel.register(new PacketHandler());
        proxy.preInit();
        turtleProxy.preInit();
    }

    @EventHandler
    public void init(FMLInitializationEvent event) {
        // Fuel handlers before anything can refuel a turtle. The furnace handler is ComputerCraft's own; the electric
        // ones are added when IC2 or CoFH Core is present, and keep themselves out of the classpath otherwise.
        registerRefuelHandler(new FurnaceRefuelHandler());
        ElectricRefuelIntegration.register();
        proxy.init();
        turtleProxy.init();
        dan200.computercraft.compat.fmp.FmpCompat.init();
    }

    @EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        // Deferred until postInit so all mods (including CustomNPCs) have completed their own init.
        registerCustomNpcCompat();
    }

    private static void registerCustomNpcCompat() {
        try {
            if (noppes.npcs.api.AbstractNpcAPI.IsAvailable()) {
                FMLCommonHandler.instance()
                    .bus()
                    .register(dan200.computercraft.compat.customnpcs.LoadedNpcIndex.instance());
                noppes.npcs.api.AbstractNpcAPI.Instance()
                    .events()
                    .register(new dan200.computercraft.compat.customnpcs.chatbox.CustomNpcChatBoxBridge());
                logger.info("[ComputerCraft] CustomNPCs detected — ChatBox NPC event forwarding enabled.");
                noppes.npcs.api.AbstractNpcAPI.Instance()
                    .events()
                    .register(new dan200.computercraft.compat.customnpcs.peripheral.npcinterface.NpcInterfaceBridge());
                logger.info("[ComputerCraft] CustomNPCs detected — NPC Interface peripheral event forwarding enabled.");
            }
        } catch (Throwable t) {
            // CustomNPCs is absent or incompatible — silently skip registration.
            logger.debug("[ComputerCraft] CustomNPCs not available: {}", t.getMessage());
        }
    }

    @EventHandler
    public void onServerStarting(FMLServerStartingEvent event) {
        ItemTreasureDisk.registerDungeonLoot();
        // /computercraft: list, turn on and shut down computers.
        event.registerServerCommand(new dan200.computercraft.shared.command.CommandComputerCraft());
    }

    @EventHandler
    public void onServerStart(FMLServerStartedEvent event) {
        if (FMLCommonHandler.instance()
            .getEffectiveSide() == Side.SERVER) {
            serverComputerRegistry.reset();
            ItemPocketComputer.clearPocketAPIs();
        }
    }

    @EventHandler
    public void onServerStopped(FMLServerStoppedEvent event) {
        try {
            dan200.computercraft.compat.customnpcs.LoadedNpcIndex.instance()
                .clear();
        } catch (LinkageError ignored) {
            // Optional CustomNPCs classes may be absent.
        }
        if (FMLCommonHandler.instance()
            .getEffectiveSide() == Side.SERVER) {
            serverComputerRegistry.reset();
            ItemPocketComputer.clearPocketAPIs();
        }
    }

    public static String getVersion() {
        return Tags.VERSION;
    }

    public static boolean isClient() {
        return proxy.isClient();
    }

    public static boolean getGlobalCursorBlink() {
        return proxy.getGlobalCursorBlink();
    }

    public static Object getFixedWidthFontRenderer() {
        return proxy.getFixedWidthFontRenderer();
    }

    public static void playRecord(String record, String recordInfo, World world, int x, int y, int z) {
        proxy.playRecord(record, recordInfo, world, x, y, z);
    }

    public static String getRecordInfo(ItemStack recordStack) {
        return proxy.getRecordInfo(recordStack);
    }

    public static void openDiskDriveGUI(EntityPlayer player, TileDiskDrive drive) {
        player.openGui(instance, diskDriveGUIID, player.getEntityWorld(), drive.xCoord, drive.yCoord, drive.zCoord);
    }

    public static void openComputerGUI(EntityPlayer player, TileComputer computer) {
        player.openGui(
            instance,
            computerGUIID,
            player.getEntityWorld(),
            computer.xCoord,
            computer.yCoord,
            computer.zCoord);
    }

    public static void openPrinterGUI(EntityPlayer player, TilePrinter printer) {
        player.openGui(instance, printerGUIID, player.getEntityWorld(), printer.xCoord, printer.yCoord, printer.zCoord);
    }

    public static void openTurtleGUI(EntityPlayer player, TileTurtle turtle) {
        player.openGui(instance, turtleGUIID, player.getEntityWorld(), turtle.xCoord, turtle.yCoord, turtle.zCoord);
    }

    public static void openPrintoutGUI(EntityPlayer player) {
        player.openGui(instance, printoutGUIID, player.getEntityWorld(), 0, 0, 0);
    }

    public static void openPocketComputerGUI(EntityPlayer player) {
        player.openGui(instance, pocketComputerGUIID, player.getEntityWorld(), 0, 0, 0);
    }

    public static File getBaseDir() {
        return FMLCommonHandler.instance()
            .getMinecraftServerInstance()
            .getFile(".");
    }

    public static File getResourcePackDir() {
        return new File(getBaseDir(), "resourcepacks");
    }

    public static File getWorldDir(World world) {
        return proxy.getWorldDir(world);
    }

    private static FMLProxyPacket encode(ComputerCraftPacket packet) {
        ByteBuf buffer = Unpooled.buffer();
        packet.toBytes(buffer);
        return new FMLProxyPacket(buffer, "CC");
    }

    public static void sendToPlayer(EntityPlayer player, ComputerCraftPacket packet) {
        networkEventChannel.sendTo(encode(packet), (EntityPlayerMP) player);
    }

    public static void sendToAllPlayers(ComputerCraftPacket packet) {
        networkEventChannel.sendToAll(encode(packet));
    }

    public static void sendToAllAround(ComputerCraftPacket packet, net.minecraft.world.World world, double x, double y,
        double z, double range) {
        networkEventChannel.sendToAllAround(
            encode(packet),
            new NetworkRegistry.TargetPoint(world.provider.dimensionId, x, y, z, range));
    }

    public static void sendToServer(ComputerCraftPacket packet) {
        networkEventChannel.sendToServer(encode(packet));
    }

    /**
     * Sends a payload that has its own codec (currently only file uploads) to the server, instead of
     * the generic {@link ComputerCraftPacket} format.
     */
    public static void sendRawToServer(FileUploadPacket packet) {
        ByteBuf buffer = Unpooled.buffer();
        packet.encode(buffer);
        networkEventChannel.sendToServer(new FMLProxyPacket(buffer, "CC"));
    }

    public static void handlePacket(ComputerCraftPacket packet, EntityPlayer player) {
        proxy.handlePacket(packet, player);
    }

    public static boolean isPlayerOpped(EntityPlayer player) {
        MinecraftServer server = MinecraftServer.getServer();
        return server != null ? server.getConfigurationManager()
            .func_152596_g(player.getGameProfile()) : false;
    }

    public static void registerPermissionProvider(ITurtlePermissionProvider provider) {
        if (provider != null && !permissionProviders.contains(provider)) {
            permissionProviders.add(provider);
        }
    }

    public static boolean isBlockEnterable(World world, int x, int y, int z, EntityPlayer player) {
        MinecraftServer server = MinecraftServer.getServer();
        if (server != null && !world.isRemote && server.isBlockProtected(world, x, y, z, player)) {
            return false;
        } else {
            for (int i = 0; i < permissionProviders.size(); i++) {
                ITurtlePermissionProvider provider = permissionProviders.get(i);
                if (!provider.isBlockEnterable(world, x, y, z)) {
                    return false;
                }
            }

            return true;
        }
    }

    public static boolean isBlockEditable(World world, int x, int y, int z, EntityPlayer player) {
        MinecraftServer server = MinecraftServer.getServer();
        if (server != null && !world.isRemote && server.isBlockProtected(world, x, y, z, player)) {
            return false;
        } else {
            for (int i = 0; i < permissionProviders.size(); i++) {
                ITurtlePermissionProvider provider = permissionProviders.get(i);
                if (!provider.isBlockEditable(world, x, y, z)) {
                    return false;
                }
            }

            return true;
        }
    }

    public static void registerPeripheralProvider(IPeripheralProvider provider) {
        if (provider != null && !peripheralProviders.contains(provider)) {
            peripheralProviders.add(provider);
        }
    }

    /**
     * Registers a provider of ComputerCraft's own generic capability peripherals.
     *
     * <p>
     * With {@link #peripheralGenericProviderLast} (the default) the provider goes into the second pass, so it is only
     * asked after every ordinary provider has declined. With it disabled the provider is registered as an ordinary
     * one, which reproduces the pre-3.4 ordering for packs that need it.
     * </p>
     *
     * @param provider the provider to add; ignored if null or already registered
     */
    public static void registerGenericPeripheralProvider(IPeripheralProvider provider) {
        if (provider == null) {
            return;
        }
        List<IPeripheralProvider> target = peripheralGenericProviderLast ? genericPeripheralProviders
            : peripheralProviders;
        if (!target.contains(provider)) {
            target.add(provider);
        }
    }

    /**
     * Registers a factory that adapts tiles into an {@code energy_storage} peripheral.
     *
     * <p>
     * This is how an add-on adds an energy system ComputerCraft does not know about (EU, MJ, ...) without shadowing
     * the type. Factories are asked in registration order and the first one that recognises a tile wins, so register
     * more specific factories first. The built-in CoFH RF factory is registered by ComputerCraft at init.
     * </p>
     *
     * @param factory the factory to add; ignored if null or already registered
     * @see dan200.computercraft.api.ComputerCraftAPI#registerEnergyAdapterFactory
     */
    public static synchronized void registerEnergyAdapterFactory(IEnergyAdapterFactory factory) {
        if (factory == null || energyAdapterFactories.contains(factory)) {
            return;
        }
        List<IEnergyAdapterFactory> next = new ArrayList<>(energyAdapterFactories);
        next.add(factory);
        energyAdapterFactories = java.util.Collections.unmodifiableList(next);
    }

    /**
     * @return the registered energy adapter factories, in registration order; never null
     */
    public static List<IEnergyAdapterFactory> getEnergyAdapterFactories() {
        return energyAdapterFactories;
    }

    /**
     * Registers a decorator, which may wrap a peripheral ComputerCraft has already resolved.
     *
     * <p>
     * Decorators run after the whole provider chain, so they reach peripherals no provider of yours can:
     * ComputerCraft's
     * own {@code inventory} / {@code fluid_storage} / {@code energy_storage}, its blocks, and other mods' results.
     * They run in descending {@link IPeripheralDecorator#getPriority() priority}, each seeing the previous one's
     * result.
     * </p>
     *
     * @param decorator the decorator to add; ignored if null or already registered
     * @see dan200.computercraft.api.ComputerCraftAPI#registerPeripheralDecorator
     */
    public static synchronized void registerPeripheralDecorator(IPeripheralDecorator decorator) {
        if (decorator == null || peripheralDecorators.contains(decorator)) {
            return;
        }
        List<IPeripheralDecorator> next = new ArrayList<>(peripheralDecorators);
        next.add(decorator);
        // Stable sort: java.util.List#sort is, so equal priorities keep registration order.
        next.sort((a, b) -> Integer.compare(b.getPriority(), a.getPriority()));
        peripheralDecorators = java.util.Collections.unmodifiableList(next);
    }

    /**
     * @return the registered decorators, highest priority first; never null
     */
    public static List<IPeripheralDecorator> getPeripheralDecorators() {
        return peripheralDecorators;
    }

    public static void registerBundledRedstoneProvider(IBundledRedstoneProvider provider) {
        if (provider != null && !bundledRedstoneProviders.contains(provider)) {
            bundledRedstoneProviders.add(provider);
        }
    }

    public static void registerMediaProvider(IMediaProvider provider) {
        if (provider != null && !mediaProviders.contains(provider)) {
            mediaProviders.add(provider);
        }
    }

    public static IPeripheral getPeripheralAt(World world, int x, int y, int z, int side) {
        IPeripheral peripheral = findPeripheral(world, x, y, z, side, peripheralProviders);
        if (peripheral == null) {
            // Second pass: the generic capability providers, so an add-on always gets a chance at a tile before it
            // becomes inventory/fluid_storage/energy_storage. See GenericPeripheralProvider.
            peripheral = findPeripheral(world, x, y, z, side, genericPeripheralProviders);
        }
        return decoratePeripheral(world, x, y, z, side, peripheral);
    }

    /**
     * Reflective target for {@link dan200.computercraft.api.ComputerCraftAPI#createWiredNetworkBridge}. Implemented in
     * {@link TileCable} because bridge lifecycle and server-thread checks belong to the wired network tiles.
     */
    public static IWiredNetworkBridge createWiredNetworkBridge(TileEntity a, TileEntity b) {
        return TileCable.createWiredNetworkBridge(a, b);
    }

    /**
     * Reflective target for the visual-face overload of
     * {@link dan200.computercraft.api.ComputerCraftAPI#createWiredNetworkBridge}.
     */
    public static IWiredNetworkBridge createWiredNetworkBridge(TileEntity a, TileEntity b,
        ForgeDirection visibleFaceAtA, ForgeDirection visibleFaceAtB) {
        return TileCable.createWiredNetworkBridge(a, b, visibleFaceAtA, visibleFaceAtB);
    }

    /**
     * Runs the decorator chain over a resolved peripheral.
     *
     * <p>
     * Decorators are consulted on every resolution, which happens per side per neighbour change, so they are expected
     * to be cheap and stateless; the merge primitive exists so that is easy to obey.
     * </p>
     */
    private static IPeripheral decoratePeripheral(World world, int x, int y, int z, int side, IPeripheral base) {
        if (base == null || peripheralDecorators.isEmpty() || s_decorating.get()) {
            return base;
        }

        IPeripheral current = base;
        s_decorating.set(Boolean.TRUE);
        try {
            for (IPeripheralDecorator decorator : peripheralDecorators) {
                try {
                    IPeripheral decorated = decorator.decorate(world, x, y, z, side, current);
                    if (decorated != null) {
                        current = decorated;
                    }
                } catch (Exception e) {
                    if (s_failedPeripheralDecorators.add(decorator)) {
                        logger.error(
                            "Peripheral decorator " + decorator.getClass()
                                .getName()
                                + " errored while decorating "
                                + x
                                + ","
                                + y
                                + ","
                                + z
                                + " side "
                                + side
                                + "; it will be skipped from now on (further failures from it are not logged)",
                            e);
                    }
                }
            }
        } finally {
            s_decorating.set(Boolean.FALSE);
        }
        return current;
    }

    /**
     * Providers already reported as broken, so a bug does not flood the log once per lookup (which happens per
     * neighbour change, per side, per computer).
     */
    private static final java.util.Set<IPeripheralProvider> s_failedPeripheralProviders = java.util.Collections
        .newSetFromMap(new java.util.WeakHashMap<IPeripheralProvider, Boolean>());

    /** Decorators already reported as broken, for the same reason as {@link #s_failedPeripheralProviders}. */
    private static final java.util.Set<IPeripheralDecorator> s_failedPeripheralDecorators = java.util.Collections
        .newSetFromMap(new java.util.WeakHashMap<IPeripheralDecorator, Boolean>());

    /**
     * Asks each provider in turn and returns the first non-null result.
     *
     * <p>
     * A provider that throws is skipped and reported once. Before this, the exception was swallowed silently, so an
     * add-on provider that always threw looked exactly like one that always declined.
     * </p>
     */
    private static IPeripheral findPeripheral(World world, int x, int y, int z, int side,
        List<IPeripheralProvider> providers) {
        for (IPeripheralProvider handler : providers) {
            try {
                IPeripheral peripheral = handler.getPeripheral(world, x, y, z, side);
                if (peripheral != null) {
                    return peripheral;
                }
            } catch (Exception e) {
                if (s_failedPeripheralProviders.add(handler)) {
                    logger.error(
                        "Peripheral provider " + handler.getClass()
                            .getName()
                            + " errored while resolving "
                            + x
                            + ","
                            + y
                            + ","
                            + z
                            + " side "
                            + side
                            + "; it will be skipped from now on (further failures from it are not logged)",
                        e);
                }
            }
        }
        return null;
    }

    public static int getDefaultBundledRedstoneOutput(World world, int x, int y, int z, int side) {
        return y >= 0 && y < world.getHeight()
            ? DefaultBundledRedstoneProvider.getDefaultBundledRedstoneOutput(world, x, y, z, side)
            : -1;
    }

    public static int getBundledRedstoneOutput(World world, int x, int y, int z, int side) {
        if (y >= 0 && y < world.getHeight()) {
            int combinedSignal = -1;

            for (IBundledRedstoneProvider handler : bundledRedstoneProviders) {
                try {
                    int signal = handler.getBundledRedstoneOutput(world, x, y, z, side);
                    if (signal >= 0) {
                        if (combinedSignal < 0) {
                            combinedSignal = signal & 65535;
                        } else {
                            combinedSignal |= signal & 65535;
                        }
                    }
                } catch (Exception var9) {}
            }

            return combinedSignal;
        } else {
            return -1;
        }
    }

    public static IMedia getMedia(ItemStack stack) {
        if (stack != null) {
            for (IMediaProvider handler : mediaProviders) {
                try {
                    IMedia media = handler.getMedia(stack);
                    if (media != null) {
                        return media;
                    }
                } catch (Exception var4) {}
            }

            return null;
        } else {
            return null;
        }
    }

    public static int createUniqueNumberedSaveDir(World world, String parentSubPath) {
        return IDAssigner.getNextIDFromDirectory(new File(getWorldDir(world), parentSubPath));
    }

    public static IWritableMount createSaveDirMount(World world, String subPath, long capacity) {
        try {
            return new FileMount(new File(getWorldDir(world), subPath), capacity);
        } catch (Exception var5) {
            return null;
        }
    }

    public static IMount createResourceMount(Class modClass, String domain, String subPath) {
        List<IMount> mounts = new ArrayList<>();
        subPath = "assets/" + domain + "/" + subPath;
        File codeDir = getDebugCodeDir();
        if (codeDir != null) {
            File subResource = new File(codeDir, subPath);
            if (subResource.exists()) {
                IMount resourcePackMount = new FileMount(subResource, 0L);
                mounts.add(resourcePackMount);
            }
        }

        File modJar = getContainingJar(modClass);
        if (modJar != null) {
            try {
                IMount jarMount = new JarMount(modJar, subPath);
                mounts.add(jarMount);
            } catch (IOException var13) {}
        }

        File resourcePackDir = getResourcePackDir();
        if (resourcePackDir.exists() && resourcePackDir.isDirectory()) {
            String[] resourcePacks = resourcePackDir.list();

            for (int i = 0; i < resourcePacks.length; i++) {
                try {
                    File resourcePack = new File(resourcePackDir, resourcePacks[i]);
                    if (!resourcePack.isDirectory()) {
                        IMount resourcePackMount = new JarMount(resourcePack, subPath);
                        mounts.add(resourcePackMount);
                    } else {
                        File subResource = new File(resourcePack, subPath);
                        if (subResource.exists()) {
                            IMount resourcePackMount = new FileMount(subResource, 0L);
                            mounts.add(resourcePackMount);
                        }
                    }
                } catch (IOException var12) {}
            }
        }

        if (mounts.size() >= 2) {
            IMount[] mountArray = new IMount[mounts.size()];
            mounts.toArray(mountArray);
            return new ComboMount(mountArray);
        } else {
            return mounts.size() == 1 ? mounts.get(0) : null;
        }
    }

    private static File getContainingJar(Class modClass) {
        URL location;
        try {
            java.security.CodeSource cs = modClass.getProtectionDomain()
                .getCodeSource();
            if (cs == null) return null;
            location = cs.getLocation();
            if (location == null) return null;
        } catch (SecurityException e) {
            return null;
        }

        try {
            URI uri = location.toURI();
            // For jar: URIs (some classloaders use jar:file:/path/to/mod.jar!/package/...),
            // extract only the file: portion before the "!/" separator.
            if ("jar".equals(uri.getScheme())) {
                String ssp = uri.getSchemeSpecificPart();
                int bangIndex = ssp.indexOf("!/");
                String fileUriStr = bangIndex >= 0 ? ssp.substring(0, bangIndex) : ssp;
                return new File(new URI(fileUriStr));
            }
            // For plain file: URIs (the common case), new File(URI) correctly handles
            // platform-specific paths including Windows drive letters (e.g. file:/C:/path).
            return new File(uri);
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static File getDebugCodeDir() {
        String path = ComputerCraft.class.getProtectionDomain()
            .getCodeSource()
            .getLocation()
            .getPath();
        int bangIndex = path.indexOf("!");
        return bangIndex >= 0 ? null : new File(new File(path).getParentFile(), "../..");
    }

    public static void registerTurtleUpgrade(ITurtleUpgrade upgrade) {
        turtleProxy.registerTurtleUpgrade(upgrade);
    }

    /**
     * Registers a source of turtle fuel other than the item's furnace burn time. Reached from
     * {@code ComputerCraftAPI.registerRefuelHandler} on behalf of other mods, and used by this mod's own electric
     * integrations.
     *
     * @param handler the handler to add; ignored if {@code null}
     */
    public static void registerRefuelHandler(TurtleRefuelHandler handler) {
        if (handler != null) {
            TurtleRefuelHandlers.register(handler);
        }
    }

    /**
     * Registers a pocket computer upgrade, called by {@code ComputerCraftAPI.registerPocketUpgrade} on behalf of other
     * mods.
     *
     * <p>
     * Package-visible to the API only by convention: {@code ComputerCraftAPI} reaches it reflectively, the way it
     * reaches every other registration hook in this 1.75-shaped API.
     * </p>
     *
     * @param upgrade the upgrade to add; ignored if {@code null}
     * @throws IllegalArgumentException if the upgrade's id is reserved or already taken
     */
    public static void registerPocketUpgrade(IPocketUpgrade upgrade) {
        if (upgrade != null) {
            PocketUpgrades.register(upgrade);
        }
    }

    public static ITurtleUpgrade getTurtleUpgrade(int id) {
        return turtleProxy.getTurtleUpgrade(id);
    }

    public static int getTurtleUpgradeID(ITurtleUpgrade upgrade) {
        return upgrade != null ? upgrade.getUpgradeID() : 0;
    }

    public static ITurtleUpgrade getTurtleUpgrade(ItemStack item) {
        return turtleProxy.getTurtleUpgrade(item);
    }

    public static void addAllUpgradedTurtles(List<ItemStack> list) {
        turtleProxy.addAllUpgradedTurtles(list);
    }

    public static void setEntityDropConsumer(Entity entity, IEntityDropConsumer consumer) {
        turtleProxy.setEntityDropConsumer(entity, consumer);
    }

    public static void clearEntityDropConsumer(Entity entity) {
        turtleProxy.clearEntityDropConsumer(entity);
    }

    public static void getTurtleModelTextures(List<ResourceLocation> list, ComputerFamily family, Colour colour) {
        turtleProxy.getTurtleModelTextures(list, family, colour);
    }

    public static class Blocks {

        public static BlockComputer computer;
        public static BlockPeripheral peripheral;
        public static BlockCable cable;
        public static BlockTurtle turtle;
        public static BlockTurtle turtleExpanded;
        public static BlockTurtle turtleAdvanced;
        public static BlockCommandComputer commandComputer;
        public static BlockSpeaker speaker;
        public static BlockChatBox chatBox;
        public static BlockRedstoneRelay redstoneRelay;
        public static BlockAdvancedWirelessModem advancedWirelessModem;
        public static BlockWiredModemFull wiredModemFull;
        public static dan200.computercraft.compat.customnpcs.peripheral.npcdetector.BlockNpcDetector npcDetector;
        public static dan200.computercraft.compat.customnpcs.peripheral.npcinterface.BlockNpcInterface npcInterface;
        public static dan200.computercraft.compat.customnpcs.peripheral.traderrole.BlockTraderRole traderRole;
    }

    public static class Items {

        public static ItemDiskLegacy disk;
        public static ItemDiskExpanded diskExpanded;
        public static ItemPrintout printout;
        public static ItemTreasureDisk treasureDisk;
        public static ItemPocketComputer pocketComputer;
    }

    public static class Upgrades {

        public static TurtleModem modem;
        public static TurtleCraftingTable craftingTable;
        public static TurtleSword diamondSword;
        public static TurtleShovel diamondShovel;
        public static TurtleTool diamondPickaxe;
        public static TurtleAxe diamondAxe;
        public static TurtleHoe diamondHoe;
        public static dan200.computercraft.shared.turtle.upgrades.TurtleEnderModem enderModem;
        public static TurtleSpeaker speaker;
        public static TurtleChatBox chatBox;
        public static dan200.computercraft.shared.turtle.upgrades.TurtleNpcDetector npcDetector;
        public static dan200.computercraft.shared.turtle.upgrades.TurtleNpcInterface npcInterface;
    }
}
