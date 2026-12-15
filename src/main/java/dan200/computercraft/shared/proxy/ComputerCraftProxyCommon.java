package dan200.computercraft.shared.proxy;

import static cpw.mods.fml.common.Loader.isModLoaded;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemRecord;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.Packet;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.world.WorldEvent.Load;
import net.minecraftforge.event.world.WorldEvent.Unload;
import net.minecraftforge.oredict.RecipeSorter;
import net.minecraftforge.oredict.RecipeSorter.Category;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent.ClientTickEvent;
import cpw.mods.fml.common.gameevent.TickEvent.Phase;
import cpw.mods.fml.common.gameevent.TickEvent.ServerTickEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent.ClientConnectedToServerEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent.ClientDisconnectionFromServerEvent;
import cpw.mods.fml.common.network.IGuiHandler;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.registry.GameRegistry;
import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.ComputerCraftAPI;
import dan200.computercraft.compat.customnpcs.peripheral.npcdetector.BlockNpcDetector;
import dan200.computercraft.compat.customnpcs.peripheral.npcdetector.TileNpcDetector;
import dan200.computercraft.core.computer.MainThread;
import dan200.computercraft.core.lua.lib.DelayedTasks;
import dan200.computercraft.shared.common.DefaultBundledRedstoneProvider;
import dan200.computercraft.shared.common.TileGeneric;
import dan200.computercraft.shared.computer.blocks.BlockCommandComputer;
import dan200.computercraft.shared.computer.blocks.BlockComputer;
import dan200.computercraft.shared.computer.blocks.TileCommandComputer;
import dan200.computercraft.shared.computer.blocks.TileComputer;
import dan200.computercraft.shared.computer.core.ClientComputer;
import dan200.computercraft.shared.computer.core.ComputerFamily;
import dan200.computercraft.shared.computer.core.ServerComputer;
import dan200.computercraft.shared.computer.inventory.ContainerComputer;
import dan200.computercraft.shared.computer.items.ComputerItemFactory;
import dan200.computercraft.shared.computer.items.ItemCommandComputer;
import dan200.computercraft.shared.computer.items.ItemComputer;
import dan200.computercraft.shared.computer.upload.UploadResult;
import dan200.computercraft.shared.media.common.DefaultMediaProvider;
import dan200.computercraft.shared.media.inventory.ContainerHeldItem;
import dan200.computercraft.shared.media.items.ItemDiskExpanded;
import dan200.computercraft.shared.media.items.ItemDiskLegacy;
import dan200.computercraft.shared.media.items.ItemPrintout;
import dan200.computercraft.shared.media.items.ItemTreasureDisk;
import dan200.computercraft.shared.media.recipes.DiskRecipe;
import dan200.computercraft.shared.media.recipes.PrintoutRecipe;
import dan200.computercraft.shared.network.ComputerCraftPacket;
import dan200.computercraft.shared.peripheral.PeripheralType;
import dan200.computercraft.shared.peripheral.chatbox.BlockChatBox;
import dan200.computercraft.shared.peripheral.chatbox.ChatBoxManager;
import dan200.computercraft.shared.peripheral.chatbox.TileChatBox;
import dan200.computercraft.shared.peripheral.commandblock.CommandBlockPeripheralProvider;
import dan200.computercraft.shared.peripheral.common.BlockCable;
import dan200.computercraft.shared.peripheral.common.BlockPeripheral;
import dan200.computercraft.shared.peripheral.common.DefaultPeripheralProvider;
import dan200.computercraft.shared.peripheral.common.ItemCable;
import dan200.computercraft.shared.peripheral.common.ItemPeripheral;
import dan200.computercraft.shared.peripheral.common.PeripheralItemFactory;
import dan200.computercraft.shared.peripheral.diskdrive.ContainerDiskDrive;
import dan200.computercraft.shared.peripheral.diskdrive.TileDiskDrive;
import dan200.computercraft.shared.peripheral.generic.GenericPeripheralProvider;
import dan200.computercraft.shared.peripheral.generic.energy.rf.RFIntegration;
import dan200.computercraft.shared.peripheral.modem.BlockAdvancedWirelessModem;
import dan200.computercraft.shared.peripheral.modem.BlockWiredModemFull;
import dan200.computercraft.shared.peripheral.modem.ItemAdvancedWirelessModem;
import dan200.computercraft.shared.peripheral.modem.ItemWiredModemFull;
import dan200.computercraft.shared.peripheral.modem.TileAdvancedWirelessModem;
import dan200.computercraft.shared.peripheral.modem.TileCable;
import dan200.computercraft.shared.peripheral.modem.TileWiredModemFull;
import dan200.computercraft.shared.peripheral.modem.TileWirelessModem;
import dan200.computercraft.shared.peripheral.monitor.TileMonitor;
import dan200.computercraft.shared.peripheral.printer.ContainerPrinter;
import dan200.computercraft.shared.peripheral.printer.TilePrinter;
import dan200.computercraft.shared.peripheral.redstone.BlockRedstoneRelay;
import dan200.computercraft.shared.peripheral.redstone.TileRedstoneRelay;
import dan200.computercraft.shared.peripheral.speaker.BlockSpeaker;
import dan200.computercraft.shared.peripheral.speaker.TileSpeaker;
import dan200.computercraft.shared.pocket.items.ItemPocketComputer;
import dan200.computercraft.shared.pocket.items.PocketComputerItemFactory;
import dan200.computercraft.shared.pocket.recipes.PocketComputerChatBoxUpgradeRecipe;
import dan200.computercraft.shared.pocket.recipes.PocketComputerEnderUpgradeRecipe;
import dan200.computercraft.shared.pocket.recipes.PocketComputerNpcDetectorUpgradeRecipe;
import dan200.computercraft.shared.pocket.recipes.PocketComputerNpcInterfaceUpgradeRecipe;
import dan200.computercraft.shared.pocket.recipes.PocketComputerSpeakerUpgradeRecipe;
import dan200.computercraft.shared.pocket.recipes.PocketComputerUpgradeRecipe;
import dan200.computercraft.shared.turtle.blocks.TileTurtle;
import dan200.computercraft.shared.turtle.inventory.ContainerTurtle;
import dan200.computercraft.shared.util.Colour;
import dan200.computercraft.shared.util.CreativeTabMain;
import dan200.computercraft.shared.util.ImpostorRecipe;
import dan200.computercraft.shared.util.ImpostorShapelessRecipe;

