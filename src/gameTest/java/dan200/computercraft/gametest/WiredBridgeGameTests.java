package dan200.computercraft.gametest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.ComputerCraftAPI;
import dan200.computercraft.api.filesystem.IMount;
import dan200.computercraft.api.filesystem.IWritableMount;
import dan200.computercraft.api.network.IWiredNetworkBridge;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.shared.peripheral.modem.IReceiver;
import dan200.computercraft.shared.peripheral.modem.TileCable;
import dan200.computercraft.shared.peripheral.modem.TileWiredModemFull;

/**
 * In-game assertions for {@link ComputerCraftAPI#createWiredNetworkBridge} using two physically separate wired
 * networks built from full wired modems and adjacent chests.
 *
 * <p>
 * Runs on the server thread at {@code FMLServerStartedEvent}, so every world mutation and tile update here is on the
 * correct thread. Packets are drained synchronously with {@link TileCable#updateEntity()}, which is the same body the
 * server tick calls, so the test does not depend on tick timing or chunk unload ordering.
 * </p>
 */
final class WiredBridgeGameTests {

    private static final String FAIL = GameTestMod.PREFIX + " FAIL ";
    private static final String PASS = GameTestMod.PREFIX + " ok   ";

    /** Separate from the existing game-test areas (x=4..12,z=4 and x=16,z=0). */
    private static final int BASE_X = 4;
    private static final int BASE_Y = 120;
    private static final int BASE_Z = 8;

    private static final int CHEST_A_X = BASE_X;
    private static final int MODEM_A_X = BASE_X;
    private static final int CHEST_B_X = BASE_X + 6;
    private static final int MODEM_B_X = BASE_X + 6;

    private static int failures;
    private static int checks;

    private WiredBridgeGameTests() {}

    static int runAll(World world) {
        failures = 0;
        checks = 0;
        if (world == null) {
            check("overworld exists for wired bridge test", false);
            return failures;
        }

        Block fullModemBlock = ComputerCraft.Blocks.wiredModemFull;
        check("full wired modem block is registered", fullModemBlock != null);
        if (fullModemBlock == null) {
            return failures;
        }

        clearArea(world);

        TileEntity chestA = place(world, CHEST_A_X, BASE_Y - 1, BASE_Z, Blocks.chest, 0);
        TileEntity chestB = place(world, CHEST_B_X, BASE_Y - 1, BASE_Z, Blocks.chest, 0);
        check("chest A has a tile entity", chestA != null);
        check("chest B has a tile entity", chestB != null);

        place(world, MODEM_A_X, BASE_Y, BASE_Z, fullModemBlock, 0);
        place(world, MODEM_B_X, BASE_Y, BASE_Z, fullModemBlock, 0);

        TileWiredModemFull modemA = enableFullModem(world, MODEM_A_X, BASE_Y, BASE_Z);
        TileWiredModemFull modemB = enableFullModem(world, MODEM_B_X, BASE_Y, BASE_Z);
        check("modem A is a TileWiredModemFull", modemA != null);
        check("modem B is a TileWiredModemFull", modemB != null);
        if (modemA == null || modemB == null) {
            return failures;
        }

        IPeripheral modemPeripheralA = modemA.getPeripheral(0);
        check("modem A exposes a peripheral on its chest side", modemPeripheralA != null);
        if (modemPeripheralA == null) {
            return failures;
        }
        StubComputerAccess access = new StubComputerAccess();
        modemPeripheralA.attach(access);

        // Before the bridge the two networks are disconnected: modem A must see no remote inventory.
        modemA.updateEntity();
        modemB.updateEntity();
        Set<String> beforeBridge = remoteNames(modemPeripheralA, access);
        check("no remote inventory before the bridge exists", beforeBridge.isEmpty());

        IWiredNetworkBridge bridge = ComputerCraftAPI.createWiredNetworkBridge(modemA, modemB);
        check("createWiredNetworkBridge returns a handle", bridge != null);
        if (bridge == null) {
            modemPeripheralA.detach(access);
            return failures;
        }
        check("bridge reports valid", bridge.isValid());

        // Rebuild the network map across the bridge and sync the attached modem's remote list.
        modemA.updateEntity();
        modemB.updateEntity();
        Set<String> afterBridge = remoteNames(modemPeripheralA, access);
        check("remote inventory appears through the bridge", afterBridge.size() == 1);
        String remoteInventoryName = afterBridge.isEmpty() ? null
            : afterBridge.iterator()
                .next();
        check(
            "remote inventory uses the expected type name",
            remoteInventoryName != null && remoteInventoryName.startsWith("inventory_"));
        if (remoteInventoryName != null) {
            Object[] types = remoteTypes(modemPeripheralA, access, remoteInventoryName);
            check(
                "remote peripheral reports inventory type",
                types != null && types.length > 0 && "inventory".equals(types[0]));
            check(
                "remote inventory exposes size method",
                remoteMethodsContain(modemPeripheralA, access, remoteInventoryName, "size"));
        }

        // Packet forwarding from A to a receiver registered on B.
        RecordingReceiver receiverB = new RecordingReceiver(17);
        modemB.addReceiver(receiverB);
        Object senderA = new Object();
        Object payloadA = "bridge-payload-a";
        modemA.transmit(17, 23, payloadA, 256.0, MODEM_A_X + 0.5, BASE_Y + 0.5, BASE_Z + 0.5, senderA);
        // updateEntity() drains the transmit queue synchronously through the normal search/dispatch path.
        modemA.updateEntity();

        check("remote receiver got exactly one packet", receiverB.messages.size() == 1);
        if (!receiverB.messages.isEmpty()) {
            ReceivedMessage message = receiverB.messages.get(0);
            check("remote packet reply channel preserved", message.replyChannel == 23);
            check("remote packet payload preserved", payloadA.equals(message.payload));
            check("remote packet sender identity preserved", message.sender == senderA);
            check("remote packet distance across bridge is 3", message.distance == 3.0);
        }

        // Reverse direction: B transmits to a receiver on A.
        RecordingReceiver receiverA = new RecordingReceiver(18);
        modemA.addReceiver(receiverA);
        Object senderB = new Object();
        Object payloadB = "bridge-payload-b";
        modemB.transmit(18, 19, payloadB, 256.0, MODEM_B_X + 0.5, BASE_Y + 0.5, BASE_Z + 0.5, senderB);
        modemB.updateEntity();
        check("local receiver got exactly one reverse packet", receiverA.messages.size() == 1);
        if (!receiverA.messages.isEmpty()) {
            ReceivedMessage message = receiverA.messages.get(0);
            check("reverse packet payload preserved", payloadB.equals(message.payload));
            check("reverse packet sender identity preserved", message.sender == senderB);
            check("reverse packet distance across bridge is 3", message.distance == 3.0);
        }

        // Detach: remote discovery and packet forwarding must both stop.
        bridge.detach();
        check("bridge reports invalid after detach", !bridge.isValid());
        modemA.updateEntity();
        modemB.updateEntity();
        Set<String> afterDetach = remoteNames(modemPeripheralA, access);
        check("remote inventory disappears after detach", afterDetach.isEmpty());

        int packetsBeforeDetachedSend = receiverB.messages.size();
        modemA.transmit(17, 23, "after-detach", 256.0, MODEM_A_X + 0.5, BASE_Y + 0.5, BASE_Z + 0.5, senderA);
        modemA.updateEntity();
        check("detached bridge forwards no further packets", receiverB.messages.size() == packetsBeforeDetachedSend);

        modemPeripheralA.detach(access);
        return failures;
    }

