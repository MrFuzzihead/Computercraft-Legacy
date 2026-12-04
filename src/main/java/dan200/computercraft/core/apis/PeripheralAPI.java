package dan200.computercraft.core.apis;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.filesystem.IMount;
import dan200.computercraft.api.filesystem.IWritableMount;
import dan200.computercraft.api.lua.ArgumentDelegator;
import dan200.computercraft.api.lua.IArguments;
import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.lua.ILuaObjectWithArguments;
import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.NotAttachedException;
import dan200.computercraft.api.peripheral.PeripheralTypes;
import dan200.computercraft.core.computer.Computer;
import dan200.computercraft.core.computer.ComputerThread;
import dan200.computercraft.core.computer.ITask;
import dan200.computercraft.core.filesystem.FileSystem;
import dan200.computercraft.core.filesystem.FileSystemException;

public class PeripheralAPI implements ILuaAPI, IAPIEnvironment.IPeripheralChangeListener, ILuaObjectWithArguments {

    private IAPIEnvironment m_environment;
    private FileSystem m_fileSystem;

    /**
     * The peripheral each side <em>should</em> have, as last reported by
     * {@link #onPeripheralChanged(int, IPeripheral)}. This is what {@code peripheral.isPresent}, {@code getType} and
     * {@code getMethods} answer from, so a lookup reflects the last reported change even before the attach task has
     * run.
     */
    private PeripheralAPI.PeripheralWrapper[] m_peripherals;

    /**
     * The wrapper actually attached to each side, or {@code null}.
     *
     * <p>
     * Kept separately from {@link #m_peripherals} so reconciliation can tell "the side has a new peripheral" from
     * "the side has a peripheral and it is attached". A replaced wrapper must be detached before its successor is
     * attached, and a dropped or superseded sync must be able to see that it still has work to do.
     * </p>
     */
    private PeripheralAPI.PeripheralWrapper[] m_attached;

    /**
     * Whether a reconciliation task is already queued for this computer.
     *
     * <p>
     * One flag, not one task per side: peripheral churn can produce a dozen changes in a tick (a turtle moving, a
     * modem network re-scanning, an add-on re-decorating a tile) and every one of them used to queue two tasks on a
     * shared queue. Those tasks are all "make the sides match the latest state", so they collapse into one.
     * </p>
     */
    private boolean m_syncQueued;

    private volatile boolean m_running;

    public PeripheralAPI(IAPIEnvironment _environment) {
        this.m_environment = _environment;
        this.m_environment.setPeripheralChangeListener(this);
        this.m_peripherals = new PeripheralAPI.PeripheralWrapper[6];
        this.m_attached = new PeripheralAPI.PeripheralWrapper[6];

        for (int i = 0; i < 6; i++) {
            this.m_peripherals[i] = null;
            this.m_attached[i] = null;
        }

        this.m_running = false;
    }

    @Override
    public void onPeripheralChanged(int side, IPeripheral newPeripheral) {
        synchronized (this.m_peripherals) {
            boolean hadPeripheral = this.m_peripherals[side] != null;
            if (hadPeripheral) {
                // The event is queued here, on the thread that saw the change, rather than from the task: the program
                // must observe peripheral_detach in the same order the world changed, even if the attach work is
                // still queued.
                this.m_environment.queueEvent("peripheral_detach", new Object[] { Computer.s_sideNames[side] });
            }

            this.m_peripherals[side] = newPeripheral != null
                ? new PeripheralAPI.PeripheralWrapper(newPeripheral, Computer.s_sideNames[side])
                : null;

            if (this.m_peripherals[side] != null) {
                this.m_environment.queueEvent("peripheral", new Object[] { Computer.s_sideNames[side] });
            }
        }

        this.queueSync();
    }

    /**
     * Queues at most one reconciliation task for this computer, keyed to this computer's own task lane.
     *
     * <p>
     * The lane key is the whole point. {@code queueTask(task, null)} put every computer's peripheral churn in the
     * shared default lane, which a single worker drains: one slow {@code attach} (a modem re-scanning its network, an
     * add-on peripheral touching a machine) then blocked peripheral work for every computer on the server, and 256
     * queued changes meant the rest were dropped &mdash; leaving computers that never saw a peripheral that is
     * physically there. With the computer as the key, churn for one computer can only delay that computer, which is
     * also the only computer the work is about.
     * </p>
     *
     * <p>
     * If the lane is full the task is dropped (and logged) by {@link ComputerThread}. The flag is cleared so the next
     * change can try again, and {@link #startup()} reconciles unconditionally, so a dropped sync cannot strand a
     * peripheral permanently.
     * </p>
     */
    private void queueSync() {
        final Computer owner = this.m_environment.getComputer();
        synchronized (this.m_peripherals) {
            if (this.m_syncQueued) {
                return;
            }
            this.m_syncQueued = true;
        }

        boolean queued = ComputerThread.queueTask(new ITask() {

            @Override
            public Computer getOwner() {
                return owner;
            }

            @Override
            public void execute() {
                synchronized (PeripheralAPI.this.m_peripherals) {
                    PeripheralAPI.this.m_syncQueued = false;
                    PeripheralAPI.this.syncSides();
                }
            }
        }, owner);

        if (!queued) {
            synchronized (this.m_peripherals) {
                this.m_syncQueued = false;
            }
        }
    }