public abstract class ComputerCraftProxyCommon implements IComputerCraftProxy {

    /**
     * The per-tick engine pump, split out of {@link ForgeHandlers#onServerTick} so it can be tested without a Forge
     * event bus.
     *
     * <p>
     * Three queues advance here and all three are engine state, not add-on state:
     * </p>
     *
     * <ul>
     * <li>{@link MainThread} &mdash; tasks an API queued onto the server thread.</li>
     * <li>{@link DelayedTasks} &mdash; {@code ILuaEnvironment.issueTask}/{@code executeTask}. Only {@code update()}
     * advances a delay and fires {@code cctweaks_task}, and nothing pumped it, so every such wait hung forever. It
     * runs after {@code MainThread} so a task queued by a main-thread task completes on the next tick, matching the
     * delay semantics. Add-ons must not pump this themselves: two pumps per tick fire every event twice (CCTweaks
     * 3.3.0 shipped exactly that workaround and has to drop it).</li>
     * <li>{@link ComputerCraft#serverComputerRegistry} &mdash; {@code keepAlive}, terminal sync and expiry.</li>
     * </ul>
     */
    static void tickServer() {
        MainThread.executePendingTasks();
        DelayedTasks.update();
        ComputerCraft.serverComputerRegistry.update();
    }

    @Override
    public void preInit() {
        this.registerItems();
    }

    @Override
    public void init() {
        this.registerTileEntities();
        this.registerForgeHandlers();
    }

    @Override
    public abstract boolean isClient();

    @Override
    public abstract boolean getGlobalCursorBlink();

    @Override
    public abstract Object getFixedWidthFontRenderer();

    @Override
    public String getRecordInfo(ItemStack recordStack) {
        Item item = recordStack.getItem();
        if (item instanceof ItemRecord record) {
            return Item.itemRegistry.getNameForObject(record)
                .startsWith("minecraft:") ? "C418 - " + record.recordName : record.recordName;
        } else {
            return null;
        }
    }

    @Override
    public abstract void playRecord(String var1, String var2, World var3, int var4, int var5, int var6);

    @Override
    public abstract Object getDiskDriveGUI(InventoryPlayer var1, TileDiskDrive var2);

    @Override
    public abstract Object getComputerGUI(TileComputer var1);

    @Override
    public abstract Object getPrinterGUI(InventoryPlayer var1, TilePrinter var2);

    @Override
    public abstract Object getTurtleGUI(InventoryPlayer var1, TileTurtle var2);

    @Override
    public abstract Object getPrintoutGUI(InventoryPlayer var1);

    @Override
    public abstract Object getPocketComputerGUI(InventoryPlayer var1);

    @Override
    public abstract File getWorldDir(World var1);

    @Override
    public abstract void playSpeakerAudio(int x, int y, int z, byte[] dfpwm, float volume);

    @Override
    public abstract void playSpeakerAudio(int x, int y, int z, byte[] audioData, float volume, int format);

    @Override
    public abstract void stopSpeaker(int x, int y, int z);

