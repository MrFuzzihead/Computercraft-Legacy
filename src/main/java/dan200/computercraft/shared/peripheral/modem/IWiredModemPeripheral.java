package dan200.computercraft.shared.peripheral.modem;

/**
 * Marker for wired modem peripherals that must never be exposed as local peripherals of another wired modem.
 *
 * <p>
 * {@link TileCable.Peripheral} implements this. A future multipart modem can either reuse {@link TileCable.Peripheral}
 * through {@link IWiredModemHost} or implement this marker on its own peripheral.
 * </p>
 */
public interface IWiredModemPeripheral {
}
