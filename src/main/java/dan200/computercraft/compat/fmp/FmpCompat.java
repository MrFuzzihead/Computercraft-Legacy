package dan200.computercraft.compat.fmp;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import dan200.computercraft.ComputerCraft;
import dan200.computercraft.shared.peripheral.modem.WiredNodes;

/**
 * Gate and lifecycle hook for the optional ForgeMultipart integration.
 *
 * <p>
 * This class deliberately contains no {@code codechicken.*} imports so it can be loaded and called when ForgeMultipart
 * is absent or too old. Only after the mod-presence, config, and version checks pass does {@link #init()} load
 * {@link FmpCompatImpl}.
 * </p>
 */
public final class FmpCompat {

    public static final String MOD_ID = "ForgeMultipart";

    private static final Pattern VERSION_PATTERN = Pattern.compile("^[vV]?(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?");

    private static final Object LOCK = new Object();
    private static Boolean s_gateAvailable;
    private static volatile boolean s_initialized;
    private static volatile boolean s_failed;

    private FmpCompat() {}

    /**
     * Whether the compatibility module should be used (mod present, config enabled, version at least 2.0.0). Safe to
     * call during preInit, before FMP classes are loaded.
     */
    public static boolean isAvailable() {
        return gateAvailable();
    }

    /**
     * Whether the compatibility module was successfully initialized this run.
     */
    public static boolean isActive() {
        return isAvailable() && s_initialized && !s_failed;
    }

    /**
     * Registers the multipart factory, converter, node lookup, and peripheral provider. Must run during ComputerCraft
     * init, before ForgeMultipart closes its part registry in postInit.
     */
    public static void init() {
        if (!isAvailable() || s_initialized || s_failed) {
            return;
        }
        synchronized (LOCK) {
            if (!isAvailable() || s_initialized || s_failed) {
                return;
            }
            try {
                FmpCompatImpl.init();
                s_initialized = true;
                ComputerCraft.logger
                    .info("[ComputerCraft] ForgeMultipart integration enabled ({} {}).", MOD_ID, installedVersion());
            } catch (Throwable t) {
                s_failed = true;
                s_initialized = false;
                try {
                    WiredNodes.clearLookup();
                } catch (Throwable ignored) {}
                ComputerCraft.logger.warn(
                    "[ComputerCraft] ForgeMultipart integration disabled; falling back to block cables: {}",
                    t.toString());
            }
        }
    }

    private static boolean gateAvailable() {
        Boolean cached = s_gateAvailable;
        if (cached != null) {
            return cached;
        }
        synchronized (LOCK) {
            if (s_gateAvailable != null) {
                return s_gateAvailable;
            }
            boolean available = evaluateGate();
            s_gateAvailable = available;
            return available;
        }
    }

    private static boolean evaluateGate() {
        if (!ComputerCraft.enableForgeMultipart) {
            return false;
        }
        try {
            if (!Loader.isModLoaded(MOD_ID)) {
                return false;
            }
            String version = installedVersion();
            if (!isSupportedVersion(version)) {
                ComputerCraft.logger.warn(
                    "[ComputerCraft] ForgeMultipart {} is older than the supported 2.0.0; multipart cables disabled.",
                    version);
                return false;
            }
            return true;
        } catch (Throwable t) {
            // Loader is not available or not initialized (for example in a headless unit test). Treat as absent.
            return false;
        }
    }

    private static String installedVersion() {
        try {
            for (ModContainer container : Loader.instance()
                .getModList()) {
                if (MOD_ID.equals(container.getModId())) {
                    return container.getVersion();
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Parses a leading {@code major[.minor[.patch]]} version and checks it is at least 2.0.0.
     */
    public static boolean isSupportedVersion(String version) {
        int[] parsed = parseVersion(version);
        if (parsed == null) {
            return false;
        }
        int major = parsed[0];
        return major >= 2;
    }

    static int[] parseVersion(String version) {
        if (version == null) {
            return null;
        }
        String trimmed = version.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        Matcher matcher = VERSION_PATTERN.matcher(trimmed);
        if (!matcher.find()) {
            return null;
        }
        int major = parsePart(matcher.group(1));
        int minor = parsePart(matcher.group(2));
        int patch = parsePart(matcher.group(3));
        if (major < 0 || minor < 0 || patch < 0) {
            return null;
        }
        return new int[] { major, minor, patch };
    }

    private static int parsePart(String part) {
        if (part == null) {
            return 0;
        }
        try {
            return Integer.parseInt(part);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Clears cached gate/init state; intended for unit tests. */
    static void resetForTesting() {
        synchronized (LOCK) {
            s_gateAvailable = null;
            s_initialized = false;
            s_failed = false;
        }
    }
}