    @Override
    public void handlePacket(ComputerCraftPacket packet, EntityPlayer player) {
        switch (packet.m_packetType) {
            case 1:
            case 2:
            case 3:
            case 4:
            case 5:
            case 6:
                // Payload arrays are attacker-controlled (S4); drop malformed
                // packets instead of indexing past the end.
                if (!packet.hasInts(1)) {
                    break;
                }

                int instance = packet.m_dataInt[0];
                ServerComputer computer = ComputerCraft.serverComputerRegistry.get(instance);
                if (computer != null) {
                    computer.handlePacket(packet, player);
                }
                break;
            case 7:
                if (!packet.hasInts(1)) {
                    break;
                }

                int instanceIDx = packet.m_dataInt[0];
                if (!ComputerCraft.clientComputerRegistry.contains(instanceIDx)) {
                    ComputerCraft.clientComputerRegistry.add(instanceIDx, new ClientComputer(instanceIDx));
                }

                ComputerCraft.clientComputerRegistry.get(instanceIDx)
                    .handlePacket(packet, player);
                break;
            case 8:
                if (!packet.hasInts(1)) {
                    break;
                }

                int instanceID = packet.m_dataInt[0];
                if (ComputerCraft.clientComputerRegistry.contains(instanceID)) {
                    ComputerCraft.clientComputerRegistry.remove(instanceID);
                }
                break;
            case 9:
                if (!packet.hasInts(3)) {
                    break;
                }

                int x = packet.m_dataInt[0];
                int y = packet.m_dataInt[1];
                int z = packet.m_dataInt[2];
                World world = player.getEntityWorld();
                TileEntity tileEntity = world.getTileEntity(x, y, z);
                if (tileEntity instanceof TileGeneric generic) {
                    Packet description = generic.getDescriptionPacket();
                    ((EntityPlayerMP) player).playerNetServerHandler.sendPacket(description);
                }
                break;
            case ComputerCraftPacket.SpeakerAudio: {
                if (!packet.hasInts(4)) {
                    break;
                }

                int sx = packet.m_dataInt[0];
                int sy = packet.m_dataInt[1];
                int sz = packet.m_dataInt[2];
                float vol = packet.m_dataInt[3] / 1000.0f;
                int format = (packet.m_dataInt.length > 4) ? packet.m_dataInt[4] : 0;
                byte[] audioData = (packet.m_dataByte != null && packet.m_dataByte.length > 0
                    && packet.m_dataByte[0] != null) ? packet.m_dataByte[0] : new byte[0];
                ComputerCraft.proxy.playSpeakerAudio(sx, sy, sz, audioData, vol, format);
                break;
            }
            case ComputerCraftPacket.SpeakerStop: {
                if (!packet.hasInts(3)) {
                    break;
                }

                ComputerCraft.proxy.stopSpeaker(packet.m_dataInt[0], packet.m_dataInt[1], packet.m_dataInt[2]);
                break;
            }
            case ComputerCraftPacket.FileUploadResult: {
                // Only reached on the client: the server-side result is what tells the player whether
                // their dropped files were accepted, queued or refused, and why.
                if (!packet.hasInts(2)) {
                    break;
                }

                UploadResult result = UploadResult.byId(packet.m_dataInt[1]);
                String message = packet.hasStrings(1) ? packet.m_dataString[0] : null;
                if (result == UploadResult.ERROR) {
                    ComputerCraft.logger.warn("File upload refused: {}", message);
                } else {
                    ComputerCraft.logger
                        .debug("File upload to computer {}: {} {}", packet.m_dataInt[0], result, message);
                }

                break;
            }
        }
    }

