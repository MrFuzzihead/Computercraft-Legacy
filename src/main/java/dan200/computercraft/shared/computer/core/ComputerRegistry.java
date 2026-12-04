package dan200.computercraft.shared.computer.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/**
 * The set of live computers for one side (server or client), keyed by instance id.
 *
 * <p>
 * Every method is synchronized, and {@link #getComputers()} returns a snapshot rather than the live
 * {@code values()} view. Both are load-bearing:
 * </p>
 *
 * <ul>
 * <li>The registry is <em>not</em> a server-thread-only structure. A wired modem resolving the peripheral attached to
 * it calls {@code TileComputerBase.createServerComputer()} to turn a neighbouring computer into a
 * {@code ComputerPeripheral}, and that resolution runs on a Computer Worker thread when it happens inside
 * {@code IPeripheral.attach}. A worker registering a computer while the server thread was iterating the map produced
 * a {@code ConcurrentModificationException} in {@link ServerComputerRegistry#update()} and could corrupt the
 * {@code HashMap}'s table outright.</li>
 * <li>{@code update()} removes timed-out computers while it walks the collection. With a snapshot, removal cannot
 * disturb the walk, so an unload that re-enters the registry (for example a computer whose chunk unload callback
 * fires while it is being expired) stays safe.</li>
 * </ul>
 *
 * <p>
 * Insertion order is preserved so {@link #lookup(int)} and {@code update()} stay deterministic.
 * </p>
 *
 * @param <TComputer> the computer type this registry stores
 */
public class ComputerRegistry<TComputer extends IComputer> {

    private final Map<Integer, TComputer> m_computers = new LinkedHashMap<>();
    private int m_nextUnusedInstanceID;
    private int m_sessionID;

    protected ComputerRegistry() {
        this.reset();
    }

    public synchronized int getSessionID() {
        return this.m_sessionID;
    }

    /**
     * Allocates the next unused instance id. The increment is part of the synchronized method on purpose: two
     * concurrent creators (a tile entity on the server thread and a modem attach on a worker) must not be handed the
     * same id.
     */
    public synchronized int getUnusedInstanceID() {
        return this.m_nextUnusedInstanceID++;
    }

    /**
     * A snapshot of the registered computers, in insertion order.
     *
     * <p>
     * Iterating the returned collection never throws {@code ConcurrentModificationException} when the registry changes
     * concurrently, and mutations to it do not affect the registry.
     * </p>
     *
     * @return a copy of the current computer set; never {@code null}
     */
    public synchronized Collection<TComputer> getComputers() {
        return new ArrayList<>(this.m_computers.values());
    }

    public synchronized TComputer get(int instanceID) {
        return instanceID >= 0 ? this.m_computers.get(instanceID) : null;
    }

    public synchronized TComputer lookup(int computerID) {
        if (computerID >= 0) {
            for (TComputer computer : this.m_computers.values()) {
                if (computer.getID() == computerID) {
                    return computer;
                }
            }
        }

        return null;
    }

    public synchronized boolean contains(int instanceID) {
        return this.m_computers.containsKey(instanceID);
    }

    /**
     * Registers a computer, replacing any existing entry for the same instance id.
     *
     * <p>
     * The replacement goes through {@link #remove(int)} outside the lock so that a subclass's unload-and-broadcast side
     * effects do not run while the registry monitor is held: {@code remove} queues a computer task, and holding the
     * registry across a queue operation is a lock ordering that buys nothing.
     * </p>
     */
    public void add(int instanceID, TComputer computer) {
        if (this.contains(instanceID)) {
            this.remove(instanceID);
        }

        synchronized (this) {
            this.m_computers.put(instanceID, computer);
            this.m_nextUnusedInstanceID = Math.max(this.m_nextUnusedInstanceID, instanceID + 1);
        }
    }

    public synchronized void remove(int instanceID) {
        this.m_computers.remove(instanceID);
    }

    /**
     * Clears the registry and starts a new session.
     *
     * <p>
     * Synchronized as a whole so a computer cannot be added between the clear and the id reset.
     * </p>
     */
    public synchronized void reset() {
        this.m_computers.clear();
        this.m_nextUnusedInstanceID = 0;
        this.m_sessionID = new Random().nextInt();
    }
}
