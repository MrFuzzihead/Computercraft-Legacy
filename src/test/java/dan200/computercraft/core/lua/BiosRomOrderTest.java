package dan200.computercraft.core.lua;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.squiddev.cobalt.LuaState;
import org.squiddev.cobalt.LuaTable;

import dan200.computercraft.core.apis.ILuaAPI;
import dan200.computercraft.core.computer.Computer;
import dan200.computercraft.core.filesystem.FileMount;
import dan200.computercraft.core.filesystem.FileSystem;
import dan200.computercraft.core.lua.lib.cobalt.CobaltMachine;

/**
 * Pins the <em>order</em> in which {@code bios.lua} loads the ROM APIs.
 *
 * <h2>Why this test exists</h2>
 * <p>
 * The ROM is not order-independent: {@code rom/apis/colours} reads {@code colors} while it loads, so
 * {@code colors} has to come first. {@code bios.lua} used to iterate {@code fs.list("rom/apis")} in
 * whatever order the mount returned, and that order is not specified:
 * </p>
 * <ul>
 * <li>a jar's zip entry order and NTFS both happen to be alphabetical, which is why this worked for
 * years on Windows and in game;</li>
 * <li>ext4 returns hash order, so on a Linux box {@code colours} can be listed before
 * {@code colors}.</li>
 * </ul>
 * <p>
 * The first time the whole suite ran on Linux, 44 ROM tests failed with a blank screen: loading
 * {@code colours} first threw, and {@code printError} then died on {@code colors.red} before it
 * could print the real message. {@code bios.lua} now sorts the list, and this test mounts the ROM
 * so that {@code fs.list} returns it reversed — the worst order — to prove the sort is what keeps
 * the two paths agreeing.
 * </p>
 * <p>
 * Do not "fix" a failure here by relaxing the assertion: if {@code colours} is missing again, the
 * bug is back and it will only show up on a player's Linux server.
 * </p>
 */
class BiosRomOrderTest {

    /** A {@link FileMount} whose directory listings come back in reverse order. */
    private static final class ReversedListingMount extends FileMount {

        ReversedListingMount(File rootPath, long capacity) {
            super(rootPath, capacity);
        }

        @Override
        public void list(String path, List<String> contents) throws IOException {
            super.list(path, contents);
            Collections.reverse(contents);
        }
    }

    /**
     * Boots the real BIOS with the ROM mounted behind {@link ReversedListingMount}.
     *
     * @return the machine, parked wherever the BIOS left it
     */
    private static CobaltMachine bootWithReversedRom() throws Exception {
        File rom = new File("src/main/resources/assets/computercraft/lua/rom");
        assertTrue(rom.isDirectory(), "the Lua ROM must be present at " + rom.getAbsolutePath());

        CobaltMachine machine = LuaTestMachine.create();
        Computer computer = computerOf(machine);

        File hdd = Files.createTempDirectory("cc-bios-rom-order")
            .toFile();
        hdd.deleteOnExit();

        // Start the filesystem from scratch so the machine's own mount cannot be picked up by mistake.
        java.lang.reflect.Field fsField = Computer.class.getDeclaredField("m_fileSystem");
        fsField.setAccessible(true);
        FileSystem fs = new FileSystem("hdd", new FileMount(hdd, 4L * 1024 * 1024));
        fs.mount("rom", "rom", new ReversedListingMount(rom, 4L * 1024 * 1024));
        fsField.set(computer, fs);

        java.lang.reflect.Field apisField = Computer.class.getDeclaredField("m_apis");
        apisField.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<ILuaAPI> apis = (List<ILuaAPI>) apisField.get(computer);
        for (ILuaAPI api : apis) {
            machine.addAPI(api);
            api.startup();
        }

        try (InputStream bios = BiosRomOrderTest.class.getResourceAsStream("/assets/computercraft/lua/bios.lua")) {
            assertNotNull(bios, "bios.lua must be on the test classpath");
            machine.loadBios(bios);
        }

        // Let the shell reach its prompt, the way BiosBatchAHeadlessTest does.
        for (int i = 0; i < 5 && !machine.isFinished(); i++) {
            machine.handleEvent("tick", new Object[0]);
        }
        return machine;
    }

    private static Computer computerOf(CobaltMachine machine) throws Exception {
        java.lang.reflect.Field computerField = CobaltMachine.class.getDeclaredField("computer");
        computerField.setAccessible(true);
        return (Computer) computerField.get(machine);
    }

    @Test
    void apiLoadingIsSortedSoColoursAlwaysFollowsColors() throws Exception {
        CobaltMachine machine = bootWithReversedRom();

        assertFalse(
            machine.isFinished(),
            "the boot died: an API ran before the API it depends on (fs.list order was not normalised)");

        LuaState state = machine.getLuaState();
        assertNotNull(state, "the machine must still expose its state");

        LuaTable globals = state.globals();
        assertInstanceOf(LuaTable.class, globals.rawget("colors"), "colors must be loaded");
        assertInstanceOf(
            LuaTable.class,
            globals.rawget("colours"),
            "colours must be loaded, and must be able to read colors while it loads");
    }
}
