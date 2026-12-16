import java.util.concurrent.Semaphore;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** A single semaphore gates startup and every subsequent scheduling decision. */
public abstract class UserProcess extends Process {
    final Semaphore scheduled = new Semaphore(0);
    Message forKernel; // Emergency slot: reschedule ONLY, outside the bounded outbox.
    private volatile boolean timeIsUp;
    private ScheduledFuture<?> timer;
    private long generation;
    private boolean exited;
    private long memoryRequestId = Long.MIN_VALUE;
    private final java.util.ArrayDeque<Message> deferredMessages = new java.util.ArrayDeque<>();

    protected UserProcess(Kernel kernel, String name) {
        super(kernel, -1, kernel.queueCapacity, name);
    }
    protected abstract void main() throws InterruptedException;

    @Override public final void run() {
        try {
            awaitTurn();
            main();
            if (!exited && kernel.running) exit(); // Also handle a normal return safely.
        } catch (EndOfProcess expected) {
            // exit() never returns to user code.
        } catch (InterruptedException interrupted) {
            if (kernel.running) kernel.fail(interrupted);
            Thread.currentThread().interrupt();
        } catch (Throwable failure) {
            kernel.fail(failure);
        } finally {
            synchronized (kernel.lock) { cancelTimer(); }
        }
    }

    private void awaitTurn() throws InterruptedException {
        scheduled.acquire();
        synchronized (kernel.lock) {
            if (!kernel.running) throw new InterruptedException("System stopped");
            timeIsUp = false;
            final long thisTurn = ++generation;
            timer = kernel.clock.schedule(() -> {
                synchronized (kernel.lock) {
                    if (thisTurn == generation) timeIsUp = true;
                }
            }, kernel.quantumMillis, TimeUnit.MILLISECONDS);
        }
    }
    private void cancelTimer() {
        ++generation; // An already executing old callback cannot expire a new quantum.
        if (timer != null) timer.cancel(false);
        timer = null;
    }
    private void requestReschedule(ProcessState reason) {
        if (forKernel != null) throw new IllegalStateException("Pending reschedule");
        cancelTimer();
        forKernel = new Message(0, KernelMessageTypes.reschedule.ordinal(), reason).from(pid);
        kernel.lock.notifyAll();
    }
    public final void cooperate() throws InterruptedException {
        synchronized (kernel.lock) {
            if (!timeIsUp) return;
            requestReschedule(ProcessState.QUANTUM_EXPIRED);
        }
        awaitTurn();
    }
    public final void sendMessage(Message message) throws InterruptedException {
        for (;;) {
            synchronized (kernel.lock) {
                if (outbox.offer(message.from(pid))) { kernel.lock.notifyAll(); return; }
                requestReschedule(ProcessState.OUTBOX_FULL);
            }
            awaitTurn(); // Retry: a wakeup is permission to run, not a reserved slot.
        }
    }
    public final Message getMessage() throws InterruptedException {
        if (!deferredMessages.isEmpty()) return deferredMessages.removeFirst();
        return receiveMessage();
    }
    private Message receiveMessage() throws InterruptedException {
        for (;;) {
            synchronized (kernel.lock) {
                Message message = inbox.poll();
                if (message != null) { kernel.lock.notifyAll(); return message; }
                requestReschedule(ProcessState.INBOX_EMPTY);
            }
            awaitTurn();
        }
    }
    public final MemoryResult allocate(int pages) throws InterruptedException {
        return memoryCall(KernelMessageTypes.allocate, pages);
    }
    public final MemoryResult free(int base) throws InterruptedException {
        return memoryCall(KernelMessageTypes.free, base);
    }
    private MemoryResult memoryCall(KernelMessageTypes type, int value) throws InterruptedException {
        long id = memoryRequestId++;
        sendMessage(new Message(0, type.ordinal(), value, id));
        for (;;) {
            Message reply = receiveMessage();
            if (reply.sender == 0 && reply.type == type.ordinal() && reply.requestId == id)
                return (MemoryResult) reply.data;
            deferredMessages.addLast(reply); // Preserve unrelated application messages, in order.
        }
    }
    public final int load(int address) throws InterruptedException {
        try {
            synchronized (kernel.lock) { return Hardware.getInstance().load(address); }
        } catch (MemoryAccessViolation violation) { memoryFault(violation); return 0; }
    }
    public final void store(int address, int value) throws InterruptedException {
        try {
            synchronized (kernel.lock) { Hardware.getInstance().store(address, value); }
        } catch (MemoryAccessViolation violation) { memoryFault(violation); }
    }
    private void memoryFault(MemoryAccessViolation violation) throws InterruptedException {
        System.out.println("Process " + pid + " terminated: " + violation.getMessage());
        exit(); // Kernel exit handler releases every allocation; user code cannot resume.
    }
    public final void exit() throws InterruptedException {
        // Drain earlier sends while still cooperating. Otherwise an exit queued
        // behind a message for a full inbox could strand the current process.
        for (;;) {
            synchronized (kernel.lock) { if (outbox.isEmpty()) break; }
            cooperate();
            Thread.sleep(1);
        }
        sendMessage(new Message(0, KernelMessageTypes.exit.ordinal(), null));
        synchronized (kernel.lock) { exited = true; cancelTimer(); }
        throw new EndOfProcess();
    }
    private static final class EndOfProcess extends RuntimeException {
        private static final long serialVersionUID = 1L;
        EndOfProcess() { super(null, null, false, false); }
    }
}
