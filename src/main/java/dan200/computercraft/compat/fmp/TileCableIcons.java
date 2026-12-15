package dan200.computercraft.compat.fmp;

import net.minecraft.util.IIcon;

import dan200.computercraft.shared.peripheral.modem.TileCable;

/** Thin accessors over the icon tables {@link TileCable} exposes for its renderer. */
final class TileCableIcons {

    private TileCableIcons() {}

    static IIcon cableIcon(int side) {
        return TileCable.getCableItemTexture(side);
    }

    static IIcon cableSideIcon() {
        return TileCable.getCableItemTexture(0);
    }

    static IIcon cableCoreIcon() {
        return TileCable.getCableItemTexture(2);
    }

    static IIcon modemFace(int anim) {
        return TileCable.getModemFaceTexture(anim);
    }

    static IIcon modemSide(int anim) {
        return TileCable.getModemSideTexture(anim);
    }
}
