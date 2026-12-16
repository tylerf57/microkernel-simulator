/** Kernel and MessageExchange run independently; user programs extend UserProcess. */
public abstract class Process implements Runnable {
    final Kernel kernel;
    int pid;
    final MessageQueue inbox, outbox;
    final Thread thread;
    Process(Kernel kernel, int pid, int capacity, String name) {
        this.kernel = kernel; this.pid = pid;
        inbox = new MessageQueue(capacity); outbox = new MessageQueue(capacity);
        thread = new Thread(this, name);
    }
    public final int getPid() { return pid; }
    public final void start() { thread.start(); }
}