    private void registerItems() {
        ComputerCraft.mainCreativeTab = new CreativeTabMain(CreativeTabs.getNextID());
        ComputerCraft.Blocks.computer = BlockComputer.createComputerBlock();
        GameRegistry.registerBlock(ComputerCraft.Blocks.computer, ItemComputer.class, "CC-Computer");
        ComputerCraft.Blocks.peripheral = new BlockPeripheral();
        GameRegistry.registerBlock(ComputerCraft.Blocks.peripheral, ItemPeripheral.class, "CC-Peripheral");
        ComputerCraft.Blocks.cable = new BlockCable();
        if (dan200.computercraft.compat.fmp.FmpCompat.isAvailable()) {
            GameRegistry.registerBlock(
                ComputerCraft.Blocks.cable,
                dan200.computercraft.compat.fmp.FmpItemCable.class,
                "CC-Cable");
        } else {
            GameRegistry.registerBlock(ComputerCraft.Blocks.cable, ItemCable.class, "CC-Cable");
        }
        ComputerCraft.Blocks.commandComputer = BlockCommandComputer.createComputerBlock();
        GameRegistry.registerBlock(ComputerCraft.Blocks.commandComputer, ItemCommandComputer.class, "command_computer");
        ComputerCraft.Blocks.redstoneRelay = new BlockRedstoneRelay();
        GameRegistry.registerBlock(ComputerCraft.Blocks.redstoneRelay, "CC-RedstoneRelay");
        ComputerCraft.Items.disk = new ItemDiskLegacy();
        GameRegistry.registerItem(ComputerCraft.Items.disk, "disk");
        ComputerCraft.Items.diskExpanded = new ItemDiskExpanded();
        GameRegistry.registerItem(ComputerCraft.Items.diskExpanded, "diskExpanded");
        ComputerCraft.Items.treasureDisk = new ItemTreasureDisk();
        GameRegistry.registerItem(ComputerCraft.Items.treasureDisk, "treasureDisk");
        ComputerCraft.Items.printout = new ItemPrintout();
        GameRegistry.registerItem(ComputerCraft.Items.printout, "printout");
        ComputerCraft.Items.pocketComputer = new ItemPocketComputer();
        GameRegistry.registerItem(ComputerCraft.Items.pocketComputer, "pocketComputer");
        RecipeSorter
            .register("computercraft:impostor", ImpostorRecipe.class, Category.SHAPED, "after:minecraft:shapeless");
        RecipeSorter.register(
            "computercraft:impostor_shapeless",
            ImpostorShapelessRecipe.class,
            Category.SHAPELESS,
            "after:minecraft:shapeless");
        RecipeSorter.register("computercraft:disk", DiskRecipe.class, Category.SHAPELESS, "after:minecraft:shapeless");
        RecipeSorter
            .register("computercraft:printout", PrintoutRecipe.class, Category.SHAPELESS, "after:minecraft:shapeless");
        RecipeSorter.register(
            "computercraft:pocket_computer_upgrade",
            PocketComputerUpgradeRecipe.class,
            Category.SHAPELESS,
            "after:minecraft:shapeless");
        RecipeSorter.register(
            "computercraft:pocket_computer_ender_upgrade",
            PocketComputerEnderUpgradeRecipe.class,
            Category.SHAPELESS,
            "after:minecraft:shapeless");
        RecipeSorter.register(
            "computercraft:pocket_computer_speaker_upgrade",
            PocketComputerSpeakerUpgradeRecipe.class,
            Category.SHAPELESS,
            "after:minecraft:shapeless");
        RecipeSorter.register(
            "computercraft:pocket_computer_chatbox_upgrade",
            PocketComputerChatBoxUpgradeRecipe.class,
            Category.SHAPELESS,
            "after:minecraft:shapeless");
        ItemStack computer = ComputerItemFactory.create(-1, null, ComputerFamily.Normal);
        GameRegistry
            .addRecipe(computer, "XXX", "XYX", "XZX", 'X', Blocks.stone, 'Y', Items.redstone, 'Z', Blocks.glass_pane);
        ItemStack advancedComputer = ComputerItemFactory.create(-1, null, ComputerFamily.Advanced);
        GameRegistry.addRecipe(
            advancedComputer,
            "XXX",
            "XYX",
            "XZX",
            'X',
            Items.gold_ingot,
            'Y',
            Items.redstone,
            'Z',
            Blocks.glass_pane);
        ItemStack diskDrive = PeripheralItemFactory.create(PeripheralType.DiskDrive, null, 1);
        GameRegistry.addRecipe(diskDrive, "XXX", "XYX", "XYX", 'X', Blocks.stone, 'Y', Items.redstone);
        ItemStack wirelessModem = PeripheralItemFactory.create(PeripheralType.WirelessModem, null, 1);
        GameRegistry.addRecipe(wirelessModem, "XXX", "XYX", "XXX", 'X', Blocks.stone, 'Y', Items.ender_pearl);
        ItemStack monitor = PeripheralItemFactory.create(PeripheralType.Monitor, null, 1);
        GameRegistry.addRecipe(monitor, "XXX", "XYX", "XXX", 'X', Blocks.stone, 'Y', Blocks.glass_pane);
        ItemStack printer = PeripheralItemFactory.create(PeripheralType.Printer, null, 1);
        GameRegistry.addRecipe(
            printer,
            "XXX",
            "XYX",
            "XZX",
            'X',
            Blocks.stone,
            'Y',
            Items.redstone,
            'Z',
            new ItemStack(Items.dye, 1, 0));
        ItemStack advancedMonitors = PeripheralItemFactory.create(PeripheralType.AdvancedMonitor, null, 4);
        GameRegistry.addRecipe(advancedMonitors, "XXX", "XYX", "XXX", 'X', Items.gold_ingot, 'Y', Blocks.glass_pane);
        ItemStack cable = PeripheralItemFactory.create(PeripheralType.Cable, null, 6);
        GameRegistry.addRecipe(cable, " X ", "XYX", " X ", 'X', Blocks.stone, 'Y', Items.redstone);
        ItemStack wiredModem = PeripheralItemFactory.create(PeripheralType.WiredModem, null, 1);
        GameRegistry.addRecipe(wiredModem, "XXX", "XYX", "XXX", 'X', Blocks.stone, 'Y', Items.redstone);
        ComputerCraft.Blocks.wiredModemFull = new BlockWiredModemFull();
        GameRegistry.registerBlock(ComputerCraft.Blocks.wiredModemFull, ItemWiredModemFull.class, "CC-WiredModemFull");
        ItemStack wiredModemFull = new ItemStack(ComputerCraft.Blocks.wiredModemFull, 1, 0);
        GameRegistry.addShapelessRecipe(wiredModemFull, wiredModem);
        GameRegistry.addShapelessRecipe(wiredModem, wiredModemFull);
        ItemStack commandComputer = ComputerItemFactory.create(-1, null, ComputerFamily.Command);
        GameRegistry.addRecipe(
            commandComputer,
            "XXX",
            "XYX",
            "XZX",
            'X',
            Blocks.stone,
            'Y',
            Blocks.command_block,
            'Z',
            Blocks.glass_pane);
        GameRegistry.addRecipe(new DiskRecipe());
        ItemStack paper = new ItemStack(Items.paper, 1);
        ItemStack redstone = new ItemStack(Items.redstone, 1);
        ItemStack basicDisk = ItemDiskLegacy.createFromIDAndColour(-1, null, Colour.Blue.getHex());
        GameRegistry.addRecipe(new ImpostorShapelessRecipe(basicDisk, new Object[] { redstone, paper }));

        for (int colour = 0; colour < 16; colour++) {
            ItemStack disk = ItemDiskLegacy.createFromIDAndColour(-1, null, Colour.values()[colour].getHex());
            ItemStack dye = new ItemStack(Items.dye, 1, colour);

            for (int otherColour = 0; otherColour < 16; otherColour++) {
                if (colour != otherColour) {
                    ItemStack otherDisk = ItemDiskLegacy
                        .createFromIDAndColour(-1, null, Colour.values()[colour].getHex());
                    GameRegistry.addRecipe(new ImpostorShapelessRecipe(disk, new Object[] { otherDisk, dye }));
                }
            }

            GameRegistry.addRecipe(new ImpostorShapelessRecipe(disk, new Object[] { redstone, paper, dye }));
        }

        GameRegistry.addRecipe(new PrintoutRecipe());
        ItemStack singlePrintout = ItemPrintout.createSingleFromTitleAndText(null, null, null);
        ItemStack multiplePrintout = ItemPrintout.createMultipleFromTitleAndText(null, null, null);
        ItemStack bookPrintout = ItemPrintout.createBookFromTitleAndText(null, null, null);
        ItemStack string = new ItemStack(Items.string, 1, 0);
        GameRegistry.addRecipe(
            new ImpostorShapelessRecipe(multiplePrintout, new Object[] { singlePrintout, singlePrintout, string }));
        ItemStack leather = new ItemStack(Items.leather, 1, 0);
        GameRegistry
            .addRecipe(new ImpostorShapelessRecipe(bookPrintout, new Object[] { leather, singlePrintout, string }));
        ItemStack pocketComputer = PocketComputerItemFactory.create(-1, null, ComputerFamily.Normal, false);
        GameRegistry.addRecipe(
            pocketComputer,
            "XXX",
            "XYX",
            "XZX",
            'X',
            Blocks.stone,
            'Y',
            Items.golden_apple,
            'Z',
            Blocks.glass_pane);
        ItemStack advancedPocketComputer = PocketComputerItemFactory.create(-1, null, ComputerFamily.Advanced, false);
        GameRegistry.addRecipe(
            advancedPocketComputer,
            "XXX",
            "XYX",
            "XZX",
            'X',
            Items.gold_ingot,
            'Y',
            Items.golden_apple,
            'Z',
            Blocks.glass_pane);
        ItemStack wirelessPocketComputer = PocketComputerItemFactory.create(-1, null, ComputerFamily.Normal, true);
        GameRegistry.addRecipe(new PocketComputerUpgradeRecipe());
        ItemStack advancedWirelessPocketComputer = PocketComputerItemFactory
            .create(-1, null, ComputerFamily.Advanced, true);
        GameRegistry.addRecipe(
            new ImpostorRecipe(1, 2, new ItemStack[] { wirelessModem, pocketComputer }, wirelessPocketComputer));
        GameRegistry.addRecipe(
            new ImpostorRecipe(
                1,
                2,
                new ItemStack[] { wirelessModem, advancedPocketComputer },
                advancedWirelessPocketComputer));
        // Ender Modem pocket computer recipes are registered separately.
        // Actual crafting is handled by PocketComputerEnderUpgradeRecipe; ImpostorRecipes
        // provide the NEI/JEI display entries.
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("SkullOwner", "dan200");
        ItemStack danHead = new ItemStack(Items.skull, 1, 3);
        danHead.setTagCompound(tag);
        GameRegistry.addShapelessRecipe(danHead, computer, new ItemStack(Items.skull, 1, 1));
        tag = new NBTTagCompound();
        tag.setString("SkullOwner", "Cloudhunter");
        ItemStack cloudyHead = new ItemStack(Items.skull, 1, 3);
        cloudyHead.setTagCompound(tag);
        GameRegistry.addShapelessRecipe(cloudyHead, monitor, new ItemStack(Items.skull, 1, 1));
        ItemStack redstoneRelayItem = new ItemStack(ComputerCraft.Blocks.redstoneRelay, 1);
        ItemStack wiredModemForRelay = PeripheralItemFactory.create(PeripheralType.WiredModem, null, 1);
        GameRegistry.addRecipe(
            redstoneRelayItem,
            "XRX",
            "RWR",
            "XRX",
            'X',
            Blocks.stone,
            'R',
            Items.redstone,
            'W',
            wiredModemForRelay);
        // Speaker block + crafting recipe
        ComputerCraft.Blocks.speaker = new BlockSpeaker();
        GameRegistry.registerBlock(ComputerCraft.Blocks.speaker, ItemBlock.class, "speaker");
        ItemStack speakerStack = new ItemStack(ComputerCraft.Blocks.speaker);
        GameRegistry.addRecipe(
            speakerStack,
            "SSS",
            "SNS",
            "SRS",
            'S',
            Blocks.stone,
            'N',
            Blocks.noteblock,
            'R',
            Items.redstone);
        // Chat Box block + crafting recipe
        ComputerCraft.Blocks.chatBox = new BlockChatBox();
        GameRegistry.registerBlock(ComputerCraft.Blocks.chatBox, ItemBlock.class, "chat_box");
        ItemStack chatBoxStack = new ItemStack(ComputerCraft.Blocks.chatBox);
        GameRegistry.addRecipe(
            chatBoxStack,
            "GGG",
            "GNS",
            "GGG",
            'G',
            Blocks.glass,
            'N',
            Blocks.noteblock,
            'S',
            Items.redstone);
        // NPC Detector block + crafting recipe — only when CustomNPC+ is loaded
        if (isModLoaded("customnpcs")) {
            ComputerCraft.Blocks.npcDetector = new BlockNpcDetector();
            GameRegistry.registerBlock(ComputerCraft.Blocks.npcDetector, ItemBlock.class, "npc_detector");
            ItemStack npcDetectorStack = new ItemStack(ComputerCraft.Blocks.npcDetector);
            GameRegistry.addRecipe(
                npcDetectorStack,
                "SSS",
                "ECE",
                "SSS",
                'S',
                Blocks.stone,
                'E',
                Items.ender_pearl,
                'C',
                ComputerItemFactory.create(-1, null, ComputerFamily.Normal));
            // Pocket Computer NPC Detector upgrade recipe
            ItemStack npcDetectorPocketComputer = PocketComputerItemFactory
                .createWithNpcDetector(-1, null, ComputerFamily.Normal);
            ItemStack advancedNpcDetectorPocketComputer = PocketComputerItemFactory
                .createWithNpcDetector(-1, null, ComputerFamily.Advanced);
            GameRegistry.addRecipe(new PocketComputerNpcDetectorUpgradeRecipe());
            GameRegistry.addRecipe(
                new ImpostorRecipe(
                    1,
                    2,
                    new ItemStack[] { npcDetectorStack, pocketComputer },
                    npcDetectorPocketComputer));
            GameRegistry.addRecipe(
                new ImpostorRecipe(
                    1,
                    2,
                    new ItemStack[] { npcDetectorStack, advancedPocketComputer },
                    advancedNpcDetectorPocketComputer));
            // NPC Interface block + crafting recipe
            ComputerCraft.Blocks.npcInterface = new dan200.computercraft.compat.customnpcs.peripheral.npcinterface.BlockNpcInterface();
            GameRegistry.registerBlock(ComputerCraft.Blocks.npcInterface, ItemBlock.class, "npc_interface");
            ItemStack npcInterfaceStack = new ItemStack(ComputerCraft.Blocks.npcInterface);
            // Recipe: stone border, redstone on sides, advanced computer in centre
            GameRegistry.addRecipe(
                npcInterfaceStack,
                "SSS",
                "RAR",
                "SSS",
                'S',
                Blocks.stone,
                'R',
                Items.redstone,
                'A',
                ComputerItemFactory.create(-1, null, ComputerFamily.Advanced));
            // Pocket Computer NPC Interface upgrade recipe
            ItemStack npcInterfacePocketComputer = PocketComputerItemFactory
                .createWithNpcInterface(-1, null, ComputerFamily.Normal);
            ItemStack advancedNpcInterfacePocketComputer = PocketComputerItemFactory
                .createWithNpcInterface(-1, null, ComputerFamily.Advanced);
            GameRegistry.addRecipe(new PocketComputerNpcInterfaceUpgradeRecipe());
            GameRegistry.addRecipe(
                new ImpostorRecipe(
                    1,
                    2,
                    new ItemStack[] { npcInterfaceStack, pocketComputer },
                    npcInterfacePocketComputer));
            GameRegistry.addRecipe(
                new ImpostorRecipe(
                    1,
                    2,
                    new ItemStack[] { npcInterfaceStack, advancedPocketComputer },
                    advancedNpcInterfacePocketComputer));
            // NPC Trader Role block + crafting recipe
            ComputerCraft.Blocks.traderRole = new dan200.computercraft.compat.customnpcs.peripheral.traderrole.BlockTraderRole();
            GameRegistry.registerBlock(ComputerCraft.Blocks.traderRole, ItemBlock.class, "npc_trader");
            ItemStack traderRoleStack = new ItemStack(ComputerCraft.Blocks.traderRole);
            // Recipe: gold border, normal computer in centre
            GameRegistry.addRecipe(
                traderRoleStack,
                "GGG",
                "GCG",
                "GGG",
                'G',
                Items.gold_ingot,
                'C',
                ComputerItemFactory.create(-1, null, ComputerFamily.Normal));
        }
        // Speaker Pocket Computer recipes
        ItemStack speakerPocketComputer = PocketComputerItemFactory.createWithSpeaker(-1, null, ComputerFamily.Normal);
        ItemStack advancedSpeakerPocketComputer = PocketComputerItemFactory
            .createWithSpeaker(-1, null, ComputerFamily.Advanced);
        GameRegistry.addRecipe(new PocketComputerSpeakerUpgradeRecipe());
        GameRegistry.addRecipe(
            new ImpostorRecipe(1, 2, new ItemStack[] { speakerStack, pocketComputer }, speakerPocketComputer));
        GameRegistry.addRecipe(
            new ImpostorRecipe(
                1,
                2,
                new ItemStack[] { speakerStack, advancedPocketComputer },
                advancedSpeakerPocketComputer));
        // Chat Box pocket computer recipes
        ItemStack chatBoxPocketComputer = PocketComputerItemFactory.createWithChatBox(-1, null, ComputerFamily.Normal);
        ItemStack advancedChatBoxPocketComputer = PocketComputerItemFactory
            .createWithChatBox(-1, null, ComputerFamily.Advanced);
        GameRegistry.addRecipe(new PocketComputerChatBoxUpgradeRecipe());
        GameRegistry.addRecipe(
            new ImpostorRecipe(1, 2, new ItemStack[] { chatBoxStack, pocketComputer }, chatBoxPocketComputer));
        GameRegistry.addRecipe(
            new ImpostorRecipe(
                1,
                2,
                new ItemStack[] { chatBoxStack, advancedPocketComputer },
                advancedChatBoxPocketComputer));
        // Ender Modem (Advanced Wireless Modem) block + crafting recipe
        ComputerCraft.Blocks.advancedWirelessModem = new BlockAdvancedWirelessModem();
        GameRegistry.registerBlock(
            ComputerCraft.Blocks.advancedWirelessModem,
            ItemAdvancedWirelessModem.class,
            "CC-AdvancedWirelessModem");
        ItemStack enderModem = new ItemStack(ComputerCraft.Blocks.advancedWirelessModem, 1, 0);
        GameRegistry.addRecipe(enderModem, "GGG", "GEG", "GGG", 'G', Items.gold_ingot, 'E', Items.ender_eye);
        // Ender Pocket Computer recipes
        ItemStack enderPocketComputer = PocketComputerItemFactory.createWithEnderModem(-1, null, ComputerFamily.Normal);
        ItemStack advancedEnderPocketComputer = PocketComputerItemFactory
            .createWithEnderModem(-1, null, ComputerFamily.Advanced);
        GameRegistry.addRecipe(new PocketComputerEnderUpgradeRecipe());
        GameRegistry
            .addRecipe(new ImpostorRecipe(1, 2, new ItemStack[] { enderModem, pocketComputer }, enderPocketComputer));
        GameRegistry.addRecipe(
            new ImpostorRecipe(
                1,
                2,
                new ItemStack[] { enderModem, advancedPocketComputer },
                advancedEnderPocketComputer));
    }

