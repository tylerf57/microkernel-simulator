import java.util.ArrayList;
import java.util.List;

/** Real cooperatively scheduled processes; every data access uses UserProcess. */
public final class MemoryDemo {
    public static final class Worker extends UserProcess {
        private final int seed;
        volatile boolean completed;
        Worker(Kernel kernel, int seed) { super(kernel, "MemoryWorker-" + seed); this.seed = seed; }
        @Override protected void main() throws InterruptedException {
            MemoryResult first = allocate(2), second = allocate(3);
            require(first.success && second.success, "Worker allocation failed");
            int[] bases = { first.address, second.address };
            int[] sizes = { 2 * Memory.BLOCK_SIZE, 3 * Memory.BLOCK_SIZE };
            for (int pass = 0; pass < 6; pass++) {
                for (int a = 0; a < bases.length; a++) for (int i = 0; i < sizes[a]; i++) {
                    store(bases[a] + i, seed * 1000000 + pass * 10000 + a * 6000 + i);
                    if ((i & 31) == 0) cooperate();
                }
                // Force time to expire at a safe point, then rotate among live peers.
                Thread.sleep(kernel.quantumMillis + 1); cooperate();
                for (int a = 0; a < bases.length; a++) for (int i = sizes[a] - 1; i >= 0; i--) {
                    require(load(bases[a] + i) == seed * 1000000 + pass * 10000 + a * 6000 + i,
                        "Read-back mismatch at " + (bases[a] + i));
                    if ((i & 31) == 0) cooperate();
                }
            }
            require(free(first.address).success, "Free failed");
            require(!free(first.address).success, "Double-free accepted");
            // Leave the second allocation for exit() to reclaim.
            completed = true;
            System.out.println("Worker " + seed + ": verified 61,440 memory operations; explicit free passed.");
        }
    }
    public static final class Faulting extends UserProcess {
        volatile boolean allocated, survived;
        Faulting(Kernel kernel) { super(kernel, "OutOfBounds"); }
        protected void main() throws InterruptedException {
            MemoryResult result = allocate(4);
            require(result.success, "Fault test allocation failed"); allocated = true;
            store(result.address + 4 * Memory.BLOCK_SIZE - 1, 123);
            store(result.address + 4 * Memory.BLOCK_SIZE, 456);
            survived = true;
        }
    }
    static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
    public static void run() throws Exception {
        try (Kernel kernel = new Kernel(2, 2)) {
            List<Worker> workers = new ArrayList<>();
            Faulting fault = new Faulting(kernel);
            synchronized (kernel.lock) {
                kernel.register(new Idle(kernel));
                for (int i = 1; i <= 4; i++) { Worker worker = new Worker(kernel, i); workers.add(worker); kernel.register(worker); }
                kernel.register(fault);
            }
            kernel.startServices();
            long deadline = System.nanoTime() + 30_000_000_000L;
            synchronized (kernel.lock) {
                while (kernel.pcbs.size() > 2 && kernel.failure == null) {
                    require(System.nanoTime() < deadline, "Memory demo timed out"); kernel.lock.wait(20);
                }
                if (kernel.failure != null) throw new AssertionError("Background process failed", kernel.failure);
                for (Worker worker : workers) require(worker.completed, "Worker did not finish");
                require(fault.allocated && !fault.survived, "Faulting process was not killed");
                require(!kernel.pcbs.containsKey(fault.pid), "Faulting PCB still present");
                require(kernel.usedPageCount() == 0, "Memory leaked after exits");
                require(kernel.quantumYields > 0, "No scheduling interleaving");
                System.out.println("All processes exited; allocated physical pages: " + kernel.usedPageCount());
                System.out.println("PART 4 DEMO PASSED: isolation, cache/TLB stress, fault termination, and reclamation.");
            }
        }
    }
    public static void main(String[] args) throws Exception { run(); }
}
