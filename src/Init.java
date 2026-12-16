import java.util.function.Function;

public final class Init extends UserProcess {
    private final java.nio.file.Path diskImage;
    private final int diskBlocks;
    public Init(Kernel kernel) { this(kernel, null, 0); }
    public Init(Kernel kernel, java.nio.file.Path image, int blocks) {
        super(kernel, "Init"); this.diskImage = image; this.diskBlocks = blocks;
    }
    private int create(Function<Kernel, UserProcess> factory) throws InterruptedException {
        cooperate();
        sendMessage(new Message(0, KernelMessageTypes.create.ordinal(), factory));
        Message reply = getMessage();
        if (reply.sender != 0 || reply.type != KernelMessageTypes.create.ordinal())
            throw new IllegalStateException("Unexpected create reply");
        return (Integer) reply.data;
    }
    @Override protected void main() throws InterruptedException {
        int console = create(Console::new);
        create(k -> new HelloWorld(k, console));
        create(k -> new GoodbyeWorld(k, console));
        if (diskImage != null) {
            int disk = create(k -> new Disk(k, diskImage, diskBlocks));
            int fs = create(FileSystem::new);
            create(k -> new DemoClient(k, disk, fs));
        }
        exit();
    }
}
