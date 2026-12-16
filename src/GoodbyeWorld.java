public final class GoodbyeWorld extends UserProcess {
    private final int console;
    public GoodbyeWorld(Kernel kernel, int console) { super(kernel, "GoodbyeWorld"); this.console = console; }
    @Override protected void main() throws InterruptedException {
        for (int i = 1; i <= 5; i++) {
            cooperate();
            sendMessage(new Message(console, Console.PRINT, "Goodbye World " + i));
        }
        exit();
    }
}