    /**
     * Brings every side to the state {@link #m_peripherals} describes: detach a replaced or removed wrapper, attach a
     * new one when the computer is running. Called with {@code m_peripherals} held.
     *
     * <p>
     * Idempotent by construction, so a coalesced task, a retry after a dropped task and the unconditional sync in
     * {@link #startup()} can all run in any order and still converge.
     * </p>
     */
    private void syncSides() {
        for (int side = 0; side < 6; side++) {
            PeripheralWrapper desired = this.m_peripherals[side];
            PeripheralWrapper attached = this.m_attached[side];

            if (attached != null && attached != desired) {
                // The wrapper this side is attached to was replaced or cleared before it could be detached. The old
                // code detached by capturing the wrapper at enqueue time, so a superseded detach could run after the
                // replacement had already been attached and tear the wrong one down.
                if (attached.isAttached()) {
                    attached.detach();
                }
                this.m_attached[side] = null;
                attached = null;
            }

            if (!this.m_running || desired == null) {
                continue;
            }

            if (!desired.isAttached()) {
                desired.attach();
            }

            this.m_attached[side] = desired;
        }
    }

    @Override
    public String[] getNames() {
        return new String[] { "peripheral" };
    }

    @Override
    public void startup() {
        synchronized (this.m_peripherals) {
            this.m_fileSystem = this.m_environment.getFileSystem();
            this.m_running = true;
            this.syncSides();
        }
    }

    @Override
    public void advance(double _dt) {}

    @Override
    public void shutdown() {
        synchronized (this.m_peripherals) {
            this.m_running = false;

            for (int i = 0; i < 6; i++) {
                PeripheralAPI.PeripheralWrapper wrapper = this.m_attached[i];
                if (wrapper != null) {
                    if (wrapper.isAttached()) {
                        wrapper.detach();
                    }
                    this.m_attached[i] = null;
                }
            }

            this.m_fileSystem = null;
        }
    }

    @Override
    public String[] getMethodNames() {
        return new String[] { "isPresent", "getType", "getMethods", "call" };
    }

    @Override
    public Object[] callMethod(ILuaContext context, int method, Object[] args)
        throws LuaException, InterruptedException {
        switch (method) {
            case 0:
                boolean present = false;
                int side = this.parseSide(args);
                if (side >= 0) {
                    synchronized (this.m_peripherals) {
                        PeripheralAPI.PeripheralWrapper p = this.m_peripherals[side];
                        if (p != null) {
                            present = true;
                        }
                    }
                }

                return new Object[] { present };
            case 1:
                int sidex = this.parseSide(args);
                if (sidex >= 0) {
                    synchronized (this.m_peripherals) {
                        PeripheralAPI.PeripheralWrapper p = this.m_peripherals[sidex];
                        if (p != null) {
                            // Every type, primary first: IMultiTypePeripheral and getAdditionalTypes (the CC: Tweaked
                            // shape) are both honoured, de-duplicated.
                            String[] types = PeripheralTypes.typesOf(p.getPeripheral());
                            if (types.length == 0) {
                                return new Object[] { p.getType() };
                            }
                            Object[] result = new Object[types.length];
                            System.arraycopy(types, 0, result, 0, types.length);
                            return result;
                        }
                    }
                }

                return null;
            case 2:
                String[] methods = null;
                int side2 = this.parseSide(args);
                if (side2 >= 0) {
                    synchronized (this.m_peripherals) {
                        PeripheralAPI.PeripheralWrapper p = this.m_peripherals[side2];
                        if (p != null) {
                            methods = p.getMethods();
                        }
                    }
                }

                if (methods == null) {
                    return null;
                }

                Map<Object, Object> table = new HashMap<>();

                for (int i = 0; i < methods.length; i++) {
                    table.put(i + 1, methods[i]);
                }

                return new Object[] { table };
            case 3:
                if (args.length >= 2 && args[1] != null && args[1] instanceof String) {
                    String methodName = (String) args[1];
                    Object[] methodArgs = this.trimArray(args, 2);
                    int side3 = this.parseSide(args);
                    if (side3 >= 0) {
                        PeripheralAPI.PeripheralWrapper p = null;
                        synchronized (this.m_peripherals) {
                            p = this.m_peripherals[side3];
                        }

                        if (p != null) {
                            return p.call(context, methodName, methodArgs);
                        }
                    }

                    throw new LuaException("No peripheral attached");
                }

                throw new LuaException("Expected string, string");
            default:
                return null;
        }
    }

