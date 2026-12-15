package dan200.computercraft.shared.peripheral.modem;

import java.util.Map;

import net.minecraft.util.Vec3;

import dan200.computercraft.api.peripheral.IPeripheral;

/**
 * Host contract for the shared wired modem peripheral ({@link TileCable.Peripheral}).
 *
 * <p>
 * The block wall modem and full wired modem use {@link TileCable} as their host. A future multipart modem part can
 * supply its own host so it reuses the exact {@code modem} / {@code peripheral_hub} method surface, remote wrapper
 * handling, attach/detach lifecycle, sender identity, and equality semantics without duplicating that code.
 * </p>
 *
 * <p>
 * Worker-facing methods ({@link #getLocalPeripheralNameForSide}, {@link #getNetworkPeripherals},
 * {@link #addAttachedModem}, {@link #removeAttachedModem}) may be called from a Computer Worker thread; they must not
 * read the world or touch disk. Position and wired-network access are used from the server thread and modem callbacks.
 * </p>
 */
public interface IWiredModemHost {

    /**
     * The shared modem state used by this host's modem peripheral(s).
     */
    ModemState getModemState();

    /**
     * The network that receives packets transmitted by a modem attached to this host.
     */
    INetwork getWiredNetwork();

    /**
     * The modem face position for a peripheral on the given side (or the host default when {@code side < 0}).
     */
    Vec3 getModemPosition(int side);

    /**
     * The local peripheral name this host exposes for a modem on the given side, or {@code null}. Pure cached read.
     */
    String getLocalPeripheralNameForSide(int side);

    /**
     * A copy of the current network-wide peripheral map. Pure cached read.
     */
    Map<String, IPeripheral> getNetworkPeripherals();

    /**
     * Registers a modem peripheral whose remote wrappers should be synced when the network map is rebuilt.
     */
    void addAttachedModem(TileCable.Peripheral modem);

    /**
     * Removes a modem peripheral from the sync set.
     */
    void removeAttachedModem(TileCable.Peripheral modem);

    /**
     * The object identifying this modem host for {@code IPeripheralTargeted} and peer resolution. For a block host this
     * is the tile entity; for a multipart part it should be the part host object.
     */
    Object getPeripheralTarget();
}
