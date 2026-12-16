public final class Idle extends UserProcess {
    public Idle(Kernel kernel) { super(kernel, "Idle"); }
    @Override protected void main() throws InterruptedException {
        while (true) { cooperate(); Thread.sleep(1); }
    }
}
