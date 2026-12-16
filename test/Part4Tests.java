import java.util.Arrays;

/** Independent checks of boundaries, policy, propagation, and real process behavior. */
public final class Part4Tests {
    private static int passed;
    interface Checked { void run() throws Exception; }
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    static void test(String name, Checked body) throws Exception {
        body.run(); passed++; System.out.println("PASS " + name);
    }
    static void invalid(Checked body) throws Exception {
        try { body.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected invalid argument");
    }
    static void fault(Checked body) throws Exception {
        try { body.run(); } catch (MemoryAccessViolation expected) { return; }
        throw new AssertionError("Expected memory access violation");
    }
    static UserProcess dummy(Kernel k, int pid) {
        UserProcess user = new UserProcess(k, "AllocationTest") { protected void main() {} };
        user.pid = pid; k.pcbs.put(pid, new PCB(user)); return user;
    }
    static void waitForUsers(Kernel k) throws InterruptedException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        synchronized (k.lock) {
            while (k.pcbs.size() > 2 && k.failure == null) {
                check(System.nanoTime() < deadline, "Process test timeout"); k.lock.wait(10);
            }
            if (k.failure != null) throw new AssertionError("Background failure", k.failure);
        }
    }
    public static void main(String[] args) throws Exception {
        test("memory transfers full lines, validates bounds, and copies arrays", () -> {
            Memory memory = new Memory(); int[] line = new int[MemoryConfig.CACHE_LINE_SIZE];
            Arrays.fill(line, 17); memory.storeLine(0, line); line[0] = 99;
            check(memory.loadLine(0)[0] == 17, "Input alias");
            int[] read = memory.loadLine(0); read[1] = 23;
            check(memory.loadLine(0)[1] == 17, "Output alias");
            int last = Memory.BLOCK_SIZE * Memory.NUMBER_OF_BLOCKS - line.length;
            memory.storeLine(last, line); check(memory.loadLine(last)[0] == 99, "Last line");
            invalid(() -> memory.loadLine(1)); invalid(() -> memory.loadLine(-8));
            invalid(() -> memory.loadLine(last + line.length)); invalid(() -> memory.storeLine(0, new int[1]));
        });
        test("L1 fully associative round robin ignores hits when choosing victims", () -> {
            Cache cache = new Cache(8, 8, new Memory()); int line = MemoryConfig.CACHE_LINE_SIZE;
            for (int i = 0; i < 8; i++) cache.load(i * line);
            cache.load(0); cache.load(8 * line);
            long misses = cache.misses; cache.load(line); check(cache.misses == misses, "Wrong first victim");
            cache.load(0); check(cache.misses == misses + 1, "Expected line zero eviction");
            cache.load(line); check(cache.misses == misses + 2, "Expected next round robin victim");
        });
        test("L2 has independent two-way round robin groups", () -> {
            Cache cache = new Cache(32, 2, new Memory()); int stride = 16 * MemoryConfig.CACHE_LINE_SIZE;
            cache.load(0); cache.load(stride); cache.load(MemoryConfig.CACHE_LINE_SIZE);
            cache.load(2 * stride); long misses = cache.misses;
            cache.load(stride); cache.load(MemoryConfig.CACHE_LINE_SIZE);
            check(cache.misses == misses, "Wrong set or victim");
            cache.load(0); check(cache.misses == misses + 1, "Set zero failed to evict");
        });
        test("L3 direct mapping replaces only the conflicting index", () -> {
            Cache cache = new Cache(64, 1, new Memory()); int line = MemoryConfig.CACHE_LINE_SIZE;
            cache.load(0); cache.load(line); cache.load(64 * line); long misses = cache.misses;
            cache.load(line); check(cache.misses == misses, "Other index evicted");
            cache.load(0); check(cache.misses == misses + 1, "Conflict did not evict");
        });
        test("dirty eviction and flush propagate through all three caches", () -> {
            Memory memory = new Memory();
            Cache l3 = new Cache(64, 1, memory), l2 = new Cache(32, 2, l3), l1 = new Cache(8, 8, l2);
            int stride = 64 * MemoryConfig.CACHE_LINE_SIZE;
            for (int i = 0; i < 20; i++) l1.store(i * stride, i + 73);
            check(memory.loadLine(0)[0] == 73, "Dirty evictions did not reach memory");
            for (int i = 19; i >= 0; i--) check(l1.load(i * stride) == i + 73, "Conflict lost data");
            l1.store(1, -19); l1.flushAndClear();
            for (int i = 0; i < 20; i++) check(memory.loadLine(i * stride)[0] == i + 73, "Flush lost data");
            check(memory.loadLine(0)[1] == -19, "Store damaged neighboring integer");
            long misses = l1.misses; l1.load(0); check(l1.misses == misses + 1, "Flush did not invalidate");
        });
        test("TLB translates offsets, replaces round robin, and remap invalidates", () -> {
            Hardware hw = Hardware.getInstance(); int page = Memory.BLOCK_SIZE;
            hw.remap(new Mapping[]{new Mapping(0, 7 * page), new Mapping(page, 3 * page), new Mapping(2 * page, 9 * page)});
            hw.store(0, 50); hw.store(page, 60); hw.load(0); hw.store(2 * page, 70);
            long misses = hw.tlbMisses; hw.load(page); check(hw.tlbMisses == misses, "TLB wrong victim");
            hw.load(0); check(hw.tlbMisses == misses + 1, "TLB should evict first entry");
            hw.store(page - 1, -67);
            hw.remap(new Mapping[]{new Mapping(0, 3 * page), new Mapping(page, 7 * page)});
            check(hw.load(0) == 60 && hw.load(page) == 50 && hw.load(2 * page - 1) == -67, "Remap/flush/offset error");
            fault(() -> hw.load(-1)); fault(() -> hw.load(2 * page)); fault(() -> hw.store(Integer.MAX_VALUE, 8));
            invalid(() -> hw.remap(new Mapping[]{new Mapping(1, 0)}));
            check(hw.load(0) == 60, "Invalid remap changed state");
            hw.remap(new Mapping[0]); fault(() -> hw.load(0));
        });
        test("allocations retain noncontiguous pages; failure is atomic; free is exact", () -> {
            try (Kernel k = new Kernel()) { synchronized (k.lock) {
                dummy(k, 1); dummy(k, 2); PCB a = k.pcbs.get(1), b = k.pcbs.get(2);
                k.currentPid = 1;
                check(k.allocate(a, 1).address == 0, "First virtual address");
                k.allocate(b, 1); int middle = k.allocate(a, 1).address;
                k.allocate(b, 1); k.free(a, middle);
                MemoryResult result = k.allocate(a, 3);
                check(result.success && result.address == 2 * Memory.BLOCK_SIZE, "Monotonic virtual allocation");
                check(Arrays.equals(a.allocations.get(1).pages(), new int[]{2,4,5}), "Noncontiguous allocation");
                Mapping[] map = a.mappings(); check(map.length == 4 && map[2].pAddress == 4 * Memory.BLOCK_SIZE, "Per-page mappings");
                int used = k.usedPageCount(); long next = a.nextVirtualAddress;
                check(!k.allocate(a, Memory.NUMBER_OF_BLOCKS).success && !k.allocate(a, 0).success
                    && !k.allocate(a, -1).success, "Invalid allocation accepted");
                check(k.usedPageCount() == used && a.nextVirtualAddress == next, "Failure modified state");
                check(!k.free(a, result.address + 1).success && !k.free(b, result.address).success, "Invalid/foreign free accepted");
                check(k.free(a, result.address).success && k.usedPageCount() == used - 3, "Whole allocation free");
                check(!k.free(a, result.address).success, "Double free");
                fault(() -> Hardware.getInstance().load(result.address));
                k.handle(new Message(0, KernelMessageTypes.exit.ordinal(), null).from(1));
                check(k.usedPageCount() == 2, "Exit freed wrong pages");
            } }
        });
        test("full memory is recoverable after exit and address overflow is rejected", () -> {
            try (Kernel k = new Kernel()) { synchronized (k.lock) {
                dummy(k, 1); dummy(k, 2); k.currentPid = 1;
                PCB a = k.pcbs.get(1), b = k.pcbs.get(2);
                check(k.allocate(a, Memory.NUMBER_OF_BLOCKS).success, "Full allocation failed");
                check(!k.allocate(b, 1).success, "Out of memory not reported");
                k.handle(new Message(0, KernelMessageTypes.exit.ordinal(), null).from(1));
                check(k.usedPageCount() == 0 && k.allocate(b, Memory.NUMBER_OF_BLOCKS).success, "Exit leak");
                k.free(b, 0); b.nextVirtualAddress = (long)Integer.MAX_VALUE + 1;
                check(!k.allocate(b, 1).success && k.usedPageCount() == 0, "Virtual overflow");
            } }
        });
        test("allocation replies handle exhaustion and preserve unrelated messages at capacity one", () -> {
            try (Kernel k = new Kernel(1, 1)) {
                UserProcess client = new UserProcess(k, "MemoryMessages") {
                    protected void main() throws InterruptedException {
                        sendMessage(new Message(0, KernelMessageTypes.allocate.ordinal(), "invalid", 123));
                        Message malformed = getMessage();
                        check(malformed.sender == 0 && malformed.requestId == 123
                            && !((MemoryResult)malformed.data).success, "Malformed payload reply");
                        MemoryResult all = allocate(Memory.NUMBER_OF_BLOCKS);
                        check(all.success, "Full allocation reply");
                        sendMessage(new Message(pid, 900, "application message"));
                        MemoryResult denied = allocate(1);
                        check(!denied.success && denied.error != null, "Missing failure message");
                        check(getMessage().data.equals("application message"), "Unrelated message lost");
                        check(!allocate(0).success && !allocate(-1).success, "Invalid count reply");
                        check(!free(1).success, "Interior free accepted");
                        check(free(all.address).success, "Full free reply");
                        check(allocate(Memory.NUMBER_OF_BLOCKS).success, "Pages not reusable");
                    }
                };
                synchronized (k.lock) { k.register(new Idle(k)); k.register(client); }
                k.startServices(); waitForUsers(k);
                check(k.usedPageCount() == 0, "Message-path exit leak");
            }
        });
        test("negative, upper-bound, and freed reads terminate only their callers", () -> {
            try (Kernel k = new Kernel(1, 1)) {
                synchronized (k.lock) {
                    k.register(new Idle(k));
                    for (int i = 0; i < 3; i++) {
                        final int mode = i;
                        k.register(new UserProcess(k, "FaultRead-" + i) {
                            protected void main() throws InterruptedException {
                                MemoryResult a = allocate(2);
                                check(a.success, "Fault setup allocation");
                                if (mode == 2) check(free(a.address).success, "Fault setup free");
                                load(mode == 0 ? -1 : mode == 1 ? a.address + 2 * Memory.BLOCK_SIZE : a.address);
                                throw new AssertionError("Fault returned to user code");
                            }
                        });
                    }
                }
                k.startServices(); waitForUsers(k);
                check(k.usedPageCount() == 0, "Faults leaked pages");
            }
        });
        test("four real workers plus an out-of-bounds process preserve isolation and free all pages", MemoryDemo::run);
        System.out.println("Part 4: " + passed + " tests passed.");
    }
}
