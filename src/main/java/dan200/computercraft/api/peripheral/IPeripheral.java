package dan200.computercraft.api.peripheral;

import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.lua.LuaException;

public interface IPeripheral {

    String getType();

    /**
     * Extra types this peripheral answers to, beyond {@link #getType()}.
     *
     * <p>
     * Ported from CC: Tweaked 1.120.2, where {@code peripheral.find("chest")} style discovery uses it. The fork's own
     * {@link IMultiTypePeripheral} predates it and is still honoured; {@link PeripheralTypes} unions the two, so a
     * peripheral may implement either, both, or neither. Defaults to none, which is what every existing peripheral
     * does.
     * </p>
     *
     * @return additional type names; never null
     * @see PeripheralTypes#typesOf
     */
    default java.util.Set<String> getAdditionalTypes() {
        return java.util.Collections.emptySet();
    }

    String[] getMethodNames();

    /**
     * Invoke a method, allowing the call to suspend by returning a {@link MethodResult}.
     *
     * <p>
     * This is the form the Lua bridge actually calls. It exists because {@link #callMethod}'s
     * {@code Object[]} return cannot express a suspension -- a peripheral that has to wait for an
     * event cannot block the thread that would deliver it. See {@link MethodResult}.
     *
     * <p>
     * The default delegates to {@link #callMethod}, so existing implementations compile and behave
     * exactly as before. Override it to return a {@link MethodResult} directly.
     *
     * @return An {@code Object[]} of values, a {@link MethodResult} to suspend, or null for no
     *         values.
     */
    default Object callMethodResult(IComputerAccess computer, ILuaContext context, int method, Object[] args)
        throws LuaException, InterruptedException {
        return callMethod(computer, context, method, args);
    }

    Object[] callMethod(IComputerAccess var1, ILuaContext var2, int var3, Object[] var4)
        throws LuaException, InterruptedException;

    void attach(IComputerAccess var1);

    void detach(IComputerAccess var1);

    boolean equals(IPeripheral var1);
}