    public Object[] callMethod(ILuaContext context, int method, IArguments args)
        throws LuaException, InterruptedException {
        if (method == 3) {
            if (args.size() >= 2 && args.getArgument(1) != null && args.getArgument(1) instanceof String) {
                String methodName = args.getString(1);
                int side = parseSide(args);
                if (side >= 0) {
                    PeripheralWrapper p;
                    synchronized (m_peripherals) {
                        p = m_peripherals[side];
                    }
                    if (p != null) {
                        Object r = p.call(context, methodName, args.subArgs(2));
                        return r instanceof Object[] ? (Object[]) r : new Object[] { r };
                    }
                }
                throw new LuaException("No peripheral attached");
            }
            throw new LuaException("Expected string, string");
        }
        // Fallback to original argument handling
        return callMethod(context, method, args.asArguments());
    }

    private Object[] trimArray(Object[] array, int skip) {
        return Arrays.copyOfRange(array, skip, array.length);
    }

    private int parseSide(Object[] args) throws LuaException {
        if (args.length >= 1 && args[0] != null && args[0] instanceof String) {
            String side = (String) args[0];

            for (int n = 0; n < Computer.s_sideNames.length; n++) {
                if (side.equals(Computer.s_sideNames[n])) {
                    return n;
                }
            }

            return -1;
        } else {
            throw new LuaException("Expected string");
        }
    }

    private int parseSide(IArguments arguments) throws LuaException {
        String side = arguments.getString(0);
        for (int n = 0; n < Computer.s_sideNames.length; n++) {
            if (side.equals(Computer.s_sideNames[n])) return n;
        }
        return -1;
    }

    private String findFreeLocation(String desiredLoc) {
        try {
            synchronized (this.m_fileSystem) {
                return !this.m_fileSystem.exists(desiredLoc) ? desiredLoc : null;
            }
        } catch (FileSystemException e) {
            ComputerCraft.logger.warn("ComputerCraft: failed to check peripheral mount location " + desiredLoc, e);
            return null;
        }
    }

    private class PeripheralWrapper implements IComputerAccess {

        private final String m_side;
        private final IPeripheral m_peripheral;
        private String m_type;
        private String[] m_methods;
        private Map<String, Integer> m_methodMap;
        private boolean m_attached;
        private Set<String> m_mounts;

        public PeripheralWrapper(IPeripheral peripheral, String side) {
            this.m_side = side;
            this.m_peripheral = peripheral;
            this.m_attached = false;
            this.m_type = peripheral.getType();
            this.m_methods = peripheral.getMethodNames();

            if (this.m_type == null) {
                throw new IllegalArgumentException("Peripheral type must not be null");
            }
            if (this.m_methods == null) {
                throw new IllegalArgumentException("Peripheral method names must not be null");
            }

            this.m_methodMap = new HashMap<>();

            for (int i = 0; i < this.m_methods.length; i++) {
                if (this.m_methods[i] != null) {
                    this.m_methodMap.put(this.m_methods[i], i);
                }
            }

            this.m_mounts = new HashSet<>();
        }

        public IPeripheral getPeripheral() {
            return this.m_peripheral;
        }

        public String getType() {
            return this.m_type;
        }

        public String[] getMethods() {
            return this.m_methods;
        }

        public synchronized boolean isAttached() {
            return this.m_attached;
        }

        public synchronized void attach() {
            this.m_attached = true;
            this.m_peripheral.attach(this);
        }

        public synchronized void detach() {
            this.m_peripheral.detach(this);
            this.m_attached = false;
            Iterator<String> it = this.m_mounts.iterator();

            while (it.hasNext()) {
                PeripheralAPI.this.m_fileSystem.unmount(it.next());
            }

            this.m_mounts.clear();
        }

        public Object[] call(ILuaContext context, String methodName, Object[] arguments)
            throws LuaException, InterruptedException {
            int method = -1;
            synchronized (this) {
                if (this.m_methodMap.containsKey(methodName)) {
                    method = this.m_methodMap.get(methodName);
                }
            }

            if (method >= 0) {
                return this.m_peripheral.callMethod(this, context, method, arguments);
            } else {
                throw new LuaException("No such method " + methodName);
            }
        }

