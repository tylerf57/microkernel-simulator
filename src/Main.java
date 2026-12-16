import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class Main {
    public static void main(String[] args) throws Exception {
        if (args.length == 0 || (args.length == 1 && args[0].equals("--demo"))) {
            MemoryDemo.run(); return;
        }
        if (args.length == 1 && args[0].equals("--part3-demo")) args = new String[]{"--demo"};
        boolean demo = args.length == 1 && args[0].equals("--demo");
        if (args.length > 0 && !demo) throw new IllegalArgumentException("Usage: Main [--demo | --part3-demo]");
        Path directory = demo ? Files.createTempDirectory("microkernel-part3-") : Paths.get("data");
        Files.createDirectories(directory);
        Path image = directory.resolve("disk.img");
        Kernel kernel = new Kernel();
        Thread hook = new Thread(kernel::close, "Shutdown");
        Runtime.getRuntime().addShutdownHook(hook);
        try {
            kernel.boot(image, 16); // Init creates Disk, FileSystem, and the demonstration clients.
            long deadline = System.nanoTime() + 60_000_000_000L;
            synchronized (kernel.lock) {
                while (kernel.running && !(demo && kernel.part3DemoComplete())) {
                    if (demo && System.nanoTime() >= deadline) throw new IllegalStateException("Demo timed out");
                    kernel.lock.wait(100);
                }
            }
            if (kernel.failure != null) throw new AssertionError("Process failed", kernel.failure);
            if (demo) System.out.println("PART 3 DEMO PASSED: disk and all filesystem operations verified.");
        } finally {
            kernel.close();
            try { Runtime.getRuntime().removeShutdownHook(hook); }
            catch (IllegalStateException shuttingDown) { /* Ctrl+C already started shutdown. */ }
            if (demo) { Files.deleteIfExists(image); Files.deleteIfExists(directory); }
        }
    }
}
