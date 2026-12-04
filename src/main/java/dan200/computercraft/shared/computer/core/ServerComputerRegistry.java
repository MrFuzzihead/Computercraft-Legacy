package dan200.computercraft.shared.computer.core;

import net.minecraft.util.ChunkCoordinates;
import net.minecraft.world.World;

public class ServerComputerRegistry extends ComputerRegistry<ServerComputer> {

    /**
     * Advances every registered computer by one server tick.
     *
     * <p>
     * Iterates {@link #getComputers()}, which is a snapshot: a wired modem attach on a Computer Worker thread can
     * register a computer in the middle of this walk, and removing a timed-out computer must not disturb it either.
     * Expired entries are deleted through the base {@code remove} rather than an iterator over the live map.
     * </p>
     */
    public void update() {
        for (ServerComputer computer : this.getComputers()) {
            // Keep the computer alive as long as its chunk is still loaded.
            // This allows computers to continue running when the player is outside
            // the 64-block TileEntity tick range but the chunk remains loaded
            // (e.g. via a chunk loader, or normal server view-distance).
            boolean chunkLoaded = isChunkLoaded(computer);
            if (chunkLoaded) {
                computer.keepAlive();
            }
            if (computer.hasTimedOut()) {
                computer.unload();
                computer.broadcastDelete();
                // Already unloaded and announced above, so this must not route through remove(int), which does both
                // again and would broadcast a second delete for the same computer.
                super.remove(computer.getInstanceID());
            } else if (computer.getPosition() != null && !chunkLoaded) {
                // Positioned computers require a loaded world/chunk. Keep aging them
                // so a missed chunk-unload callback cannot leave an immortal entry.
                // Pocket computers have no position and retain their normal tick path.
                computer.advanceTimeout();
            } else {
                computer.update();
                if (computer.hasTerminalChanged() || computer.hasOutputChanged()) {
                    computer.broadcastState();
                }
            }
        }
    }

    /**
     * Returns {@code true} when the chunk containing {@code computer} is
     * currently loaded in its world. Returns {@code false} for pocket computers
     * (no fixed position) and for any computer whose world reference is absent.
     */
    private static boolean isChunkLoaded(ServerComputer computer) {
        World world = computer.getWorld();
        ChunkCoordinates pos = computer.getPosition();
        return world != null && pos != null && world.blockExists(pos.posX, pos.posY, pos.posZ);
    }

    public void add(int instanceID, ServerComputer computer) {
        super.add(instanceID, computer);
        computer.broadcastState();
    }

    @Override
    public void remove(int instanceID) {
        ServerComputer computer = this.get(instanceID);
        if (computer != null) {
            computer.unload();
            computer.broadcastDelete();
        }

        super.remove(instanceID);
    }

    @Override
    public void reset() {
        for (ServerComputer computer : this.getComputers()) {
            computer.unload();
        }

        super.reset();
    }
}
