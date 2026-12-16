public final class Console extends UserProcess {
    public static final int PRINT = 100;
    public Console(Kernel kernel) { super(kernel, "Console"); }
    @Override protected void main() throws InterruptedException {
        while (true) {
            cooperate();
            Message message = getMessage();
            if (message.type == PRINT) {
                System.out.println(message.data);
                synchronized (kernel.lock) { kernel.printed++; kernel.lock.notifyAll(); }
            }
        }
    }
}
