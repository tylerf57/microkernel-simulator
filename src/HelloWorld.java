public final class HelloWorld extends UserProcess {
    private final int console;
    public HelloWorld(Kernel kernel, int console) { super(kernel, "HelloWorld"); this.console = console; }
    @Override protected void main() throws InterruptedException {
        for (int i = 1; i <= 5; i++) {
            cooperate();
            sendMessage(new Message(console, Console.PRINT, "Hello World " + i));
        }
        exit();
    }
}