        public Object call(ILuaContext context, String methodName, IArguments arguments)
            throws LuaException, InterruptedException {
            int method = -1;
            synchronized (this) {
                if (this.m_methodMap.containsKey(methodName)) {
                    method = this.m_methodMap.get(methodName);
                }
            }
            if (method >= 0) {
                return ArgumentDelegator.delegatePeripheral(m_peripheral, this, context, method, arguments);
            }
            throw new LuaException("No such method " + methodName);
        }

        @Override
        public String mount(String desiredLoc, IMount mount) {
            return this.mount(desiredLoc, mount, this.m_side);
        }

        @Override
        public synchronized String mount(String desiredLoc, IMount mount, String driveName) {
            if (!this.m_attached) {
                throw new NotAttachedException();
            } else {
                String location = null;
                synchronized (PeripheralAPI.this.m_fileSystem) {
                    location = PeripheralAPI.this.findFreeLocation(desiredLoc);
                    if (location != null) {
                        try {
                            PeripheralAPI.this.m_fileSystem.mount(driveName, location, mount);
                        } catch (FileSystemException e) {
                            ComputerCraft.logger.warn(
                                "ComputerCraft: failed to mount peripheral " + this.m_side + " at " + location,
                                e);
                            return null;
                        }
                    }
                }

                if (location != null) {
                    this.m_mounts.add(location);
                }

                return location;
            }
        }

        @Override
        public String mountWritable(String desiredLoc, IWritableMount mount) {
            return this.mountWritable(desiredLoc, mount, this.m_side);
        }

        @Override
        public synchronized String mountWritable(String desiredLoc, IWritableMount mount, String driveName) {
            if (!this.m_attached) {
                throw new NotAttachedException();
            } else {
                String location = null;
                synchronized (PeripheralAPI.this.m_fileSystem) {
                    location = PeripheralAPI.this.findFreeLocation(desiredLoc);
                    if (location != null) {
                        try {
                            PeripheralAPI.this.m_fileSystem.mountWritable(driveName, location, mount);
                        } catch (FileSystemException e) {
                            ComputerCraft.logger.warn(
                                "ComputerCraft: failed to mount writable peripheral " + this.m_side + " at " + location,
                                e);
                            return null;
                        }
                    }
                }

                if (location != null) {
                    this.m_mounts.add(location);
                }

                return location;
            }
        }

        @Override
        public synchronized void unmount(String location) {
            if (!this.m_attached) {
                throw new NotAttachedException();
            } else {
                if (location != null) {
                    if (!this.m_mounts.contains(location)) {
                        throw new RuntimeException("You didn't mount this location");
                    }

                    PeripheralAPI.this.m_fileSystem.unmount(location);
                    this.m_mounts.remove(location);
                }
            }
        }

        @Override
        public synchronized int getID() {
            if (!this.m_attached) {
                throw new NotAttachedException();
            } else {
                return PeripheralAPI.this.m_environment.getComputerID();
            }
        }

        @Override
        public synchronized void queueEvent(String event, Object[] arguments) {
            if (!this.m_attached) {
                throw new NotAttachedException();
            } else {
                PeripheralAPI.this.m_environment.queueEvent(event, arguments);
            }
        }

        @Override
        public synchronized String getAttachmentName() {
            if (!this.m_attached) {
                throw new NotAttachedException();
            } else {
                return this.m_side;
            }
        }

        @Override
        public Map<String, IPeripheral> getAvailablePeripherals() {
            synchronized (PeripheralAPI.this.m_peripherals) {
                Map<String, IPeripheral> result = new HashMap<>();
                for (int i = 0; i < PeripheralAPI.this.m_peripherals.length; i++) {
                    PeripheralWrapper wrapper = PeripheralAPI.this.m_peripherals[i];
                    if (wrapper != null && wrapper.isAttached()) {
                        result.put(Computer.s_sideNames[i], wrapper.getPeripheral());
                    }
                }
                return Collections.unmodifiableMap(result);
            }
        }

        @Override
        public IPeripheral getAvailablePeripheral(String name) {
            synchronized (PeripheralAPI.this.m_peripherals) {
                for (PeripheralWrapper wrapper : PeripheralAPI.this.m_peripherals) {
                    if (wrapper != null && name.equals(wrapper.m_side)) {
                        return wrapper.m_peripheral;
                    }
                }
            }
            return null;
        }
    }
}
