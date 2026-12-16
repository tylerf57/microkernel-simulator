import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/** Executable walkthrough of the Part 3 requirements, using only service messages. */
public final class DemoClient extends ServiceClient {
    private final int disk, fs;
    public DemoClient(Kernel kernel, int disk, int fs) {
        super(kernel, "Part3Demo"); this.disk = disk; this.fs = fs;
    }
    @Override protected void main() throws InterruptedException {
        int blocks = diskSize(disk);
        System.out.println("PART 3: disk has " + blocks + " blocks of 4096 bytes.");
        for (int block : new int[] {0, 2, blocks - 1}) {
            byte[] bytes = pattern(block);
            writeBlock(disk, block, bytes);
            require(Arrays.equals(bytes, readBlock(disk, block)), "Block round trip");
            System.out.println("PASS disk write/read block " + block + ": all 4096 bytes match.");
        }
        long bad = request(disk, DiskMessageTypes.Read.code(), blocks);
        Message error = expect(disk, bad, DiskMessageTypes.Error.code());
        require(((ServiceError) error.data).code == ServiceError.Code.OUT_OF_RANGE, "Disk range error");
        System.out.println("PASS out-of-range disk read returns an error.");

        mutate(fs, FileSystemMessageTypes.AddDirectory, "/docs", null);
        mutate(fs, FileSystemMessageTypes.AddDirectory, "/archive", null);
        mutate(fs, FileSystemMessageTypes.AddFile, "/docs/note.txt", text("original contents"));
        printList("/docs before rewrite", list(fs, "/docs"));
        mutate(fs, FileSystemMessageTypes.SetDirectory, "/docs", null);
        require(Arrays.equals(readFile(fs, "./note.txt"), text("original contents")), "Relative read");
        mutate(fs, FileSystemMessageTypes.WriteFile, "note.txt", text("updated contents"));
        require(Arrays.equals(readFile(fs, "/docs/note.txt"), text("updated contents")), "Rewrite");
        System.out.println("PASS WriteFile then ReadFile: original contents -> updated contents.");

        Function<Kernel, UserProcess> factory = k -> new Peer(k, fs, getPid());
        sendMessage(new Message(0, KernelMessageTypes.create.ordinal(), factory));
        Message created = getMessage();
        require(created.sender == 0 && created.type == KernelMessageTypes.create.ordinal(), "Peer creation");
        int peer = (Integer) created.data;
        Message finished = getMessage();
        require(finished.sender == peer && finished.type == 900, "Peer finished");
        require(Arrays.equals(readFile(fs, "note.txt"), text("updated contents")), "Parent cwd isolation");
        System.out.println("PASS two clients keep independent current directories: /docs and /archive.");
        require(Arrays.equals(readFile(fs, "../archive/./note.txt"), text("peer contents")), "Dot/dot-dot traversal");
        System.out.println("PASS absolute paths, relative paths, . and .. resolve correctly.");
        printList("root before removal", list(fs, "/"));
        mutate(fs, FileSystemMessageTypes.RemoveFile, "/docs/note.txt", null);
        mutate(fs, FileSystemMessageTypes.RemoveFile, "/archive/note.txt", null);
        require(list(fs, "/docs").isEmpty() && list(fs, "/archive").isEmpty(), "File removal");
        mutate(fs, FileSystemMessageTypes.SetDirectory, "/", null);
        mutate(fs, FileSystemMessageTypes.RemoveDirectory, "/docs", null);
        mutate(fs, FileSystemMessageTypes.RemoveDirectory, "/archive", null);
        List<String> remaining = list(fs, "/");
        require(remaining.isEmpty(), "Directory removal");
        printList("root after removal", remaining);
        System.out.println("PASS RemoveFile and RemoveDirectory: final List confirms removal.");
        synchronized (kernel.lock) { kernel.part3Complete = true; kernel.lock.notifyAll(); }
        exit();
    }
    private static final class Peer extends ServiceClient {
        private final int fs, parent;
        Peer(Kernel k, int fs, int parent) { super(k, "DemoPeer"); this.fs = fs; this.parent = parent; }
        @Override protected void main() throws InterruptedException {
            require(list(fs, ".").size() == 2, "New client's default directory is root");
            mutate(fs, FileSystemMessageTypes.SetDirectory, "/archive", null);
            mutate(fs, FileSystemMessageTypes.AddFile, "note.txt", text("peer contents"));
            require(Arrays.equals(readFile(fs, "./note.txt"), text("peer contents")), "Peer relative read");
            sendMessage(new Message(parent, 900, "done"));
            exit();
        }
    }
    static byte[] pattern(int block) {
        byte[] bytes = new byte[Disk.BLOCK_SIZE];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) (block * 37 + i * 13);
        return bytes;
    }
    private static byte[] text(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static void require(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }
    private static void printList(String label, List<String> entries) {
        System.out.println("List " + label + " (" + entries.size() + " entries):");
        for (String entry : entries) System.out.println("  " + entry);
    }
}