    private void registerTileEntities() {
        GameRegistry.registerTileEntity(TileComputer.class, "computer");
        GameRegistry.registerTileEntity(TileDiskDrive.class, "diskdrive");
        GameRegistry.registerTileEntity(TileWirelessModem.class, "wirelessmodem");
        GameRegistry.registerTileEntity(TileAdvancedWirelessModem.class, "advancedwirelessmodem");
        GameRegistry.registerTileEntity(TileMonitor.class, "monitor");
        GameRegistry.registerTileEntity(TilePrinter.class, "ccprinter");
        GameRegistry.registerTileEntity(TileCable.class, "wiredmodem");
        GameRegistry.registerTileEntity(TileWiredModemFull.class, "wiredmodemfull");
        GameRegistry.registerTileEntity(TileCommandComputer.class, "command_computer");
        GameRegistry.registerTileEntity(TileRedstoneRelay.class, "redstone_relay");
        GameRegistry.registerTileEntity(TileSpeaker.class, "ccspeaker");
        GameRegistry.registerTileEntity(TileChatBox.class, "ccchatbox");
        if (isModLoaded("customnpcs")) {
            GameRegistry.registerTileEntity(TileNpcDetector.class, "ccnpcdetector");
            GameRegistry.registerTileEntity(
                dan200.computercraft.compat.customnpcs.peripheral.npcinterface.TileNpcInterface.class,
                "ccnpcinterface");
            GameRegistry.registerTileEntity(
                dan200.computercraft.compat.customnpcs.peripheral.traderrole.TileTraderRole.class,
                "ccnpctrader");
        }
        if (ComputerCraft.enableCommandBlock) {
            ComputerCraftAPI.registerPeripheralProvider(new CommandBlockPeripheralProvider());
        }

        // CoFH RF first, so the generic provider can see the factory when it is built.
        try {
            RFIntegration.register();
        } catch (NoClassDefFoundError ignored) {}

        // ComputerCraft's own blocks and the generic capability peripherals are separate providers now.
        // getPeripheralAt consults the generic one in a second pass (CC: Tweaked's order) unless
        // peripheral.genericProviderLast is off, in which case registerGenericPeripheralProvider puts it in the
        // ordinary list here, after the tiles -- which is the pre-3.4 ordering.
        ComputerCraftAPI.registerPeripheralProvider(new DefaultPeripheralProvider());
        ComputerCraft.registerGenericPeripheralProvider(new GenericPeripheralProvider());

        // One line, because the single most confusing peripheral question is "why did this block stop being an
        // inventory", and the answer is this setting.
        if (ComputerCraft.peripheralGenericProviderLast) {
            ComputerCraft.logger.info(
                "[ComputerCraft] Peripheral resolution: registered providers run before the generic "
                    + "inventory/fluid_storage/energy_storage provider (peripheral.genericProviderLast=true).");
        } else {
            ComputerCraft.logger.info(
                "[ComputerCraft] Peripheral resolution: the generic capability provider is registered inline, so a "
                    + "provider registered after ComputerCraft never sees an inventory tile "
                    + "(peripheral.genericProviderLast=false).");
        }

        ComputerCraftAPI.registerBundledRedstoneProvider(new DefaultBundledRedstoneProvider());
        ComputerCraftAPI.registerMediaProvider(new DefaultMediaProvider());
    }

