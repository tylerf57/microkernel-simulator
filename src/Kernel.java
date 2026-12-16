import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Function;

public final class Kernel extends Process implements AutoCloseable {
    final Object lock = new Object();
    final TreeMap<Integer, PCB> pcbs = new TreeMap<>();
    private final List<UserProcess> allProcesses = new ArrayList<>();
    final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor(r ->
        new Thread(r, "QuantumTimer"));
    final int queueCapacity;
    final long quantumMillis;
    volatile boolean running = true;
    volatile Throwable failure;
    final MessageExchange exchange;
    int currentPid = -1, lastPid = 0, nextPid = 1;
    long quantumYields, inboxWaits, outboxWaits, idleDispatches;
    int printed;
    boolean part3Complete;
    private final boolean[] usedPages = new boolean[Memory.NUMBER_OF_BLOCKS];

    public Kernel() { this(100, 4); }
    Kernel(long quantumMillis, int capacity) {
        super(null, 0, 0, "Kernel");
        if (quantumMillis <= 0 || capacity <= 0) throw new IllegalArgumentException();
        this.quantumMillis = quantumMillis; this.queueCapacity = capacity;
        pcbs.put(0, new PCB(this));
        pcbs.get(0).state = ProcessState.RUNNING; // Kernel is always runnable independently.
        exchange = new MessageExchange(this);
    }
    /** Startup installs only Idle and Init. Init requests all other user programs. */
    public void boot() {
        synchronized (lock) { register(new Idle(this)); register(new Init(this)); }
        startServices();
    }
    public void boot(java.nio.file.Path diskImage, int blocks) {
        synchronized (lock) { register(new Idle(this)); register(new Init(this, diskImage, blocks)); }
        startServices();
    }
    boolean part3DemoComplete() {
        synchronized (lock) {
            return part3Complete && printed == 10 && pcbs.values().stream().allMatch(p ->
                p.process == this || p.process instanceof Idle || p.process instanceof Console
                || p.process instanceof Disk || p.process instanceof FileSystem);
        }
    }
    void startServices() {
        start(); exchange.start();
        synchronized (lock) { scheduleNext(); }
    }
    int register(UserProcess process) {
        process.pid = nextPid++;
        pcbs.put(process.pid, new PCB(process)); allProcesses.add(process);
        process.start(); return process.pid;
    }
    @Override public void run() {
        try {
            while (running) {
                synchronized (lock) {
                    while (running && inbox.isEmpty()) lock.wait();
                    if (!running) break;
                    handle(inbox.poll());
                    lock.notifyAll();
                }
            }
        } catch (InterruptedException e) {
            if (running) fail(e);
            Thread.currentThread().interrupt();
        } catch (Throwable e) { fail(e); }
    }
    void handle(Message message) {
        KernelMessageTypes[] types = KernelMessageTypes.values();
        if (message.type < 0 || message.type >= types.length) return;
        PCB caller = pcbs.get(message.sender);
        if (caller == null) return;
        switch (types[message.type]) {
            case create:
                @SuppressWarnings("unchecked")
                Function<Kernel, UserProcess> factory = (Function<Kernel, UserProcess>) message.data;
                int child = register(factory.apply(this));
                // Service queues are unbounded so the kernel never blocks behind a user.
                outbox.offer(new Message(message.sender, KernelMessageTypes.create.ordinal(), child).from(0));
                break;
            case reschedule:
                if (message.sender != currentPid) throw new IllegalStateException("Non-running caller");
                ProcessState reason = (ProcessState) message.data;
                caller.state = reason;
                switch (reason) {
                    case QUANTUM_EXPIRED:
                        quantumYields++; caller.state = ProcessState.RUNNABLE; break;
                    case INBOX_EMPTY:
                        inboxWaits++;
                        if (!caller.process.inbox.isEmpty()) caller.state = ProcessState.RUNNABLE;
                        break;
                    case OUTBOX_FULL:
                        outboxWaits++;
                        if (!caller.process.outbox.isFull()) caller.state = ProcessState.RUNNABLE;
                        break;
                    default: throw new IllegalArgumentException("Invalid reschedule reason");
                }
                // Rechecking above handles delivery BEFORE this message was processed.
                currentPid = -1; scheduleNext(); break;
            case allocate:
            case free:
                MemoryResult result = !(message.data instanceof Integer)
                    ? MemoryResult.fail("Expected integer argument")
                    : types[message.type] == KernelMessageTypes.allocate
                        ? allocate(caller, (Integer) message.data) : free(caller, (Integer) message.data);
                outbox.offer(new Message(message.sender, message.type, result, message.requestId).from(0));
                break;
            case exit:
                if (message.sender != currentPid) throw new IllegalStateException("Non-running exit");
                releaseAll(caller);
                pcbs.remove(message.sender); currentPid = -1; scheduleNext(); break;
            default: throw new AssertionError();
        }
    }
    /** Scan after the previous PID, wrapping once. Idle is a fallback only. */
    void scheduleNext() {
        if (currentPid != -1 || !running) return;
        List<Map.Entry<Integer, PCB>> order = new ArrayList<>(pcbs.tailMap(lastPid, false).entrySet());
        order.addAll(pcbs.headMap(lastPid, true).entrySet());
        PCB idle = null;
        for (Map.Entry<Integer, PCB> entry : order) {
            if (entry.getKey() == 0) continue; // Never schedule the kernel as a user.
            PCB pcb = entry.getValue();
            if (pcb.state != ProcessState.RUNNABLE) continue;
            if (pcb.process instanceof Idle) { idle = pcb; continue; }
            dispatch(pcb); return;
        }
        if (idle != null) { idleDispatches++; dispatch(idle); }
    }
    private void dispatch(PCB pcb) {
        Hardware.getInstance().remap(pcb.mappings());
        pcb.state = ProcessState.RUNNING;
        currentPid = pcb.process.pid; lastPid = currentPid;
        ((UserProcess) pcb.process).scheduled.release();
    }
    /** Called with lock held by the kernel message handler. Reserve atomically. */
    MemoryResult allocate(PCB pcb, int count) {
        if (count <= 0 || count > usedPages.length) return MemoryResult.fail("Invalid page count");
        long end = pcb.nextVirtualAddress + (long) count * Memory.BLOCK_SIZE;
        if (end > (long)Integer.MAX_VALUE + 1) return MemoryResult.fail("Virtual address space exhausted");
        int[] pages = new int[count]; int found = 0;
        for (int i = 0; i < usedPages.length && found < count; i++) if (!usedPages[i]) pages[found++] = i;
        if (found != count) return MemoryResult.fail("Insufficient physical pages");
        int base = (int) pcb.nextVirtualAddress;
        for (int page : pages) usedPages[page] = true;
        pcb.allocations.add(new Allocation(base, pages)); pcb.nextVirtualAddress = end;
        refreshIfCurrent(pcb);
        return MemoryResult.ok(base);
    }
    MemoryResult free(PCB pcb, int base) {
        for (Allocation allocation : pcb.allocations) if (allocation.vAddress == base) {
            pcb.allocations.remove(allocation);
            refreshIfCurrent(pcb); // Flush dirty lines and invalidate translations before reusing pages.
            for (int page : allocation.pages()) usedPages[page] = false;
            return MemoryResult.ok(base);
        }
        return MemoryResult.fail("No allocation starts at " + base);
    }
    private void refreshIfCurrent(PCB pcb) {
        // A blocked caller is not the process currently represented by the hardware.
        if (pcb.process.pid == currentPid) Hardware.getInstance().remap(pcb.mappings());
    }
    private void releaseAll(PCB pcb) {
        if (pcb.process.pid == currentPid) Hardware.getInstance().remap(new Mapping[0]);
        for (Allocation a : pcb.allocations) for (int page : a.pages()) usedPages[page] = false;
        pcb.allocations.clear();
    }
    int usedPageCount() {
        synchronized (lock) { int count = 0; for (boolean used : usedPages) if (used) count++; return count; }
    }
    void fail(Throwable error) {
        failure = error;
        synchronized (lock) { running = false; lock.notifyAll(); }
    }
    boolean demoComplete() {
        synchronized (lock) {
            return printed == 10 && pcbs.values().stream().allMatch(p ->
                p.process == this || p.process instanceof Idle || p.process instanceof Console);
        }
    }
    @Override public void close() {
        List<UserProcess> users;
        synchronized (lock) {
            running = false; users = new ArrayList<>(allProcesses); lock.notifyAll();
        }
        users.forEach(p -> p.thread.interrupt());
        thread.interrupt(); exchange.thread.interrupt(); clock.shutdownNow();
        List<Thread> threads = new ArrayList<>();
        users.forEach(p -> threads.add(p.thread)); threads.add(thread); threads.add(exchange.thread);
        for (Thread t : threads) {
            if (t == Thread.currentThread()) continue;
            try { t.join(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        }
        synchronized (lock) {
            for (PCB pcb : pcbs.values()) releaseAll(pcb);
        }
    }
}
