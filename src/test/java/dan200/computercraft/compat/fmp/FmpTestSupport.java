package dan200.computercraft.compat.fmp;

/** Runtime detection for FMP-typed unit tests so -PwithoutForgeMultipart can skip them cleanly. */
final class FmpTestSupport {

    private FmpTestSupport() {}

    static boolean runtimePresent() {
        try {
            Class.forName("codechicken.multipart.TMultiPart", false, FmpTestSupport.class.getClassLoader());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
