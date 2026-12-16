import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** Dependency-free regression suite; failures throw AssertionError. */
public final class MicrokernelTests {
    private static int passed;
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    private static void test(String name, Runnable body) {
        body.run(); passed++; System.out.println("PASS " + name);
    }
    private static UserProcess dummy(Kernel k, int pid) {
        UserProcess p = new UserProcess(k, "Dummy") { protected void main() {} };
        p.pid = pid; k.pcbs.put(pid, new PCB(p)); return p;
    }
    private static void waitUntil(Kernel k, BooleanSupplier condition) {
        long end = System.nanoTime() + 10_000_000_000L;
        synchronized (k.lock) {
            while (!condition.getAsBoolean()) {
                if (k.failure != null) throw new AssertionError("Background failure", k.failure);
                check(System.nanoTime() < end, "Timed out; current PID=" + k.currentPid);
                try { k.lock.wait(10); } catch (InterruptedException e) { throw new AssertionError(e); }
            }
            check(k.failure == null, "Unexpected failure: " + k.failure);
        }
    }
    private static Message reschedule(int pid, ProcessState state) {
        return new Message(0, KernelMessageTypes.reschedule.ordinal(), state).from(pid);
    }
    public static void main(String[] args) {
        test("bounded queue preserves FIFO and refuses overflow", () -> {
            MessageQueue q = new MessageQueue(1);
            Message m = new Message(2, 1, "first");
            check(q.offer(m) && !q.offer(new Message(2, 1, "second")), "Capacity");
            check(q.poll() == m && q.isEmpty(), "FIFO");
        });
        test("round robin wraps, skips blocked PCBs, and handles deleted PID", () -> {
            try (Kernel k = new Kernel()) { synchronized (k.lock) {
                dummy(k, 2); dummy(k, 90); dummy(k, 99);
                k.lastPid = 90; k.scheduleNext(); check(k.currentPid == 99, "After 90");
                k.handle(reschedule(99, ProcessState.QUANTUM_EXPIRED));
                check(k.currentPid == 2, "Wrap to 2");
                k.pcbs.get(90).state = ProcessState.INBOX_EMPTY;
                k.handle(new Message(0, KernelMessageTypes.exit.ordinal(), null).from(2));
                check(!k.pcbs.containsKey(2) && k.currentPid == 99, "Exit and skip blocked");
            } }
        });
        test("early delivery cannot lose an inbox wakeup", () -> {
            try (Kernel k = new Kernel()) { synchronized (k.lock) {
                UserProcess p = dummy(k, 1); k.currentPid = 1;
                k.pcbs.get(1).state = ProcessState.RUNNING;
                p.inbox.offer(new Message(1, 100, "arrived early"));
                k.handle(reschedule(1, ProcessState.INBOX_EMPTY));
                check(k.currentPid == 1 && k.pcbs.get(1).state == ProcessState.RUNNING, "Lost wakeup");
            } }
        });
        test("early drain cannot lose an outbox wakeup", () -> {
            try (Kernel k = new Kernel()) { synchronized (k.lock) {
                dummy(k, 1); k.currentPid = 1; k.pcbs.get(1).state = ProcessState.RUNNING;
                k.handle(reschedule(1, ProcessState.OUTBOX_FULL));
                check(k.currentPid == 1, "Lost outbox wakeup");
            } }
        });
        test("emergency reschedule bypasses full queues; exchange wakes both sides", () -> {
            try (Kernel k = new Kernel(100, 1)) { synchronized (k.lock) {
                UserProcess sender = dummy(k, 1), receiver = dummy(k, 2);
                sender.outbox.offer(new Message(2, 100, "waiting").from(1));
                receiver.inbox.offer(new Message(2, 100, "full"));
                sender.forKernel = reschedule(1, ProcessState.OUTBOX_FULL);
                k.pcbs.get(1).state = ProcessState.OUTBOX_FULL;
                check(k.exchange.transferOnce(), "Emergency not delivered");
                check(sender.forKernel == null && !k.inbox.isEmpty(), "Emergency slot");
                check(sender.outbox.isFull(), "Backpressure must preserve message");
                receiver.inbox.poll(); k.pcbs.get(2).state = ProcessState.INBOX_EMPTY;
                k.exchange.transferOnce();
                check(k.pcbs.get(1).state == ProcessState.RUNNABLE, "Sender wakeup");
                check(k.pcbs.get(2).state == ProcessState.RUNNABLE, "Receiver wakeup");
                check(receiver.inbox.poll().data.equals("waiting"), "Delivery");
                check(sender.scheduled.availablePermits() == 0, "Exchange must not release semaphore");
            } }
        });
        test("idle runs only when no ordinary process is runnable", () -> {
            try (Kernel k = new Kernel()) { synchronized (k.lock) {
                Idle idle = new Idle(k); idle.pid = 1; k.pcbs.put(1, new PCB(idle));
                dummy(k, 5); k.pcbs.get(5).state = ProcessState.INBOX_EMPTY;
                k.scheduleNext(); check(k.currentPid == 1, "Idle fallback");
                k.pcbs.get(5).state = ProcessState.RUNNABLE;
                k.handle(reschedule(1, ProcessState.QUANTUM_EXPIRED));
                check(k.currentPid == 5, "Ordinary process must precede idle");
            } }
        });
        test("real timer rotates CPU workers fairly; only one user executes", () -> {
            try (Kernel k = new Kernel(5, 2)) {
                List<Integer> order = new ArrayList<>();
                AtomicInteger active = new AtomicInteger(), maximum = new AtomicInteger();
                synchronized (k.lock) {
                    k.register(new Idle(k));
                    for (int worker = 0; worker < 3; worker++) k.register(new UserProcess(k, "Worker") {
                        protected void main() throws InterruptedException {
                            for (int round = 0; round < 4; round++) {
                                int count = active.incrementAndGet(); maximum.accumulateAndGet(count, Math::max);
                                synchronized (k.lock) { order.add(pid); }
                                Thread.sleep(20);
                                active.decrementAndGet();
                                // Poll until the actual timer expires; no synthetic reschedule.
                                long before;
                                synchronized (k.lock) { before = k.quantumYields; }
                                do { cooperate(); } while (yieldCount(k) == before);
                            }
                            exit();
                        }
                    });
                }
                k.startServices();
                waitUntil(k, () -> k.pcbs.size() == 2);
                check(maximum.get() == 1, "Concurrent user execution");
                check(order.equals(Arrays.asList(2,3,4,2,3,4,2,3,4,2,3,4)), "Unfair order: " + order);
                check(k.quantumYields >= 12, "Missing timer yields");
            }
        });
        test("capacity-one messaging delivers 300 messages in order and exits", () -> {
            try (Kernel k = new Kernel(2, 1)) {
                AtomicInteger received = new AtomicInteger();
                synchronized (k.lock) {
                    k.register(new Idle(k));
                    int destination = k.register(new UserProcess(k, "Receiver") {
                        protected void main() throws InterruptedException {
                            for (int i = 0; i < 300; i++) {
                                cooperate(); Message m = getMessage();
                                check(((Integer)m.data) == i, "Missing/reordered message " + i);
                                received.incrementAndGet();
                            }
                            // Normal return is also converted into an exit message.
                        }
                    });
                    k.register(new UserProcess(k, "Sender") {
                        protected void main() throws InterruptedException {
                            for (int i = 0; i < 300; i++) {
                                cooperate(); sendMessage(new Message(destination, 100, i));
                            }
                            exit();
                        }
                    });
                }
                k.startServices(); waitUntil(k, () -> k.pcbs.size() == 2);
                check(received.get() == 300, "Message count");
                check(k.inboxWaits > 0 && k.outboxWaits > 0, "Blocking paths were not exercised");
            }
        });
        test("Init creates programs and all greeting output is consumed", () -> {
            try (Kernel k = new Kernel(5, 1)) {
                k.boot(); waitUntil(k, k::demoComplete);
                check(k.pcbs.size() == 3, "Only Kernel, Idle and Console should remain");
            }
        });
        System.out.println("All " + passed + " tests passed.");
    }
    private static long yieldCount(Kernel k) { synchronized (k.lock) { return k.quantumYields; } }
}
