package dan200.computercraft.gametest;

import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import cpw.mods.fml.common.Loader;
import dan200.computercraft.ComputerCraft;
import dan200.computercraft.compat.fmp.FmpCompat;
import dan200.computercraft.shared.peripheral.common.ItemCable;
import dan200.computercraft.shared.peripheral.modem.WiredNodes;

/**
 * Entry point for ForgeMultipart game tests. This class deliberately avoids FMP imports so absent-runtime runs can
 * verify the gate without loading FMP classes; the FMP-typed checks live in {@link FmpGameTestImpl}.
 */
final class MultipartGameTests {

    private static final String FAIL = GameTestMod.PREFIX + " FAIL ";
    private static final String PASS = GameTestMod.PREFIX + " ok   ";

    private static int failures;
    private static int checks;

    private MultipartGameTests() {}

    static int runAll(World world) {
        failures = 0;
        checks = 0;
        if (world == null) {
            check("overworld exists for multipart test", false);
            return failures;
        }

        boolean modLoaded = Loader.isModLoaded("ForgeMultipart");
        if (FmpCompat.isAvailable()) {
            check("ForgeMultipart mod is loaded when compat gate is available", modLoaded);
            if (FmpCompat.isActive()) {
                failures += FmpGameTestImpl.runAll(world);
                checks += FmpGameTestImpl.checkCount();
            } else {
                check("FMP compat gate available but module not initialized", false);
            }
        } else {
            check("FMP compat gate unavailable when ForgeMultipart runtime is absent", !modLoaded);
            check("FMP compat is not active in absent mode", !FmpCompat.isActive());
            Item item = Item.getItemFromBlock(ComputerCraft.Blocks.cable);
            check(
                "block cable item is the non-FMP ItemCable in absent mode",
                item instanceof ItemCable && item.getClass() == ItemCable.class
                    && !item.getClass()
                        .getName()
                        .contains("compat.fmp"));
            check("block cable registration still works in absent mode", checkBlockCableStillWorks(world));
        }

        return failures;
    }

    private static boolean checkBlockCableStillWorks(World world) {
        int x = 24;
        int y = 120;
        int z = 16;
        world.setBlock(x, y, z, Blocks.air, 0, 3);
        world.setBlock(x, y, z, ComputerCraft.Blocks.cable, 13, 3);
        boolean ok = WiredNodes.isCable(world, x, y, z);
        TileEntity tile = world.getTileEntity(x, y, z);
        ok = ok && tile != null;
        ok = ok && WiredNodes.getNodesAt(world, x, y, z)
            .size() == 1;
        ok = ok && WiredNodes.findBridgeEndpoint(tile) == tile;
        world.setBlock(x, y, z, Blocks.air, 0, 3);
        return ok;
    }

    static int checkCount() {
        return checks;
    }

    static void check(String description, boolean condition) {
        checks++;
        if (condition) {
            System.out.println(PASS + description);
        } else {
            failures++;
            System.out.println(FAIL + description);
        }
    }
}
