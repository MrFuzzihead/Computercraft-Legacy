package dan200.computercraft.api.peripheral;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

/**
 * A thread-safe collection of the computers a peripheral is attached to.
 *
 * <p>
 * Ported from CC: Tweaked 1.120.2 ({@code api/peripheral/AttachedComputerSet.java}, MPL-2.0; see NOTICE section 2).
 * </p>
 *
 * <p>
 * A peripheral that keeps state per computer — a sensor that queues events, a chat box that remembers who is
 * listening, a rack that manages inner peripherals — needs this set, and it needs three properties that a plain
 * {@code HashSet} does not give it:
 * </p>
 *
 * <ul>
 * <li>{@link #add} and {@link #remove} are safe from the computer thread and the server thread at once;</li>
 * <li>no computer can be used after it has been detached, so the {@link NotAttachedException} that
 * {@link IComputerAccess} throws when that happens can never escape from {@link #forEach} or
 * {@link #queueEvent};</li>
 * <li>handing out an iterator would break the previous point, so iteration goes through {@link #forEach(Consumer)}
 * while the read lock is held.</li>
 * </ul>
 *
 * <pre>
 * {@code
 * private final AttachedComputerSet computers = new AttachedComputerSet();
 *
 * public void attach(IComputerAccess computer) { computers.add(computer); }
 * public void detach(IComputerAccess computer) { computers.remove(computer); }
 * public void onSomethingHappened() { computers.queueEvent("something", "detail"); }
 * }
 * </pre>
 */
public final class AttachedComputerSet {

    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final Set<IComputerAccess> computers = new HashSet<>(0);

    /** Called from {@link IPeripheral#attach}. */
    public void add(IComputerAccess computer) {
        lock.writeLock()
            .lock();
        try {
            computers.add(computer);
        } finally {
            lock.writeLock()
                .unlock();
        }
    }

    /** Called from {@link IPeripheral#detach}. */
    public void remove(IComputerAccess computer) {
        lock.writeLock()
            .lock();
        try {
            computers.remove(computer);
        } finally {
            lock.writeLock()
                .unlock();
        }
    }

    /**
     * Runs an action for every attached computer, with detach blocked for the duration.
     *
     * @param action what to do with each computer
     */
    public void forEach(Consumer<? super IComputerAccess> action) {
        lock.readLock()
            .lock();
        try {
            for (IComputerAccess computer : computers) {
                action.accept(computer);
            }
        } finally {
            lock.readLock()
                .unlock();
        }
    }

    /**
     * Queues an event on every attached computer.
     *
     * @param event     the event name
     * @param arguments the event arguments
     * @see IComputerAccess#queueEvent
     */
    public void queueEvent(String event, Object... arguments) {
        forEach(computer -> computer.queueEvent(event, arguments));
    }

    /**
     * Whether any computer is attached.
     *
     * <p>
     * For presentation only — rendering an "in use" icon, for instance. Do not guard logic with it: a computer may
     * detach between the check and the body, which is why {@link #forEach} exists.
     * </p>
     *
     * @return true when at least one computer is attached
     */
    public boolean hasComputers() {
        lock.readLock()
            .lock();
        try {
            return !computers.isEmpty();
        } finally {
            lock.readLock()
                .unlock();
        }
    }
}