    static int checkCount() {
        return checks;
    }

    private static void clearArea(World world) {
        for (int x = BASE_X - 1; x <= MODEM_B_X + 1; x++) {
            for (int y = BASE_Y - 1; y <= BASE_Y + 1; y++) {
                for (int z = BASE_Z - 1; z <= BASE_Z + 1; z++) {
                    world.setBlock(x, y, z, Blocks.air, 0, 3);
                }
            }
        }
    }

    private static TileEntity place(World world, int x, int y, int z, Block block, int metadata) {
        world.setBlock(x, y, z, block, metadata, 3);
        return world.getTileEntity(x, y, z);
    }

    private static TileWiredModemFull enableFullModem(World world, int x, int y, int z) {
        TileEntity tile = world.getTileEntity(x, y, z);
        if (!(tile instanceof TileWiredModemFull)) {
            return null;
        }
        TileWiredModemFull modem = (TileWiredModemFull) tile;
        // Equivalent to right-clicking the modem with peripheral access toggled on, without needing a player.
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("x", x);
        tag.setInteger("y", y);
        tag.setInteger("z", z);
        tag.setBoolean("PeripheralEnabled", true);
        modem.readFromNBT(tag);
        modem.updateEntity();
        return modem;
    }

    private static Set<String> remoteNames(IPeripheral modem, IComputerAccess access) {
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

    private static Object[] remoteTypes(IPeripheral modem, IComputerAccess access, String name) {
        int method = methodIndex(modem, "getTypeRemote");
        if (method < 0) {
            return null;
        }
        return call(modem, access, method, new Object[] { name });
    }

    private static boolean remoteMethodsContain(IPeripheral modem, IComputerAccess access, String name, String wanted) {
        int method = methodIndex(modem, "getMethodsRemote");
        if (method < 0) {
            return false;
        }
        Object[] result = call(modem, access, method, new Object[] { name });
        if (result == null || result.length == 0 || !(result[0] instanceof Map)) {
            return false;
        }
        for (Object value : ((Map<?, ?>) result[0]).values()) {
            if (wanted.equals(value)) {
                return true;
            }
        }
        return false;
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
            System.out.println(FAIL + "peripheral call threw: " + e);
            failures++;
            checks++;
            return null;
        }
    }

    private static void check(String name, boolean ok) {
        checks++;
        if (ok) {
            System.out.println(PASS + name);
        } else {
            failures++;
            System.out.println(FAIL + name);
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

    private static final class RecordingReceiver implements IReceiver {

        private final int channel;
        final List<ReceivedMessage> messages = new ArrayList<>();

        RecordingReceiver(int channel) {
            this.channel = channel;
        }

        @Override
        public int getChannel() {
            return channel;
        }

        @Override
        public Vec3 getWorldPosition() {
            return null;
        }

        @Override
        public double getReceiveRange() {
            return 256.0;
        }

        @Override
        public void receive(int replyChannel, Object payload, double distance, Object sender) {
            messages.add(new ReceivedMessage(replyChannel, payload, distance, sender));
        }
    }

    private static final class StubComputerAccess implements IComputerAccess {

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
            return 1;
        }

        @Override
        public void queueEvent(String var1, Object[] var2) {}

        @Override
        public String getAttachmentName() {
            return "modem";
        }
    }
}
