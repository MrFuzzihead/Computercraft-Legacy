package dan200.computercraft.shared.peripheral.modem;

/**
 * A packet routed across a wired network node graph.
 *
 * <p>
 * Internal shared type: it exists so {@link IWiredNode} implementations (block cables and future multipart parts) can
 * exchange packets without depending on {@link TileCable.Packet}. The fields mirror the old packet shape exactly.
 * </p>
 */
public class WiredPacket {

    public int channel;
    public int replyChannel;
    public Object payload;
    public Object senderObject;
}
