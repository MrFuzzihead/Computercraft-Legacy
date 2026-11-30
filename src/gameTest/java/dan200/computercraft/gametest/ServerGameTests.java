package dan200.computercraft.gametest;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.peripheral.IMultiTypePeripheral;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.IPeripheralDecorator;
import dan200.computercraft.api.peripheral.IPeripheralProvider;
import dan200.computercraft.api.peripheral.IPeripheralTargeted;
import dan200.computercraft.api.turtle.ITurtleUpgrade;
import dan200.computercraft.shared.pocket.PocketUpgrades;
import dan200.computercraft.shared.proxy.CCTurtleProxyCommon;

/**
 * The in-game assertions that do not need a running computer.
 *
 * <p>
 * Each {@code check*} method logs every failure with the {@code [CC-GAMETEST] FAIL} prefix so the exit code and the
 * log agree, and is individually guarded: one broken registry entry must not hide the other checks. Everything here
 * needs the real game — block and item registries, a live {@link World}, and ComputerCraft's own provider chain. Pure
 * logic is covered by the JUnit suite in {@code src/test/java}.
 * </p>
 */
final class ServerGameTests {

    private static final String FAIL = GameTestMod.PREFIX + " FAIL ";
    private static final String PASS = GameTestMod.PREFIX + " ok   ";

    /** The {@code inventory} method surface ComputerCraft 3.3.x exposes. Changing it is a parity decision. */
    private static final String[] INVENTORY_METHODS = new String[] { "size", "list", "getItemDetail", "getItemLimit",
        "pushItems", "pullItems" };

    /** Test area. High above spawn, so nothing generated is disturbed. */
    private static final int BASE_X = 4;
    private static final int BASE_Y = 120;
    private static final int BASE_Z = 4;

    private static int failures;
    private static int checks;

    private ServerGameTests() {}

    /**
     * Runs every assertion.
     *
     * @param world the overworld
     * @return the number of failed assertions
     */
    static int runAll(World world) {
        failures = 0;
        checks = 0;
        if (world == null) {
            check("overworld exists", false);
            return failures;
        }

        checkRegistries();
        checkTurtleUpgradeRegistry();
        checkPocketUpgradeRegistry();
        checkChestResolvesAsInventory(world);
        checkEarlyProviderBeatsGenericModules(world);
        checkResolutionIsEqualButNotIdentical(world);
        checkProviderRegisteredAfterComputerCraftBeatsTheGenericLayer(world);
        checkDecoratorExtendsAnExistingPeripheral(world);
        checkCableReportsEveryType(world);
        checkBlockProtectionIsReachable(world);

        return failures;
    }

