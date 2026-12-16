package dan200.computercraft.compat.fmp;

import codechicken.multipart.MultiPartRegistry;
import dan200.computercraft.ComputerCraft;
import dan200.computercraft.shared.peripheral.modem.WiredNodes;

/**
 * All FMP-typed registration lives here. Loaded only after {@link FmpCompat} verifies that ForgeMultipart 2.0.0 or
 * newer is present and enabled.
 */
final class FmpCompatImpl {

    private FmpCompatImpl() {}

    static void init() {
        MultiPartRegistry.registerPartFactory(
            new FmpPartFactory(),
            PartCable.TYPE,
            PartModem.TYPE,
            PartModemWithCableIntermediate.TYPE);
        MultiPartRegistry.registerConverter(new FmpConverter());
        WiredNodes.registerLookup(new FmpNodeLookup());
        ComputerCraft.registerPeripheralProvider(new FmpPeripheralProvider());
    }
}