    private void registerForgeHandlers() {
        ComputerCraftProxyCommon.ForgeHandlers handlers = new ComputerCraftProxyCommon.ForgeHandlers();
        FMLCommonHandler.instance()
            .bus()
            .register(handlers);
        MinecraftForge.EVENT_BUS.register(handlers);
        NetworkRegistry.INSTANCE.registerGuiHandler(ComputerCraft.instance, handlers);
    }

    public class ForgeHandlers implements IGuiHandler {

        private ForgeHandlers() {}

        public Object getServerGuiElement(int id, EntityPlayer player, World world, int x, int y, int z) {
            TileEntity tile = world.getTileEntity(x, y, z);
            switch (id) {
                case 100:
                    if (tile instanceof TileDiskDrive drive) {
                        return new ContainerDiskDrive(player.inventory, drive);
                    }
                    break;
                case 101:
                    if (tile instanceof TileComputer computer) {
                        return new ContainerComputer(computer);
                    }
                    break;
                case 102:
                    if (tile instanceof TilePrinter printer) {
                        return new ContainerPrinter(player.inventory, printer);
                    }
                    break;
                case 103:
                    if (tile instanceof TileTurtle turtle) {
                        return new ContainerTurtle(player.inventory, turtle.getAccess());
                    }
                    break;
                case 105, 106:
                    return new ContainerHeldItem(player.inventory);
                case 104:
                default:
                    break;
            }
            return null;
        }

