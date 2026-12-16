package dan200.computercraft.gametest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;

import com.mojang.authlib.GameProfile;

import codechicken.lib.vec.BlockCoord;
import codechicken.multipart.MultiPartRegistry;
import codechicken.multipart.TMultiPart;
import codechicken.multipart.TileMultipart;
import codechicken.multipart.minecraft.TorchPart;
import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.ComputerCraftAPI;
import dan200.computercraft.api.filesystem.IMount;
import dan200.computercraft.api.filesystem.IWritableMount;
import dan200.computercraft.api.network.IWiredNetworkBridge;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralTargeted;
import dan200.computercraft.compat.fmp.FmpCompat;
import dan200.computercraft.compat.fmp.FmpItemCable;
import dan200.computercraft.compat.fmp.PartCable;
import dan200.computercraft.compat.fmp.PartModem;
import dan200.computercraft.compat.fmp.PartModemWithCableIntermediate;
import dan200.computercraft.shared.peripheral.PeripheralType;
import dan200.computercraft.shared.peripheral.common.BlockCable;
import dan200.computercraft.shared.peripheral.common.ItemCable;
import dan200.computercraft.shared.peripheral.modem.IReceiver;
import dan200.computercraft.shared.peripheral.modem.TileCable;
import dan200.computercraft.shared.peripheral.modem.WiredNodes;

/** FMP-typed in-game checks; only loaded when ForgeMultipart is present and initialized. */
final class FmpGameTestImpl {

    private static final int BASE_X = 20;
    private static final int BASE_Y = 120;
    private static final int BASE_Z = 12;

    private static int failures;
    private static int checks;

    private FmpGameTestImpl() {}

    static int runAll(World world) {
        failures = 0;
        checks = 0;

        clearArea(world);
        checkRegistration();
        checkPartPlacementAndGeometry(world);
        checkPeripheralProviderAndDrops(world);
        checkCableBlockConversion(world);
        checkWiredModemConversion(world);
        checkWiredModemWithCableConversion(world);
        checkItemPlacement(world);
        checkItemFallbackAndUpgrade(world);
        checkMixedNetworkPacketsAndPeripherals(world);
        checkMultipartBridge(world);
        checkMixedBlockMultipartBridge(world);
        checkPartModemActivationAndEvents(world);
        checkRemovalAndSlotConflict(world);
        clearArea(world);
        return failures;
    }

    static int checkCount() {
        return checks;
    }

    private static void check(String description, boolean condition) {
        checks++;
        if (condition) {
            System.out.println(GameTestMod.PREFIX + " ok   " + description);
        } else {
            failures++;
            System.out.println(GameTestMod.PREFIX + " FAIL " + description);
        }
    }

    private static void clearArea(World world) {
        clearRegion(world, BASE_X - 2, BASE_Y - 2, BASE_Z - 2, BASE_X + 12, BASE_Y + 2, BASE_Z + 8);
    }

