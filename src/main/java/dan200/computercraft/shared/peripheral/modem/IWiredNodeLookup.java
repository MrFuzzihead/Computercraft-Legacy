package dan200.computercraft.shared.peripheral.modem;

import java.util.List;

import net.minecraft.world.IBlockAccess;

/**
 * Optional resolver for wired nodes that do not live on a normal {@code CC-Cable} or {@code CC-WiredModemFull} block.
 *
 * <p>
 * This is the seam for the optional ForgeMultipart compatibility module: a lookup can read parts from a multipart tile
 * and return their {@link IWiredNode} adapters. It is registered through
 * {@link WiredNodes#registerLookup(IWiredNodeLookup)}. When no lookup is registered, block behavior is unchanged.
 * </p>
 *
 * <p>
 * The lookup is also called for {@code BlockCable.isCable} during client rendering and bounds calculation, so it must
 * only read already-loaded tile/part state: no world mutation, no chunk loading, and no disk access.
 * </p>
 */
public interface IWiredNodeLookup {

    /**
     * Returns the non-block nodes at a world position, or an empty list when there are none.
     *
     * @param world the block access being queried
     * @param x     block x coordinate
     * @param y     block y coordinate
     * @param z     block z coordinate
     * @return nodes at the position; may be empty, but should not be {@code null}
     */
    List<IWiredNode> getNodes(IBlockAccess world, int x, int y, int z);
}