        public Object getClientGuiElement(int id, EntityPlayer player, World world, int x, int y, int z) {
            TileEntity tile = world.getTileEntity(x, y, z);
            switch (id) {
                case 100:
                    if (tile instanceof TileDiskDrive drive) {
                        return ComputerCraftProxyCommon.this.getDiskDriveGUI(player.inventory, drive);
                    }
                    break;
                case 101:
                    if (tile instanceof TileComputer computer) {
                        return ComputerCraftProxyCommon.this.getComputerGUI(computer);
                    }
                    break;
                case 102:
                    if (tile instanceof TilePrinter printer) {
                        return ComputerCraftProxyCommon.this.getPrinterGUI(player.inventory, printer);
                    }
                    break;
                case 103:
                    if (tile instanceof TileTurtle turtle) {
                        return ComputerCraftProxyCommon.this.getTurtleGUI(player.inventory, turtle);
                    }
                    break;
                case 105:
                    return ComputerCraftProxyCommon.this.getPrintoutGUI(player.inventory);
                case 106:
                    return ComputerCraftProxyCommon.this.getPocketComputerGUI(player.inventory);
                case 104:
                default:
                    break;
            }

            return null;
        }

        @SubscribeEvent
        public void onConnectionOpened(ClientConnectedToServerEvent event) {
            ComputerCraft.proxy.clientConnected(event.manager);
        }

