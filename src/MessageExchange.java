import java.util.ArrayList;
import java.util.List;

/** Routes messages without running user code or releasing user semaphores. */
public final class MessageExchange extends Process {
    MessageExchange(Kernel kernel) { super(kernel, -1, 0, "MessageExchange"); }
    @Override public void run() {
        try {
            while (kernel.running) {
                synchronized (kernel.lock) {
                    if (!transferOnce()) kernel.lock.wait();
                }
            }
        } catch (InterruptedException e) {
            if (kernel.running) kernel.fail(e);
            Thread.currentThread().interrupt();
        } catch (Throwable e) { kernel.fail(e); }
    }
    boolean transferOnce() {
        boolean progress = false;
        List<Process> sources = new ArrayList<>();
        for (PCB pcb : kernel.pcbs.values()) sources.add(pcb.process);
        for (Process source : sources) {
            if (source instanceof UserProcess) {
                UserProcess user = (UserProcess) source;
                if (user.forKernel != null) {
                    kernel.inbox.offer(user.forKernel); user.forKernel = null; progress = true;
                }
            }
            Message message = source.outbox.peek();
            if (message == null) continue;
            PCB targetPCB = kernel.pcbs.get(message.receiver);
            Process target = message.receiver == 0 ? kernel : targetPCB == null ? null : targetPCB.process;
            // A dead/unknown destination is discarded so it cannot wedge the sender.
            if (target == null || target.inbox.offer(message)) {
                source.outbox.poll(); progress = true;
                if (targetPCB != null && targetPCB.state == ProcessState.INBOX_EMPTY)
                    targetPCB.state = ProcessState.RUNNABLE;
                PCB sourcePCB = kernel.pcbs.get(source.pid);
                if (sourcePCB != null && sourcePCB.state == ProcessState.OUTBOX_FULL)
                    sourcePCB.state = ProcessState.RUNNABLE;
            }
        }
        if (progress) kernel.lock.notifyAll();
        return progress;
    }
}
