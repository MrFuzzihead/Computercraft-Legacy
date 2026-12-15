package dan200.computercraft.compat.fmp;

import net.minecraft.nbt.NBTTagCompound;

import codechicken.lib.data.MCDataInput;
import codechicken.multipart.MultiPartRegistry;
import codechicken.multipart.TMultiPart;

/** Persistent part factory for the stable ComputerCraft multipart ids. */
final class FmpPartFactory implements MultiPartRegistry.IPartFactory2 {

    @Override
    public TMultiPart createPart(String name, NBTTagCompound nbt) {
        return createFresh(name);
    }

    @Override
    public TMultiPart createPart(String name, MCDataInput packet) {
        return createFresh(name);
    }

    @Override
    public TMultiPart createPartForClientPreview(String name, NBTTagCompound nbt) {
        return createFresh(name);
    }

    static TMultiPart createFresh(String name) {
        if (PartCable.TYPE.equals(name)) {
            return new PartCable();
        }
        if (PartModem.TYPE.equals(name)) {
            return new PartModem();
        }
        if (PartModemWithCableIntermediate.TYPE.equals(name)) {
            return new PartModemWithCableIntermediate();
        }
        return null;
    }
}