        @SubscribeEvent
        public void onConnectionClosed(ClientDisconnectionFromServerEvent event) {
            ComputerCraft.proxy.clientDisconnected(event.manager);
        }

        @SubscribeEvent
        public void onClientTick(ClientTickEvent event) {
            if (event.phase == Phase.START) {
                ComputerCraft.clientComputerRegistry.update();
            }
        }

        @SubscribeEvent
        public void onServerTick(ServerTickEvent event) {
            if (event.phase == Phase.START) {
                ComputerCraftProxyCommon.tickServer();
            }
        }

        @SubscribeEvent
        public void onWorldLoad(Load event) {}

        @SubscribeEvent
        public void onWorldUnload(Unload event) {}

        // -------------------------------------------------------------------------
        // Chat Box events
        // -------------------------------------------------------------------------

        @SubscribeEvent
        public void onServerChat(ServerChatEvent event) {
            ChatBoxManager.dispatchChat(event.username, event.message);
        }

        @SubscribeEvent
        public void onPlayerCommand(CommandEvent event) {
            // Observe-only: the command is not cancelled.
            if (!(event.sender instanceof EntityPlayer)) return;
            String playerName = ((EntityPlayer) event.sender).getGameProfile()
                .getName();
            String commandName = event.command.getCommandName();
            String[] params = event.parameters;
            Map<Integer, String> arguments = new LinkedHashMap<>();
            arguments.put(1, commandName); // index 1 = command name
            for (int i = 0; i < params.length; i++) {
                arguments.put(i + 2, params[i]); // 2-based for remaining tokens
            }
            ChatBoxManager.dispatchCommand(playerName, arguments);
        }

        @SubscribeEvent
        public void onLivingDeath(LivingDeathEvent event) {
            if (!(event.entity instanceof EntityPlayer)) return;
            EntityPlayer player = (EntityPlayer) event.entity;
            String playerName = player.getGameProfile()
                .getName();
            String damageType = event.source.getDamageType();
            String killer = "";
            Entity killerEntity = event.source.getEntity();
            if (killerEntity == null) {
                killerEntity = event.source.getSourceOfDamage();
            }
            if (killerEntity instanceof EntityPlayer) {
                killer = ((EntityPlayer) killerEntity).getGameProfile()
                    .getName();
            } else if (killerEntity != null) {
                killer = killerEntity.getCommandSenderName();
            }
            ChatBoxManager.dispatchDeath(playerName, killer, damageType);
        }
    }
}
