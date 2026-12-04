package dan200.computercraft.api.peripheral;

import net.minecraft.world.World;

public interface IPeripheralProvider {

    /**
     * Resolves the peripheral attached to the given block, or {@code null} to decline it.
     *
     * <p>
     * Called on every neighbour change for every side of every computer, so keep it cheap, and cache anything
     * expensive per tile.
     * </p>
     *
     * <p>
     * <strong>This is not always called on the server thread.</strong> A wired modem resolving the peripheral attached
     * to it does so inside {@code IPeripheral.attach}/{@code detach}, which ComputerCraft runs on a Computer Worker
     * thread so that a slow peripheral cannot stall the server tick. A provider must therefore be safe to call from any
     * thread that can reach {@code ComputerCraft.getPeripheralAt}: read the tile at the given coordinates and answer
     * from it, but do not mutate the world, load chunks, or touch another tile's mutable state.
     * </p>
     *
     * @param world the world to look in
     * @param x     the block's x coordinate
     * @param y     the block's y coordinate
     * @param z     the block's z coordinate
     * @param side  the side of the block the peripheral is attached to
     * @return the peripheral, or {@code null} to let the next provider answer
     */
    IPeripheral getPeripheral(World world, int x, int y, int z, int side);
}
