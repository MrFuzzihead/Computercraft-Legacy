package dan200.computercraft.core.lua.lib;

import dan200.computercraft.ComputerCraft;
import dan200.computercraft.api.lua.IExtendedLuaTask;
import dan200.computercraft.api.lua.ILuaEnvironment;
import dan200.computercraft.api.lua.ILuaTask;
import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.api.peripheral.IComputerAccess;

/**
 * Delaying version of {@link dan200.computercraft.core.computer.MainThread}.
 *
 * The implementation of this is a bit odd. It involves a linked list rather than
 * a normal ArrayList as we need to remove any item, whilst still allowing new tasks
 * to be added.
 *
 * <p>
 * {@link #update()} is pumped once per server tick from
 * {@code ComputerCraftProxyCommon} alongside {@code MainThread.executePendingTasks()}. Without that pump
 * nothing ever completes: {@link #addTask} enqueues, but only {@code update()} advances a delay and fires the
 * completion event, so every {@code ILuaEnvironment.issueTask}/{@code executeTask} wait hung forever. This was
 * recorded as an open follow-up in {@code docs/CODEBASE_ANALYSIS.md} (Q8) until the pump was restored.
 * </p>
 *
 * <p>
 * The list is touched from two threads: producers on Computer Worker threads ({@code addTask}/{@code cancel}) and
 * the server thread ({@link #update()}). All structural mutation is therefore done under {@link #lock}, and the task
 * body itself is executed outside it, because a task can queue an event onto a computer and must not hold the queue
 * lock while doing so.
 * </p>
 */
public class DelayedTasks {

    private static final int MAX_TASKS_TOTAL = 50000;
    private static final int MAX_TASKS_TICK = 1000;

    private static int taskCount = 0;
    private static LuaTask first;
    private static LuaTask last;

    private static final Object lock = new Object();
    private static long lastTask = 0;

    private DelayedTasks() {}

    public static long getNextId() {
        synchronized (lock) {
            return ++lastTask;
        }
    }

    private static boolean addTask(LuaTask task) {
        synchronized (lock) {
            if (taskCount < MAX_TASKS_TOTAL) {
                task.prev = last;
                if (last != null) {
                    last.next = task;
                }
                if (first == null) {
                    first = task;
                }
                last = task;
                taskCount++;
                return true;
            } else {
                return false;
            }
        }
    }

    public static boolean addTask(IComputerAccess access, ILuaTask task, int delay, long id) {
        if (access == null) throw new NullPointerException("access cannot be null");
        if (task == null) throw new NullPointerException("task cannot be null");
        if (delay < 0) throw new IllegalArgumentException("delay must be >= 0");

        return addTask(new LuaTask(access, task, delay, id));
    }

    public static void update() {
        int i = 0;
        LuaTask task;
        synchronized (lock) {
            task = first;
        }

        while (task != null && i < MAX_TASKS_TICK) {
            // Read the successor before running the task: completing it unlinks it, and a concurrent cancel may unlink
            // it (or its successor) from under us. The node itself stays valid, so the pointer is safe to follow.
            LuaTask next;
            boolean cancelled;
            synchronized (lock) {
                next = task.next;
                cancelled = !task.linked;
            }

            if (cancelled) {
                task = next;
                i++;
                continue;
            }

            // The task body is foreign code (an add-on's ILuaTask) and it queues its event onto a computer. Nothing
            // it does may escape into the server tick: an ILuaTask that throws, or a computer that detached while the
            // task was queued (IComputerAccess.queueEvent then throws NotAttachedException), must drop this task and
            // leave the rest of the queue running.
            boolean done;
            try {
                done = task.update();
            } catch (Throwable t) {
                ComputerCraft.logger.error("ComputerCraft: error running delayed task " + task.id, t);
                done = true;
            }

            if (done) {
                synchronized (lock) {
                    unlink(task);
                }
            }

            task = next;
            i++;
        }
    }

    /**
     * Removes a task from the list, keeping {@link #first}, {@link #last} and {@link #taskCount} consistent. Called
     * with {@link #lock} held.
     *
     * <p>
     * O(1) because the list is doubly linked. A single scan to find the predecessor would be O(n) per completion, and
     * with up to {@value #MAX_TASKS_TICK} completions per tick against a queue of up to {@value #MAX_TASKS_TOTAL}
     * entries that is tens of millions of pointer steps on the server thread.
     * </p>
     *
     * <p>
     * Idempotent, so the completer and {@link #cancel(long)} cannot double-count a task that finishes while it is
     * being cancelled.
     * </p>
     */
    private static void unlink(LuaTask task) {
        if (!task.linked) {
            return;
        }

        if (task.prev == null) {
            first = task.next;
        } else {
            task.prev.next = task.next;
        }

        if (task.next == null) {
            last = task.prev;
        } else {
            task.next.prev = task.prev;
        }

        task.prev = null;
        task.next = null;
        task.linked = false;
        taskCount--;
    }

    public static void reset() {
        synchronized (lock) {
            first = null;
            last = null;
            taskCount = 0;
            lastTask = 0;
        }
    }

    public static void cancel(long id) {
        synchronized (lock) {
            LuaTask task = first;
            while (task != null) {
                if (task.id == id) {
                    unlink(task);
                    return;
                }
                task = task.next;
            }
        }
    }

    private static final class LuaTask {

        LuaTask next;
        LuaTask prev;

        /** Whether this task is still in the list, so completion and cancellation cannot both unlink it. */
        boolean linked = true;

        private int remaining;

        private final IComputerAccess access;

        public final ILuaTask task;
        public final IExtendedLuaTask extendedTask;
        private final long id;

        private LuaTask(IComputerAccess access, ILuaTask task, int delay, long id) {
            this.id = id;
            this.access = access;

            this.task = task;
            this.extendedTask = task instanceof IExtendedLuaTask ? (IExtendedLuaTask) task : null;
            remaining = delay;
        }

        private void yieldSuccess(Object[] result) {
            if (result != null) {
                Object[] eventArguments = new Object[result.length + 2];
                eventArguments[0] = id;
                eventArguments[1] = true;

                System.arraycopy(result, 0, eventArguments, 2, result.length);
                access.queueEvent(ILuaEnvironment.EVENT_NAME, eventArguments);
            } else {
                access.queueEvent(ILuaEnvironment.EVENT_NAME, new Object[] { id, true });
            }
        }

        private void yieldFailure(String message) {
            // Was "task_complete" while every success path (and LuaEnvironment's wait) uses ILuaEnvironment.EVENT_NAME.
            // A task that failed therefore woke nobody: the waiting coroutine stayed parked on cctweaks_task.
            access.queueEvent(ILuaEnvironment.EVENT_NAME, new Object[] { id, false, message });
        }

        public boolean update() {
            if (remaining < 0) {
                ComputerCraft.logger.warn("Task has negative time remaining!");
                return true;
            }

            if (remaining == 0) {
                remaining--;

                try {
                    yieldSuccess(task.execute());
                } catch (LuaException e) {
                    yieldFailure(e.getMessage());
                } catch (Throwable e) {
                    ComputerCraft.logger.error("Error in task: ", e);
                    yieldFailure("Java Exception Thrown: " + e.toString());
                }

                return true;
            } else {
                remaining--;

                if (extendedTask != null) {
                    try {
                        extendedTask.update();
                    } catch (LuaException e) {
                        yieldFailure(e.getMessage());
                    } catch (Throwable e) {
                        ComputerCraft.logger.error("Error in task: ", e);
                        yieldFailure("Java Exception Thrown: " + e.toString());
                    }
                }
            }

            return false;
        }
    }
}
