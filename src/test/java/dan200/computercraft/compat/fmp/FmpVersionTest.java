package dan200.computercraft.compat.fmp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Pure version-gate tests for {@link FmpCompat}; no ForgeMultipart classes are needed. */
class FmpVersionTest {

    @Test
    void parsesLeadingNumericVersionSegments() {
        assertArrayEquals(new int[] { 2, 0, 1 }, FmpCompat.parseVersion("2.0.1"));
        assertArrayEquals(new int[] { 2, 0, 0 }, FmpCompat.parseVersion("2.0.0-GTNH"));
        assertArrayEquals(new int[] { 10, 3, 4 }, FmpCompat.parseVersion("v10.3.4"));
        assertArrayEquals(new int[] { 2, 0, 0 }, FmpCompat.parseVersion("2.0"));
    }

    @Test
    void rejectsMissingOrUnparseableVersions() {
        assertFalse(FmpCompat.isSupportedVersion(null));
        assertFalse(FmpCompat.isSupportedVersion(""));
        assertFalse(FmpCompat.isSupportedVersion("dev"));
        assertFalse(FmpCompat.isSupportedVersion("unknown"));
    }

    @Test
    void requiresAtLeastVersionTwo() {
        assertFalse(FmpCompat.isSupportedVersion("1.9.9"));
        assertFalse(FmpCompat.isSupportedVersion("0.9"));
        assertTrue(FmpCompat.isSupportedVersion("2.0.0"));
        assertTrue(FmpCompat.isSupportedVersion("2.0.1"));
        assertTrue(FmpCompat.isSupportedVersion("2.1.0"));
        assertTrue(FmpCompat.isSupportedVersion("3.0.0"));
    }
}
