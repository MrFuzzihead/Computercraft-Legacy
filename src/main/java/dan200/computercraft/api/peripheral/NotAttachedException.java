package dan200.computercraft.api.peripheral;

/**
 * Thrown by an {@link IComputerAccess} when the peripheral using it is no longer attached to that computer.
 *
 * <p>
 * Ported from CC: Tweaked 1.120.2 ({@code api/peripheral/NotAttachedException.java}, MPL-2.0; see NOTICE section 2).
 * It replaces the bare {@code IllegalStateException} ComputerCraft 1.7.10 threw, so an add-on can catch it by type
 * instead of matching a message.
 * </p>
 */
public class NotAttachedException extends IllegalStateException {

    private static final long serialVersionUID = 1221244785535553536L;

    public NotAttachedException() {
        super("You are not attached to this computer");
    }

    public NotAttachedException(String message) {
        super(message);
    }
}