    /** @return how many assertions {@link #runAll(World)} executed, for the combined summary */
    static int checkCount() {
        return checks;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Registry smoke checks
    // ---------------------------------------------------------------------------------------------------------

    private static void checkRegistries() {
        Block[] blocks = { ComputerCraft.Blocks.computer, ComputerCraft.Blocks.peripheral, ComputerCraft.Blocks.cable,
            ComputerCraft.Blocks.turtle, ComputerCraft.Blocks.turtleExpanded, ComputerCraft.Blocks.turtleAdvanced,
            ComputerCraft.Blocks.speaker, ComputerCraft.Blocks.chatBox, ComputerCraft.Blocks.redstoneRelay,
            ComputerCraft.Blocks.advancedWirelessModem, ComputerCraft.Blocks.wiredModemFull };
        for (Block block : blocks) {
            String name = block == null ? "null" : Block.blockRegistry.getNameForObject(block);
            check("block registered: " + name, block != null && name != null);
        }

        Item[] items = { ComputerCraft.Items.disk, ComputerCraft.Items.diskExpanded, ComputerCraft.Items.printout,
            ComputerCraft.Items.treasureDisk, ComputerCraft.Items.pocketComputer };
        for (Item item : items) {
            String name = item == null ? "null" : Item.itemRegistry.getNameForObject(item);
            check("item registered: " + name, item != null && name != null);
        }
    }

    /**
     * Turtle upgrades are stored by numeric id in world NBT, and {@code ComputerCraftAPI.registerTurtleUpgrade}
     * swallows failures, so the registry is only observable in-game.
     */
    private static void checkTurtleUpgradeRegistry() {
        for (int id = 1; id <= 6; id++) {
            check("built-in turtle upgrade " + id + " resolves", ComputerCraft.getTurtleUpgrade(id) != null);
        }

        Object proxy = ComputerCraft.turtleProxy;
        if (!(proxy instanceof CCTurtleProxyCommon)) {
            check("turtle proxy is a CCTurtleProxyCommon", false);
            return;
        }
        CCTurtleProxyCommon turtleProxy = (CCTurtleProxyCommon) proxy;
        Map<Integer, ITurtleUpgrade> upgrades = turtleProxy.getTurtleUpgrades();
        check("turtle upgrade registry is non-empty", !upgrades.isEmpty());

        for (Map.Entry<Integer, ITurtleUpgrade> entry : upgrades.entrySet()) {
            int id = entry.getKey();
            // 32767 is where ComputerCraft stops accepting an id; anything outside the range would be dropped on
            // save/load rather than fail loudly here.
            check("turtle upgrade id in range: " + id, id >= 0 && id < 32767);
            check("turtle upgrade id round-trips: " + id, ComputerCraft.getTurtleUpgrade(id) == entry.getValue());
        }

        boolean unmodifiable;
        try {
            // remove() rather than put(): if the view is NOT unmodifiable this leaves the registry untouched, where
            // a put(null) would corrupt it for the rest of the run.
            upgrades.remove(-1);
            unmodifiable = false;
        } catch (UnsupportedOperationException expected) {
            unmodifiable = true;
        }
        check("turtle upgrade registry view is unmodifiable", unmodifiable);
    }

    private static void checkPocketUpgradeRegistry() {
        for (int id = 1; id <= 6; id++) {
            check("built-in pocket upgrade " + id + " resolves", PocketUpgrades.getUpgrade(id) != null);
        }
        check(
            "pocket upgrade registry is non-empty",
            !PocketUpgrades.getRegisteredUpgrades()
                .isEmpty());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Peripheral provider behaviour
    // ---------------------------------------------------------------------------------------------------------

    private static void checkChestResolvesAsInventory(World world) {
        TileEntity chest = place(world, 0, Blocks.chest);
        check("chest has a tile entity", chest != null);
        check("chest tile is an IInventory", chest instanceof IInventory);

        IPeripheral peripheral = resolve(world, 0);
        check("chest resolves to a peripheral", peripheral != null);
        if (peripheral == null) {
            return;
        }

        check("chest type is inventory", "inventory".equals(peripheral.getType()));
        check(
            "inventory method surface is unchanged",
            java.util.Arrays.equals(INVENTORY_METHODS, peripheral.getMethodNames()));

        // pushItems/pullItems/pushFluid/pullFluid resolve their peer through this. A wrapper that drops it breaks
        // transfer between peripherals with no error, so it is pinned in-game rather than left to review.
        check("inventory peripheral is targeted", peripheral instanceof IPeripheralTargeted);
        if (peripheral instanceof IPeripheralTargeted) {
            check("inventory peripheral targets its tile", ((IPeripheralTargeted) peripheral).getTarget() == chest);
        }
    }

    /**
     * The keystone assertion behind the add-on plan: a provider registered in {@code preInit} is consulted before
     * ComputerCraft's generic {@code inventory} module, so an add-on can see (and claim) a machine tile that is an
     * {@code IInventory}. If this ever fails, the provider ordering changed behaviour and every add-on that relies on
     * it silently degrades to {@code inventory}.
     */
    private static void checkEarlyProviderBeatsGenericModules(World world) {
        TileEntity furnace = place(world, 1, GameTestMod.PROBE_BLOCK);
        check("probe block has a tile entity", furnace != null);
        check("probe block tile is an IInventory", furnace instanceof IInventory);

        IPeripheral peripheral = resolve(world, 1);
        check("probe block resolves to a peripheral", peripheral != null);
        if (peripheral != null) {
            check(
                "preInit provider wins over the generic inventory module",
                ProbePeripheral.TYPE.equals(peripheral.getType()));
            check("preInit provider result is the probe", peripheral instanceof ProbePeripheral);
        }
    }

    private static void checkResolutionIsEqualButNotIdentical(World world) {
        IPeripheral first = resolve(world, 0);
        IPeripheral second = resolve(world, 0);
        check("repeated resolution returns a peripheral", first != null && second != null);
        if (first == null || second == null) {
            return;
        }

        // ComputerCraft builds a fresh peripheral object per lookup and relies on equals() to decide whether the
        // attached one changed (Computer.setPeripheral). Identity is deliberately NOT stable; equality must be.
        check("resolution returns distinct instances", first != second);
        check("resolution is stable under equals", first.equals(second));
    }

    /**
     * The generic {@code inventory} provider is consulted only after every registered provider, so a provider
     * registered <em>after</em> ComputerCraft still wins for a tile that would otherwise become {@code inventory}.
     *
     * <p>
     * This is the property that makes an add-on able to extend a machine at all. It is also the one that changed:
     * the generic provider used to be part of ComputerCraft's own provider, registered at init, so anything registered
     * later never saw an inventory tile. A hopper is used rather than the chest the computer test relies on, because
     * the claiming provider stays registered for the rest of the run.
     * </p>
     */
    private static void checkProviderRegisteredAfterComputerCraftBeatsTheGenericLayer(World world) {
        TileEntity hopper = place(world, 3, Blocks.hopper);
        check("hopper has a tile entity", hopper != null);
        check("hopper tile is an IInventory", hopper instanceof IInventory);

        IPeripheral before = resolve(world, 3);
        check(
            "an unclaimed inventory tile still resolves as inventory",
            before != null && "inventory".equals(before.getType()));

        ComputerCraft.registerPeripheralProvider(new IPeripheralProvider() {

            @Override
            public IPeripheral getPeripheral(World world, int x, int y, int z, int side) {
                if (world.getBlock(x, y, z) != Blocks.hopper) {
                    return null;
                }
                return new ProbePeripheral(world.getTileEntity(x, y, z));
            }
        });

        IPeripheral after = resolve(world, 3);
        check(
            "a provider registered after ComputerCraft wins over the generic layer",
            after instanceof ProbePeripheral);
    }

    /**
     * A decorator can add a method to a peripheral ComputerCraft already resolved — the one thing a provider cannot do.
     *
     * <p>
     * The decorator is keyed on a dispenser rather than a chest so it cannot disturb the chest the computer phase
     * relies on: decorators, like providers, stay registered for the rest of the run.
     * </p>
     */
    private static void checkDecoratorExtendsAnExistingPeripheral(World world) {
        TileEntity dispenser = place(world, 4, Blocks.dispenser);
        check("dispenser has a tile entity", dispenser != null);

        IPeripheral before = resolve(world, 4);
        check("dispenser resolves as inventory", before != null && "inventory".equals(before.getType()));

        ComputerCraft.registerPeripheralDecorator(new IPeripheralDecorator() {

            @Override
            public IPeripheral decorate(World world, int x, int y, int z, int side, IPeripheral base) {
                if (world.getBlock(x, y, z) != Blocks.dispenser) {
                    return base;
                }
                return dan200.computercraft.api.peripheral.generic.GenericCombinedPeripheral.create(
                    Arrays.asList(base, new ProbePeripheral(world.getTileEntity(x, y, z))),
                    world.getTileEntity(x, y, z));
            }
        });

        IPeripheral after = resolve(world, 4);
        check("decorated dispenser is still a peripheral", after != null);
        if (after == null) {
            return;
        }

        List<String> methods = Arrays.asList(after.getMethodNames());
        check(
            "decorated peripheral keeps the inventory methods",
            methods.contains("size") && methods.contains("pushItems"));
        check("decorated peripheral gained the decorator's method", methods.contains("ping"));

        check(
            "decorated peripheral is multi-typed",
            after instanceof IMultiTypePeripheral && Arrays.asList(((IMultiTypePeripheral) after).getTypes())
                .contains("inventory")
                && Arrays.asList(((IMultiTypePeripheral) after).getTypes())
                    .contains(ProbePeripheral.TYPE));

        check(
            "decorated peripheral still forwards its target",
            after instanceof IPeripheralTargeted && ((IPeripheralTargeted) after).getTarget() == dispenser);
    }

    private static void checkCableReportsEveryType(World world) {
        TileEntity cable = place(world, 2, ComputerCraft.Blocks.wiredModemFull);
        check("wired modem has a tile entity", cable != null);

        IPeripheral peripheral = resolve(world, 2);
        check("wired modem resolves to a peripheral", peripheral != null);
        if (peripheral == null) {
            return;
        }

        check("wired modem is multi-typed", peripheral instanceof IMultiTypePeripheral);
        if (peripheral instanceof IMultiTypePeripheral) {
            String[] types = ((IMultiTypePeripheral) peripheral).getTypes();
            check(
                "wired modem reports modem + peripheral_hub",
                types != null && types.length == 2 && "modem".equals(types[0]) && "peripheral_hub".equals(types[1]));
            check("primary type is the first type", "modem".equals(peripheral.getType()));
        }
    }

    private static void checkBlockProtectionIsReachable(World world) {
        // The Tool Manipulator must call exactly this before dig/place/interact. It is public API; a change to it
        // breaks every add-on that respects block protection. 2000 blocks out is outside the spawn-protection box, so
        // the answer does not depend on server.properties.
        check(
            "ComputerCraft.isBlockEditable is callable with no player",
            ComputerCraft.isBlockEditable(world, 2000, 90, 2000, null));
    }

    // ---------------------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------------------

    private static TileEntity place(World world, int offset, Block block) {
        int x = BASE_X + offset * 2;
        int y = BASE_Y;
        int z = BASE_Z;
        world.setBlock(x, y, z, block);
        return world.getTileEntity(x, y, z);
    }

    private static IPeripheral resolve(World world, int offset) {
        return ComputerCraft.getPeripheralAt(world, BASE_X + offset * 2, BASE_Y, BASE_Z, 0);
    }

    static void check(String name, boolean ok) {
        checks++;
        if (ok) {
            System.out.println(PASS + name);
        } else {
            failures++;
            System.out.println(FAIL + name);
        }
    }
}