    private static void clearRegion(World world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    world.setBlock(x, y, z, Blocks.air, 0, 3);
                }
            }
        }
    }

    private static TileMultipart multipartAt(World world, int x, int y, int z) {
        TileEntity tile = world.getTileEntity(x, y, z);
        return tile instanceof TileMultipart ? (TileMultipart) tile : null;
    }

    private static void placePart(World world, int x, int y, int z, TMultiPart part) {
        TileMultipart.addPart(world, new BlockCoord(x, y, z), part);
    }

    private static void setBlockCableState(World world, int x, int y, int z, int metadata, String label, boolean access,
        int id) {
        world.setBlock(x, y, z, ComputerCraft.Blocks.cable, metadata, 3);
        TileEntity tile = world.getTileEntity(x, y, z);
        if (tile instanceof TileCable) {
            NBTTagCompound tag = new NBTTagCompound();
            if (label != null) {
                tag.setString("label", label);
            }
            tag.setBoolean("peripheralAccess", access);
            tag.setInteger("peripheralID", id);
            ((TileCable) tile).readFromNBT(tag);
        }
    }

    // =========================================================================
    // Registration and basic parts
    // =========================================================================

    private static void checkRegistration() {
        check("FMP compat is active", FmpCompat.isActive());
        check("cable part factory registered", MultiPartRegistry.getPartFactory(PartCable.TYPE) != null);
        check("wired modem part factory registered", MultiPartRegistry.getPartFactory(PartModem.TYPE) != null);
        check(
            "wired modem+cable part factory registered",
            MultiPartRegistry.getPartFactory(PartModemWithCableIntermediate.TYPE) != null);
        Item cableItem = Item.getItemFromBlock(ComputerCraft.Blocks.cable);
        check("FMP cable item is selected", cableItem instanceof FmpItemCable);
        check("cable item keeps ItemCable hierarchy", cableItem instanceof ItemCable);
        if (cableItem instanceof ItemCable) {
            check("cable item damage 0 is cable", ((ItemCable) cableItem).getPeripheralType(0) == PeripheralType.Cable);
            check(
                "cable item damage 1 is wired modem",
                ((ItemCable) cableItem).getPeripheralType(1) == PeripheralType.WiredModem);
            check(
                "cable item keeps unlocalized names",
                "tile.computercraft:cable"
                    .equals(((ItemCable) cableItem).getUnlocalizedName(new ItemStack(cableItem, 1, 0)))
                    && "tile.computercraft:wired_modem"
                        .equals(((ItemCable) cableItem).getUnlocalizedName(new ItemStack(cableItem, 1, 1))));
            check("cable item keeps max stack size 64", cableItem.getItemStackLimit() == 64);
            List<ItemStack> subItems = new ArrayList<>();
            ((ItemCable) cableItem).getSubItems(cableItem, null, subItems);
            boolean hasCable = false;
            boolean hasModem = false;
            for (ItemStack stack : subItems) {
                if (stack != null && stack.getItem() == cableItem) {
                    hasCable |= stack.getItemDamage() == 0;
                    hasModem |= stack.getItemDamage() == 1;
                }
            }
            check(
                "cable creative subitems still include cable and modem",
                subItems.size() == 2 && hasCable && hasModem);
        }
        TMultiPart cable = MultiPartRegistry.getPartFactory(PartCable.TYPE)
            .createPart(PartCable.TYPE, new NBTTagCompound());
        check("factory creates PartCable", cable instanceof PartCable);
        TMultiPart preview = MultiPartRegistry.getPartFactory(PartModem.TYPE)
            .createPartForClientPreview(PartModem.TYPE, new NBTTagCompound());
        check("factory creates client preview PartModem", preview instanceof PartModem);
    }

    private static void checkPartPlacementAndGeometry(World world) {
        int x = BASE_X;
        int y = BASE_Y;
        int z = BASE_Z;
        placePart(world, x, y, z, new PartCable());
        TileMultipart tile = multipartAt(world, x, y, z);
        check("multipart tile created for PartCable", tile != null);
        if (tile == null) {
            return;
        }
        PartCable cable = (PartCable) tile.partMap(6);
        check("PartCable occupies center slot", cable != null);
        check("BlockCable.isCable sees multipart cable", BlockCable.isCable(world, x, y, z));
        check("WiredNodes.isCable sees multipart cable", WiredNodes.isCable(world, x, y, z));

        // Adjacent block cable makes the multipart cable extend an arm and bounds toward it.
        world.setBlock(x + 1, y, z, ComputerCraft.Blocks.cable, 13, 3);
        if (cable != null) {
            cable.onNeighborChanged();
            check("multipart cable connects toward adjacent block cable", cable.canConnect(5));
            check("multipart cable renders an arm toward adjacent block cable", cable.hasRenderArm(5));
            check("multipart cable bounds extend toward adjacent block cable", cable.getBounds().max.x == 1.0);
        }

        // Co-located modem joins by cost-0 internal edge and exposes only on its facing side.
        PartModem modem = new PartModem(2);
        placePart(world, x, y, z, modem);
        tile = multipartAt(world, x, y, z);
        check("co-located modem occupies its face slot", tile != null && tile.partMap(2) == modem);
        check("cable still occupies center slot with modem present", tile != null && tile.partMap(6) == cable);
        if (cable != null && modem != null) {
            cable.onNeighborChanged();
            List<dan200.computercraft.shared.peripheral.modem.IWiredNode> cableNeighbors = new ArrayList<>();
            cable.getInternalNeighbors(cableNeighbors);
            check("PartCable has the co-located modem as internal neighbor", cableNeighbors.contains(modem));
            check("cable arm connects to co-located modem", cable.canConnect(2) && cable.hasRenderArm(2));
            check("cable bounds extend toward co-located modem", cable.getBounds().min.z == 0.0);
            List<dan200.computercraft.shared.peripheral.modem.IWiredNode> modemNeighbors = new ArrayList<>();
            modem.getInternalNeighbors(modemNeighbors);
            check("PartModem has the co-located cable as internal neighbor", modemNeighbors.contains(cable));
            check("PartModem is not a conduit", !modem.isConduit());
            check("PartModem canExposePeripheral with co-located cable", modem.canExposePeripheral());
        }
        check(
            "second PartCable in center slot is rejected",
            tile != null && !TileMultipart.canPlacePart(world, new BlockCoord(x, y, z), new PartCable()));
    }

    private static void checkPeripheralProviderAndDrops(World world) {
        int x = BASE_X;
        int y = BASE_Y;
        int z = BASE_Z;
        TileMultipart tile = multipartAt(world, x, y, z);
        if (tile == null) {
            check("multipart tile exists for peripheral checks", false);
            return;
        }
        PartModem modem = (PartModem) tile.partMap(2);
        PartCable cable = (PartCable) tile.partMap(6);

        IPeripheral exposed = ComputerCraft.getPeripheralAt(world, x, y, z, 2);
        check("peripheral provider returns PartModem peripheral on facing side", exposed != null);
        if (exposed != null) {
            check("PartModem peripheral reports modem type", "modem".equals(exposed.getType()));
            check(
                "PartModem peripheral reports modem + peripheral_hub types",
                exposed instanceof dan200.computercraft.api.peripheral.IMultiTypePeripheral && "peripheral_hub"
                    .equals(((dan200.computercraft.api.peripheral.IMultiTypePeripheral) exposed).getTypes()[1]));
            check(
                "PartModem peripheral targets the part",
                exposed instanceof IPeripheralTargeted && ((IPeripheralTargeted) exposed).getTarget() == modem);
        }
        check(
            "peripheral provider returns null on non-facing side",
            ComputerCraft.getPeripheralAt(world, x, y, z, 3) == null);
        check(
            "PartModem getPeripheral only answers its face",
            modem != null && modem.getPeripheral(2) != null && modem.getPeripheral(3) == null);

        if (cable != null) {
            List<ItemStack> cableDrops = toList(cable.getDrops());
            check(
                "PartCable drops one cable item",
                cableDrops.size() == 1 && cableDrops.get(0)
                    .getItemDamage() == 0);
            ItemStack cablePick = cable.pickItem(null);
            check(
                "PartCable pick returns cable item",
                cablePick != null && Item.getItemFromBlock(ComputerCraft.Blocks.cable) == cablePick.getItem()
                    && cablePick.getItemDamage() == 0);
        }
        if (modem != null) {
            List<ItemStack> modemDrops = toList(modem.getDrops());
            check(
                "PartModem drops one wired modem item",
                modemDrops.size() == 1 && modemDrops.get(0)
                    .getItemDamage() == 1);
            ItemStack modemPick = modem.pickItem(null);
            check("PartModem pick returns wired modem item", modemPick != null && modemPick.getItemDamage() == 1);
        }
    }

    // =========================================================================
    // Block conversion
    // =========================================================================

    private static void checkCableBlockConversion(World world) {
        int x = BASE_X + 2;
        int y = BASE_Y;
        int z = BASE_Z;
        world.setBlock(x, y, z, Blocks.stone, 0, 3); // support for the added modem face
        setBlockCableState(world, x, y, z, 13, "cable-saved", false, -1);
        TileEntity before = world.getTileEntity(x, y, z);
        check("source cable block has TileCable", before instanceof TileCable);

        // Converter probes must not mutate the source block/tile.
        boolean canPlace = TileMultipart.canPlacePart(world, new BlockCoord(x, y, z), new PartModem(2));
        check("converter probe accepts modem placement on cable block", canPlace);
        check(
            "converter probe leaves source block untouched",
            world.getBlock(x, y, z) == ComputerCraft.Blocks.cable && world.getTileEntity(x, y, z) instanceof TileCable);

        placePart(world, x, y, z, new PartModem(2));
        TileMultipart tile = multipartAt(world, x, y, z);
        check("cable block converted to multipart", tile != null);
        if (tile == null) {
            return;
        }
        TMultiPart center = tile.partMap(6);
        check(
            "converted cable block became PartCable preserving label",
            center instanceof PartCable && "cable-saved".equals(((PartCable) center).getLabel()));
        check("added PartModem coexists in face slot", tile.partMap(2) instanceof PartModem);
    }

    private static void checkWiredModemConversion(World world) {
        int x = BASE_X + 3;
        int y = BASE_Y;
        int z = BASE_Z;
        world.setBlock(x, y, z - 1, Blocks.stone, 0, 3); // support north of the modem (dir 2)
        setBlockCableState(world, x, y, z, 2, "modem-saved", true, 321);
        placePart(world, x, y, z, new PartCable());
        TileMultipart tile = multipartAt(world, x, y, z);
        check("wired modem block converted to multipart", tile != null);
        if (tile == null) {
            return;
        }
        TMultiPart face = tile.partMap(2);
        check(
            "converted wired modem is PartModem on saved direction",
            face instanceof PartModem && ((PartModem) face).getDirection() == 2);
        if (face instanceof PartModem) {
            PartModem modem = (PartModem) face;
            check("converted modem label preserved", "modem-saved".equals(modem.getLabel()));
            check("converted modem access preserved", modem.isPeripheralAccessAllowed());
            check("converted modem id preserved", modem.getAttachedPeripheralID() == 321);
        }
        check("converted modem block has PartCable center", tile.partMap(6) instanceof PartCable);
    }

    private static void checkWiredModemWithCableConversion(World world) {
        int x = BASE_X + 4;
        int y = BASE_Y;
        int z = BASE_Z;
        world.setBlock(x, y, z + 1, Blocks.stone, 0, 3); // support south (dir 3)
        setBlockCableState(world, x, y, z, 9, "mid-saved", true, 555);
        // A torch on the west face forces a real FMP conversion without occupying the center or south face slot.
        placePart(world, x, y, z, new TorchPart(1));
        TileMultipart tile = multipartAt(world, x, y, z);
        check("wired modem+cable block conversion creates multipart tile", tile != null);
        if (tile == null) {
            return;
        }
        TMultiPart center = tile.partMap(6);
        check("wired modem+cable converts to intermediate part", center instanceof PartModemWithCableIntermediate);
        if (!(center instanceof PartModemWithCableIntermediate)) {
            return;
        }
        PartModemWithCableIntermediate mid = (PartModemWithCableIntermediate) center;
        check("intermediate preserves modem direction", mid.getModemDirection() == 3);
        check(
            "intermediate preserves modem label",
            "mid-saved".equals(
                mid.getModemPart()
                    .getLabel()));
        check(
            "intermediate preserves modem access",
            mid.getModemPart()
                .isPeripheralAccessAllowed());
        check(
            "intermediate preserves modem id",
            mid.getModemPart()
                .getAttachedPeripheralID() == 555);
        List<ItemStack> drops = toList(mid.getDrops());
        check(
            "intermediate drops modem and cable items",
            drops.size() == 2 && drops.get(0)
                .getItemDamage() == 1
                && drops.get(1)
                    .getItemDamage() == 0);

        // Exercise the split transition directly (the scheduled tick path runs the same method on the world tick).
        mid.scheduledTick();
        tile = multipartAt(world, x, y, z);
        check("intermediate split leaves multipart tile", tile != null);
        if (tile == null) {
            return;
        }
        check("split installs PartCable in center slot", tile.partMap(6) instanceof PartCable);
        TMultiPart modemPart = tile.partMap(3);
        check("split installs PartModem in saved face slot", modemPart instanceof PartModem);
        if (modemPart instanceof PartModem) {
            PartModem modem = (PartModem) modemPart;
            check("split preserves modem label", "mid-saved".equals(modem.getLabel()));
            check("split preserves modem access", modem.isPeripheralAccessAllowed());
            check("split preserves modem id", modem.getAttachedPeripheralID() == 555);
        }
        check("intermediate part is gone after split", !(tile.partMap(6) instanceof PartModemWithCableIntermediate));
    }

    private static void checkItemPlacement(World world) {
        int x = BASE_X + 7;
        int y = BASE_Y;
        int z = BASE_Z + 2;
        world.setBlock(x, y, z, Blocks.stone, 0, 3);
        FakePlayer player = FakePlayerFactory.getMinecraft((WorldServer) world);
        Item baseItem = Item.getItemFromBlock(ComputerCraft.Blocks.cable);

        ItemStack modemStack = new ItemStack(baseItem, 1, 1);
        boolean placedModem = ((FmpItemCable) baseItem)
            .onItemUse(modemStack, player, world, x, y, z, 1, 0.5F, 0.9F, 0.5F);
        check("FmpItemCable.onItemUse places a PartModem through FMP", placedModem);
        check("modem placement consumed the stack", modemStack.stackSize == 0);
        TileMultipart modemTile = multipartAt(world, x, y + 1, z);
        check(
            "placed multipart modem is direction down toward clicked support",
            modemTile != null && modemTile.partMap(0) instanceof PartModem
                && ((PartModem) modemTile.partMap(0)).getDirection() == 0);

        int x2 = x + 1;
        world.setBlock(x2, y, z, Blocks.stone, 0, 3);
        ItemStack cableStack = new ItemStack(baseItem, 1, 0);
        boolean placedCable = ((FmpItemCable) baseItem)
            .onItemUse(cableStack, player, world, x2, y, z, 1, 0.5F, 0.9F, 0.5F);
        check("FmpItemCable.onItemUse places a PartCable through FMP", placedCable);
        check("cable placement consumed the stack", cableStack.stackSize == 0);
        TileMultipart cableTile = multipartAt(world, x2, y + 1, z);
        check(
            "placed multipart cable occupies center slot",
            cableTile != null && cableTile.partMap(6) instanceof PartCable);

        // Removing the wall support must drop and remove the wall modem part.
        world.setBlock(x, y, z, Blocks.air, 0, 3);
        TileMultipart afterSupportLoss = multipartAt(world, x, y + 1, z);
        check(
            "PartModem is removed when its support block disappears",
            afterSupportLoss == null || afterSupportLoss.partMap(0) == null);
    }

    private static void checkItemFallbackAndUpgrade(World world) {
        int x = BASE_X + 10;
        int y = BASE_Y;
        int z = BASE_Z;
        clearRegion(world, x - 1, y - 1, z - 2, x + 2, y + 2, z + 2);

        world.setBlock(x, y, z, Blocks.stone, 0, 3);
        world.setBlock(x, y + 1, z, Blocks.stone, 0, 3);
        FakePlayer player = FakePlayerFactory.getMinecraft((WorldServer) world);
        Item cableItem = Item.getItemFromBlock(ComputerCraft.Blocks.cable);
        ItemStack rejectedStack = new ItemStack(cableItem, 1, 0);
        boolean rejected = ((FmpItemCable) cableItem)
            .onItemUse(rejectedStack, player, world, x, y, z, 1, 0.5F, 0.9F, 0.5F);
        check("rejected FMP placement returns false cleanly", !rejected);
        check("rejected FMP placement does not consume the item", rejectedStack.stackSize == 1);
        check(
            "rejected FMP placement leaves blocks untouched",
            world.getBlock(x, y, z) == Blocks.stone && world.getBlock(x, y + 1, z) == Blocks.stone);

        // Upgrading an existing block wall modem with a cable item converts it to a PartModem plus PartCable.
        world.setBlock(x, y + 1, z, Blocks.air, 0, 3);
        world.setBlock(x, y, z - 1, Blocks.stone, 0, 3);
        setBlockCableState(world, x, y, z, 2, "upgrade-saved", true, 432);
        ItemStack upgradeStack = new ItemStack(cableItem, 1, 0);
        boolean upgraded = ((FmpItemCable) cableItem)
            .onItemUse(upgradeStack, player, world, x, y, z, 1, 0.5F, 0.9F, 0.5F);
        check("cable item upgrades an existing block wall modem", upgraded);
        check("block-upgrade placement consumes the item", upgradeStack.stackSize == 0);
        TileMultipart upgradedTile = multipartAt(world, x, y, z);
        check("block wall modem upgrade becomes a multipart tile", upgradedTile != null);
        if (upgradedTile != null) {
            check("upgraded tile has a PartCable in the center slot", upgradedTile.partMap(6) instanceof PartCable);
            TMultiPart face = upgradedTile.partMap(2);
            check(
                "upgraded tile preserves the PartModem state",
                face instanceof PartModem && ((PartModem) face).getDirection() == 2
                    && "upgrade-saved".equals(((PartModem) face).getLabel())
                    && ((PartModem) face).isPeripheralAccessAllowed()
                    && ((PartModem) face).getAttachedPeripheralID() == 432);
        }
    }

    // =========================================================================
    // Mixed network behavior
    // =========================================================================

    private static void checkMixedNetworkPacketsAndPeripherals(World world) {
        int x = BASE_X + 6;
        int y = BASE_Y;
        int z = BASE_Z;
        int mz = z + 1;
        // Block cable at x, multipart at x+1. Modem support is north of multipart (z-1).
        world.setBlock(x, y, mz, ComputerCraft.Blocks.cable, 13, 3);
        TileEntity sourceTile = world.getTileEntity(x, y, mz);
        check("mixed network source is TileCable", sourceTile instanceof TileCable);
        if (!(sourceTile instanceof TileCable)) {
            return;
        }
        TileCable blockCable = (TileCable) sourceTile;

        placePart(world, x + 1, y, mz, new PartCable());
        TileMultipart tile = multipartAt(world, x + 1, y, mz);
        check("mixed network has multipart cable", tile != null && tile.partMap(6) instanceof PartCable);
        PartCable partCable = tile != null ? (PartCable) tile.partMap(6) : null;
        if (partCable == null) {
            return;
        }
        partCable.onNeighborChanged();
        check("multipart cable connects to adjacent block cable", partCable.canConnect(4));

        // Put a chest to the north (support side) and add an access-enabled PartModem in face 2.
        world.setBlock(x + 1, y, mz - 1, Blocks.chest, 0, 3);
        PartModem modem = new PartModem(2);
        modem.restoreState(true, 777);
        placePart(world, x + 1, y, mz, modem);
        tile = multipartAt(world, x + 1, y, mz);
        check("mixed network has PartModem", tile != null && tile.partMap(2) == modem);

        modem.update();
        check("PartModem caches local peripheral name", "inventory_777".equals(modem.getConnectedPeripheralName()));
        Map<String, IPeripheral> networkPeripherals = modem.getNetworkPeripherals();
        check(
            "mixed network peripheral map contains PartModem local peripheral",
            networkPeripherals.containsKey("inventory_777"));

        // Packet from block cable to a receiver registered on the PartModem.
        RecordingReceiver partReceiver = new RecordingReceiver(11);
        modem.addReceiver(partReceiver);
        RecordingReceiver blockReceiver = new RecordingReceiver(11);
        blockCable.addReceiver(blockReceiver);
        blockCable.transmit(11, 12, "mixed-to-part", 256.0, x + 0.5, y + 0.5, mz + 0.5, new Object());
        blockCable.updateEntity();
        check("mixed packet reaches PartModem exactly once", partReceiver.messages.size() == 1);
        if (!partReceiver.messages.isEmpty()) {
            ReceivedMessage message = partReceiver.messages.get(0);
            check("mixed packet payload preserved", "mixed-to-part".equals(message.payload));
            check("mixed packet distance counts one cable hop", message.distance == 3.0);
        }

        // Packet from PartModem back to a receiver on block cable.
        modem.update();
        modem.transmit(11, 13, "part-to-block", 256.0, x + 1.5, y + 0.5, mz + 0.5, new Object());
        modem.update();
        check("reverse mixed packet reaches block cable", blockReceiver.countWithPayload("part-to-block") == 1);

        // Removing the multipart cable makes the bare modem local-only again.
        TileMultipart currentTile = multipartAt(world, x + 1, y, mz);
        if (currentTile != null && partCable != null) {
            currentTile.remPart(partCable);
        }
        check("multipart position stops being a cable after cable removal", !BlockCable.isCable(world, x + 1, y, mz));
        modem.update();
        int before = partReceiver.messages.size();
        blockCable.transmit(11, 13, "after-split", 256.0, x + 0.5, y + 0.5, mz + 0.5, new Object());
        blockCable.updateEntity();
        check("bare modem no longer receives packets after cable removal", partReceiver.messages.size() == before);
    }

    private static void checkMultipartBridge(World world) {
        int ax = BASE_X;
        int bx = BASE_X + 6;
        int y = BASE_Y;
        int z = BASE_Z + 6;
        clearRegion(world, ax - 1, y - 2, z - 2, bx + 1, y + 2, z + 1);
        world.setBlock(ax, y, z - 1, Blocks.chest, 0, 3);
        world.setBlock(bx, y, z - 1, Blocks.chest, 0, 3);

        placePart(world, ax, y, z, new PartCable());
        PartModem modemA = new PartModem(2);
        modemA.restoreState(true, 602);
        placePart(world, ax, y, z, modemA);

        placePart(world, bx, y, z, new PartCable());
        PartModem modemB = new PartModem(2);
        modemB.restoreState(false, -1);
        placePart(world, bx, y, z, modemB);

        TileMultipart tileA = multipartAt(world, ax, y, z);
        TileMultipart tileB = multipartAt(world, bx, y, z);
        check("multipart bridge endpoints are multipart tiles", tileA != null && tileB != null);
        if (tileA == null || tileB == null) {
            return;
        }
        PartCable cableA = (PartCable) tileA.partMap(6);
        PartCable cableB = (PartCable) tileB.partMap(6);
        check("multipart bridge endpoints each have a PartCable", cableA != null && cableB != null);

        modemA.update();
        modemB.update();
        check(
            "multipart modem A resolves its local peripheral",
            "inventory_602".equals(modemA.getConnectedPeripheralName()));

        IPeripheral peripheralB = modemB.getPeripheral(2);
        RecordingComputerAccess accessB = new RecordingComputerAccess();
        check("multipart modem B exposes a peripheral", peripheralB != null);
        if (peripheralB != null) {
            peripheralB.attach(accessB);
        }
        modemB.update();
        check("no remote peripherals before multipart bridge", remoteNames(peripheralB, accessB).isEmpty());

        IWiredNetworkBridge bridge = ComputerCraftAPI.createWiredNetworkBridge(tileA, tileB);
        check("createWiredNetworkBridge accepts two multipart cable tiles", bridge != null);
        if (bridge == null) {
            if (peripheralB != null) {
                peripheralB.detach(accessB);
            }
            return;
        }
        check("multipart bridge reports valid", bridge.isValid());

        modemA.update();
        modemB.update();
        Set<String> remote = remoteNames(peripheralB, accessB);
        check("remote inventory appears across the multipart bridge", remote.contains("inventory_602"));
        check(
            "remote peripheral wrapper queued a peripheral event",
            accessB.events.contains("peripheral:inventory_602"));

        RecordingReceiver receiverB = new RecordingReceiver(21);
        modemB.addReceiver(receiverB);
        Object senderA = new Object();
        modemA.transmit(21, 22, "fmp-bridge-a", 256.0, ax + 0.5, y + 0.5, z + 0.5, senderA);
        modemA.update();
        check("multipart bridge forwards A to B exactly once", receiverB.messages.size() == 1);
        if (!receiverB.messages.isEmpty()) {
            ReceivedMessage message = receiverB.messages.get(0);
            check("multipart bridge A-to-B reply channel preserved", message.replyChannel == 22);
            check("multipart bridge A-to-B payload preserved", "fmp-bridge-a".equals(message.payload));
            check("multipart bridge A-to-B sender preserved", message.sender == senderA);
            check("multipart bridge A-to-B distance is 3", message.distance == 3.0);
        }

        RecordingReceiver receiverA = new RecordingReceiver(23);
        modemA.addReceiver(receiverA);
        Object senderB = new Object();
        modemB.transmit(23, 24, "fmp-bridge-b", 256.0, bx + 0.5, y + 0.5, z + 0.5, senderB);
        modemB.update();
        check("multipart bridge forwards B to A exactly once", receiverA.messages.size() == 1);
        if (!receiverA.messages.isEmpty()) {
            ReceivedMessage message = receiverA.messages.get(0);
            check("multipart bridge B-to-A payload preserved", "fmp-bridge-b".equals(message.payload));
            check("multipart bridge B-to-A distance is 3", message.distance == 3.0);
        }

        bridge.detach();
        check("multipart bridge reports invalid after detach", !bridge.isValid());
        modemB.update();
        check("remote inventory disappears after multipart bridge detach", remoteNames(peripheralB, accessB).isEmpty());
        check(
            "detaching the bridge queued a peripheral_detach event",
            accessB.events.contains("peripheral_detach:inventory_602"));

        int beforeDetachedSend = receiverB.messages.size();
        modemA.transmit(21, 22, "fmp-after-detach", 256.0, ax + 0.5, y + 0.5, z + 0.5, senderA);
        modemA.update();
        check("detached multipart bridge forwards no further packets", receiverB.messages.size() == beforeDetachedSend);
        if (peripheralB != null) {
            peripheralB.detach(accessB);
        }

        // Removing a cable part on one side must invalidate a new bridge automatically.
        IWiredNetworkBridge secondBridge = ComputerCraftAPI.createWiredNetworkBridge(tileA, tileB);
        check("second multipart bridge is valid", secondBridge != null && secondBridge.isValid());
        if (secondBridge != null) {
            tileA.remPart(cableA);
            check("removing the PartCable invalidates the bridge", !secondBridge.isValid());
            check("remaining multipart cable keeps no stale bridge", bridgeNeighbors(cableB).isEmpty());
        }
    }

    private static void checkMixedBlockMultipartBridge(World world) {
        int x = BASE_X;
        int mx = BASE_X + 6;
        int y = BASE_Y;
        int z = BASE_Z + 4;
        clearRegion(world, x - 1, y - 2, z - 2, mx + 1, y + 2, z + 1);
        world.setBlock(x, y, z, ComputerCraft.Blocks.cable, 13, 3);
        TileEntity blockTile = world.getTileEntity(x, y, z);
        check("mixed bridge block endpoint is a TileCable", blockTile instanceof TileCable);
        if (!(blockTile instanceof TileCable)) {
            return;
        }
        TileCable blockCable = (TileCable) blockTile;

        world.setBlock(mx, y, z - 1, Blocks.chest, 0, 3);
        placePart(world, mx, y, z, new PartCable());
        PartModem modem = new PartModem(2);
        modem.restoreState(false, -1);
        placePart(world, mx, y, z, modem);
        TileMultipart multipart = multipartAt(world, mx, y, z);
        check(
            "mixed bridge multipart endpoint has a PartCable",
            multipart != null && multipart.partMap(6) instanceof PartCable);
        if (multipart == null) {
            return;
        }

        IWiredNetworkBridge bridge = ComputerCraftAPI.createWiredNetworkBridge(blockCable, multipart);
        check("createWiredNetworkBridge accepts a block tile and a multipart tile", bridge != null);
        if (bridge == null) {
            return;
        }
        check("mixed block/multipart bridge reports valid", bridge.isValid());

        RecordingReceiver blockReceiver = new RecordingReceiver(31);
        blockCable.addReceiver(blockReceiver);

        modem.transmit(31, 32, "mixed-part-to-block", 256.0, mx + 0.5, y + 0.5, z + 0.5, new Object());
        modem.update();
        check("mixed bridge forwards multipart to block once", blockReceiver.messages.size() == 1);
        if (!blockReceiver.messages.isEmpty()) {
            check("mixed bridge multipart-to-block distance is 3", blockReceiver.messages.get(0).distance == 3.0);
        }
        RecordingReceiver modemReceiver = new RecordingReceiver(31);
        modem.addReceiver(modemReceiver);
        blockCable.transmit(31, 33, "mixed-block-to-part", 256.0, x + 0.5, y + 0.5, z + 0.5, new Object());
        blockCable.updateEntity();
        check("mixed bridge forwards block to multipart once", modemReceiver.messages.size() == 1);
        if (!modemReceiver.messages.isEmpty()) {
            check("mixed bridge block-to-multipart distance is 3", modemReceiver.messages.get(0).distance == 3.0);
        }

        bridge.detach();
        check("mixed bridge reports invalid after detach", !bridge.isValid());
    }

    private static void checkPartModemActivationAndEvents(World world) {
        int hubX = BASE_X;
        int observerX = BASE_X + 1;
        int y = BASE_Y;
        int z = BASE_Z + 2;
        clearRegion(world, hubX - 1, y - 2, z - 2, observerX + 1, y + 2, z + 1);
        // A dropper is a full solid block (valid wall-modem support) and an inventory peripheral, and unlike a
        // furnace, dispenser, or hopper it is not claimed or decorated by the game-test providers/decorators.
        world.setBlock(hubX, y, z - 1, Blocks.dropper, 0, 3);
        // Give the observer modem a solid support on its facing side so neighbor updates keep it in place.
        world.setBlock(observerX, y, z + 1, Blocks.stone, 0, 3);

        placePart(world, hubX, y, z, new PartCable());
        PartModem hub = new PartModem(2);
        hub.restoreState(false, 888);
        placePart(world, hubX, y, z, hub);

        placePart(world, observerX, y, z, new PartCable());
        PartModem observer = new PartModem(0);
        observer.restoreState(false, 999);
        placePart(world, observerX, y, z, observer);

        hub.update();
        observer.update();
        check("activation hub is co-located with a cable", hub.canExposePeripheral());
        check("activation hub starts without peripheral access", !hub.isPeripheralAccessAllowed());
        check("activation hub starts without a local name", hub.getConnectedPeripheralName() == null);

        IPeripheral observerPeripheral = observer.getPeripheral(0);
        RecordingComputerAccess observerAccess = new RecordingComputerAccess();
        check("observer modem exposes its peripheral", observerPeripheral != null);
        if (observerPeripheral == null) {
            return;
        }
        observerPeripheral.attach(observerAccess);
        observer.update();
        check(
            "observer sees no remote peripherals before activation",
            remoteNames(observerPeripheral, observerAccess).isEmpty());

        RecordingPlayer player = new RecordingPlayer((WorldServer) world);
        boolean toggledOn = hub.activate(player, null, null);
        check("PartModem.activate enables peripheral access", toggledOn && hub.isPeripheralAccessAllowed());
        check(
            "PartModem local peripheral name uses persisted id",
            "inventory_888".equals(hub.getConnectedPeripheralName()));
        check("enabling access sends one chat message", player.messages.size() == 1);
        if (!player.messages.isEmpty()) {
            checkChatTranslation(
                "connected chat message matches block wall modem",
                player.messages.get(0),
                "gui.computercraft:wired_modem.peripheral_connected",
                "inventory_888");
        }

        hub.update();
        observer.update();
        check(
            "activated local peripheral becomes remotely visible",
            remoteNames(observerPeripheral, observerAccess).contains("inventory_888"));
        check("remote peripheral attach event fired", observerAccess.events.contains("peripheral:inventory_888"));

        boolean toggledOff = hub.activate(player, null, null);
        check("PartModem.activate disables peripheral access", toggledOff && !hub.isPeripheralAccessAllowed());
        check("disabling access clears the local name", hub.getConnectedPeripheralName() == null);
        check("disabling access sends a second chat message", player.messages.size() == 2);
        if (player.messages.size() >= 2) {
            checkChatTranslation(
                "disconnected chat message matches block wall modem",
                player.messages.get(1),
                "gui.computercraft:wired_modem.peripheral_disconnected",
                "inventory_888");
        }

        hub.update();
        observer.update();
        check(
            "disabled local peripheral disappears remotely",
            remoteNames(observerPeripheral, observerAccess).isEmpty());
        check(
            "remote peripheral detach event fired",
            observerAccess.events.contains("peripheral_detach:inventory_888"));

        boolean reenabled = hub.activate(player, null, null);
        check("PartModem.activate can re-enable peripheral access", reenabled && hub.isPeripheralAccessAllowed());
        check(
            "local peripheral name persists across re-enable",
            "inventory_888".equals(hub.getConnectedPeripheralName()));
        check("persisted peripheral id is unchanged", hub.getAttachedPeripheralID() == 888);
        check("re-enabling sends a third chat message", player.messages.size() == 3);

        hub.update();
        observer.update();
        check(
            "re-enabled local peripheral is remotely visible again",
            remoteNames(observerPeripheral, observerAccess).contains("inventory_888"));
        observerPeripheral.detach(observerAccess);
    }

    private static void checkChatTranslation(String description, IChatComponent message, String expectedKey,
        String expectedArg) {
        boolean ok = message instanceof ChatComponentTranslation;
        if (ok) {
            ChatComponentTranslation translation = (ChatComponentTranslation) message;
            Object[] args = translation.getFormatArgs();
            ok = expectedKey.equals(translation.getKey()) && args != null
                && args.length > 0
                && expectedArg.equals(String.valueOf(args[0]));
        }
        check(description, ok);
    }

    private static Set<String> remoteNames(IPeripheral modem, IComputerAccess access) {
        if (modem == null) {
            return Collections.emptySet();
        }
        int method = methodIndex(modem, "getNamesRemote");
        if (method < 0) {
            return Collections.emptySet();
        }
        Object[] result = call(modem, access, method, new Object[0]);
        if (result == null || result.length == 0 || !(result[0] instanceof Map)) {
            return Collections.emptySet();
        }
        Set<String> names = new HashSet<>();
        for (Object value : ((Map<?, ?>) result[0]).values()) {
            if (value instanceof String) {
                names.add((String) value);
            }
        }
        return names;
    }

    private static int methodIndex(IPeripheral peripheral, String name) {
        String[] names = peripheral.getMethodNames();
        if (names == null) {
            return -1;
        }
        for (int i = 0; i < names.length; i++) {
            if (name.equals(names[i])) {
                return i;
            }
        }
        return -1;
    }

    private static Object[] call(IPeripheral peripheral, IComputerAccess access, int method, Object[] arguments) {
        try {
            return peripheral.callMethod(access, null, method, arguments);
        } catch (Exception e) {
            check("peripheral call threw: " + e, false);
            return null;
        }
    }

    private static List<dan200.computercraft.shared.peripheral.modem.IWiredNode> bridgeNeighbors(
        dan200.computercraft.shared.peripheral.modem.IWiredNode node) {
        List<dan200.computercraft.shared.peripheral.modem.IWiredNode> neighbors = new ArrayList<>();
        node.getBridgeNeighbors(neighbors);
        return neighbors;
    }

    private static void checkRemovalAndSlotConflict(World world) {
        int x = BASE_X + 8;
        int y = BASE_Y;
        int z = BASE_Z;
        placePart(world, x, y, z, new PartCable());
        TileMultipart tile = multipartAt(world, x, y, z);
        if (tile == null) {
            check("removal test tile exists", false);
            return;
        }
        TMultiPart cable = tile.partMap(6);
        check("removal test has cable", cable != null);
        check("cable present before removal", BlockCable.isCable(world, x, y, z));
        if (cable != null) {
            tile.remPart(cable);
        }
        check("empty multipart position is no longer a cable", !BlockCable.isCable(world, x, y, z));
        check("removing last part clears tile", multipartAt(world, x, y, z) == null);
    }

    private static final class RecordingPlayer extends FakePlayer {

        final List<IChatComponent> messages = new ArrayList<>();

        RecordingPlayer(WorldServer world) {
            super(world, new GameProfile(UUID.randomUUID(), "fmp-gametest"));
        }

        @Override
        public void addChatMessage(IChatComponent message) {
            this.messages.add(message);
        }
    }

    private static final class RecordingComputerAccess implements IComputerAccess {

        final List<String> events = new ArrayList<>();

        @Override
        public String mount(String var1, IMount var2) {
            return null;
        }

        @Override
        public String mount(String var1, IMount var2, String var3) {
            return null;
        }

        @Override
        public String mountWritable(String var1, IWritableMount var2) {
            return null;
        }

        @Override
        public String mountWritable(String var1, IWritableMount var2, String var3) {
            return null;
        }

        @Override
        public void unmount(String var1) {}

        @Override
        public int getID() {
            return 42;
        }

        @Override
        public void queueEvent(String event, Object[] arguments) {
            String arg = arguments != null && arguments.length > 0 ? String.valueOf(arguments[0]) : "";
            this.events.add(event + ":" + arg);
        }

        @Override
        public String getAttachmentName() {
            return "modem";
        }
    }

    private static <T> List<T> toList(Iterable<T> iterable) {
        List<T> result = new ArrayList<>();
        if (iterable != null) {
            for (T t : iterable) {
                result.add(t);
            }
        }
        return result;
    }

    private static final class RecordingReceiver implements IReceiver {

        private final int channel;
        final List<ReceivedMessage> messages = new ArrayList<>();

        RecordingReceiver(int channel) {
            this.channel = channel;
        }

        int countWithPayload(Object payload) {
            int count = 0;
            for (ReceivedMessage message : this.messages) {
                if (payload == null ? message.payload == null : payload.equals(message.payload)) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public int getChannel() {
            return this.channel;
        }

        @Override
        public Vec3 getWorldPosition() {
            return Vec3.createVectorHelper(0, 0, 0);
        }

        @Override
        public double getReceiveRange() {
            return 256;
        }

        @Override
        public void receive(int replyChannel, Object payload, double distance, Object senderObject) {
            this.messages.add(new ReceivedMessage(replyChannel, payload, distance, senderObject));
        }
    }

    private static final class ReceivedMessage {

        final int replyChannel;
        final Object payload;
        final double distance;
        final Object sender;

        ReceivedMessage(int replyChannel, Object payload, double distance, Object sender) {
            this.replyChannel = replyChannel;
            this.payload = payload;
            this.distance = distance;
            this.sender = sender;
        }
    }
}
