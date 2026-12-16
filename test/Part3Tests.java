import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/** Tests exercise the actual user processes, exchange, and scheduler, not mock handlers. */
public final class Part3Tests {
    private static int passed;
    private static int capacity = 2;
    @FunctionalInterface private interface Script { void run(Client client) throws InterruptedException; }
    private static final class Client extends ServiceClient {
        final int disk, fs;
        final Script script;
        Client(Kernel k, int disk, int fs, Script script) {
            super(k, "TestClient"); this.disk = disk; this.fs = fs; this.script = script;
        }
        @Override protected void main() throws InterruptedException { script.run(this); exit(); }
        void mutate(FileSystemMessageTypes op, String path) throws InterruptedException { mutate(fs, op, path, null); }
        void put(String path, byte[] data) throws InterruptedException { mutate(fs, FileSystemMessageTypes.AddFile, path, data); }
        void rewrite(String path, byte[] data) throws InterruptedException { mutate(fs, FileSystemMessageTypes.WriteFile, path, data); }
        byte[] read(String path) throws InterruptedException { return readFile(fs, path); }
        List<String> ls(String path) throws InterruptedException { return list(fs, path); }
        void fsError(FileSystemMessageTypes op, String path, byte[] bytes, ServiceError.Code code) throws InterruptedException {
            error(fs, op.code(), new FileRequest(path, bytes), FileSystemMessageTypes.Error.code(), code);
        }
        void error(int service, int type, Object payload, int errorType, ServiceError.Code code) throws InterruptedException {
            long id = request(service, type, payload);
            Object result = expect(service, id, errorType).data;
            check(result instanceof ServiceError, "Structured error payload");
            check(((ServiceError) result).code == code, "Expected " + code + ", got " + result);
        }
        int spawn(Script body) throws InterruptedException {
            Function<Kernel, UserProcess> factory = k -> new Client(k, disk, fs, body);
            sendMessage(new Message(0, KernelMessageTypes.create.ordinal(), factory));
            Message result = getMessage();
            check(result.sender == 0 && result.type == KernelMessageTypes.create.ordinal(), "Kernel creation response");
            return (Integer) result.data;
        }
    }
    private static void check(boolean result, String reason) {
        if (!result) throw new AssertionError(reason);
    }
    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static void same(byte[] expected, byte[] actual) {
        check(Arrays.equals(expected, actual), "Bytes differ: expected length=" + expected.length + ", actual=" + actual.length);
    }
    private static String field(String entry, String name) {
        for (String part : entry.split(" \\| ")) if (part.startsWith(name + "=")) return part.substring(name.length() + 1);
        throw new AssertionError("Missing " + name + ": " + entry);
    }
    private static void run(Path image, Script body) throws Exception {
        try (Kernel k = new Kernel(2, capacity)) {
            final int client;
            synchronized (k.lock) {
                k.register(new Idle(k));
                int disk = k.register(new Disk(k, image, 8));
                int fs = k.register(new FileSystem(k));
                client = k.register(new Client(k, disk, fs, body));
            }
            k.startServices();
            long deadline = System.nanoTime() + 20_000_000_000L;
            synchronized (k.lock) {
                while (k.pcbs.containsKey(client)) {
                    if (k.failure != null) throw new AssertionError("Background process failure", k.failure);
                    check(System.nanoTime() < deadline, "Test timeout; active PID=" + k.currentPid);
                    k.lock.wait(10);
                }
                if (k.failure != null) throw new AssertionError("Background process failure", k.failure);
            }
        }
    }
    private static void test(Path directory, String name, Script body) throws Exception {
        run(directory.resolve("case-" + passed + ".img"), body);
        passed++; System.out.println("PASS " + name);
    }
    public static void main(String[] args) throws Exception {
        if (args.length > 0) capacity = Integer.parseInt(args[0]);
        check(capacity > 0, "Positive queue capacity");
        Path directory = Files.createTempDirectory("microkernel-part3-tests-");
        try {
            test(directory, "disk GetSize, multiple distinct blocks, first/last boundaries, and overwrite", c -> {
                check(c.diskSize(c.disk) == 8, "Disk size in blocks");
                byte[] untouched = c.readBlock(c.disk, 1);
                for (int block : new int[] {0, 2, 7}) c.writeBlock(c.disk, block, DemoClient.pattern(block));
                for (int block : new int[] {7, 0, 2}) same(DemoClient.pattern(block), c.readBlock(c.disk, block));
                same(untouched, c.readBlock(c.disk, 1));
                byte[] replacement = DemoClient.pattern(99);
                c.writeBlock(c.disk, 2, replacement);
                same(replacement, c.readBlock(c.disk, 2));
                same(DemoClient.pattern(0), c.readBlock(c.disk, 0));
            });
            test(directory, "disk rejects out-of-range and malformed requests without corrupting data", c -> {
                byte[] original = DemoClient.pattern(9);
                c.writeBlock(c.disk, 0, original); same(original, c.readBlock(c.disk, 0));
                for (int block : new int[] {-1, 8, Integer.MAX_VALUE}) {
                    c.error(c.disk, DiskMessageTypes.Read.code(), block, DiskMessageTypes.Error.code(), ServiceError.Code.OUT_OF_RANGE);
                    c.error(c.disk, DiskMessageTypes.Write.code(), new DiskWrite(block, original), DiskMessageTypes.Error.code(), ServiceError.Code.OUT_OF_RANGE);
                }
                for (byte[] bad : new byte[][] {null, new byte[0], new byte[4095], new byte[4097]})
                    c.error(c.disk, DiskMessageTypes.Write.code(), new DiskWrite(0, bad), DiskMessageTypes.Error.code(), ServiceError.Code.INVALID_REQUEST);
                c.error(c.disk, DiskMessageTypes.Read.code(), "0", DiskMessageTypes.Error.code(), ServiceError.Code.INVALID_REQUEST);
                c.error(c.disk, DiskMessageTypes.Write.code(), null, DiskMessageTypes.Error.code(), ServiceError.Code.INVALID_REQUEST);
                c.error(c.disk, DiskMessageTypes.GetSize.code(), "extra", DiskMessageTypes.Error.code(), ServiceError.Code.INVALID_REQUEST);
                c.error(c.disk, 9999, null, DiskMessageTypes.Error.code(), ServiceError.Code.INVALID_REQUEST);
                same(original, c.readBlock(c.disk, 0)); check(c.diskSize(c.disk) == 8, "Invalid writes did not grow disk");
            });
            Path persistent = directory.resolve("persistent.img");
            run(persistent, c -> {
                c.writeBlock(c.disk, 0, DemoClient.pattern(31));
                c.writeBlock(c.disk, 7, DemoClient.pattern(77));
                same(DemoClient.pattern(77), c.readBlock(c.disk, 7));
                c.put("/memory-only", bytes("temporary")); same(bytes("temporary"), c.read("/memory-only"));
            });
            try (RandomAccessFile raw = new RandomAccessFile(persistent.toFile(), "r")) {
                check(raw.length() == 8L * 4096, "Physical disk image size");
                byte[] stored = new byte[4096]; raw.seek(7L * 4096); raw.readFully(stored);
                same(DemoClient.pattern(77), stored);
            }
            run(persistent, c -> {
                check(c.ls("/").isEmpty(), "Filesystem is intentionally in-memory across restarts");
                same(DemoClient.pattern(31), c.readBlock(c.disk, 0));
                same(DemoClient.pattern(77), c.readBlock(c.disk, 7));
            });
            passed++; System.out.println("PASS RandomAccessFile offsets and persistence after service/kernel restart");

            test(directory, "create/list/rewrite/read/remove lifecycle and required listing metadata", c -> {
                check(c.ls("/").isEmpty(), "New filesystem empty");
                c.mutate(FileSystemMessageTypes.AddDirectory, "/docs");
                c.mutate(FileSystemMessageTypes.AddDirectory, "/docs/sub");
                c.put("/docs/report", bytes("before"));
                List<String> entries = c.ls("/docs");
                check(entries.size() == 2 && entries.get(0).startsWith("DIRECTORY | "), "Directory entry type");
                String file = entries.get(1);
                check(file.startsWith("FILE | ") && field(file, "name").equals("report"), "File name/type");
                check(field(file, "blocks").equals("1") && field(file, "bytes").equals("6"), "File size");
                Instant created = Instant.parse(field(file, "created"));
                Instant modified = Instant.parse(field(file, "modified"));
                same(bytes("before"), c.read("/docs/report"));
                byte[] after = new byte[5000]; Arrays.fill(after, (byte) 71);
                Thread.sleep(2); // Keep timestamp assertions portable to millisecond clocks.
                c.rewrite("/docs/report", after); same(after, c.read("/docs/report"));
                String updated = c.ls("/docs").get(1);
                check(field(updated, "blocks").equals("2"), "Rewrite updates block size");
                check(Instant.parse(field(updated, "created")).equals(created), "Creation date preserved");
                check(Instant.parse(field(updated, "modified")).isAfter(modified), "Modified date advances");
                c.mutate(FileSystemMessageTypes.RemoveFile, "/docs/report");
                List<String> removed = c.ls("/docs");
                check(removed.size() == 1 && field(removed.get(0), "name").equals("sub"), "List proves file removed");
                c.mutate(FileSystemMessageTypes.RemoveDirectory, "/docs/sub");
                check(c.ls("/docs").isEmpty(), "List proves directory removed");
                c.mutate(FileSystemMessageTypes.RemoveDirectory, "/docs"); check(c.ls("/").isEmpty(), "Final empty root");
            });
            test(directory, "absolute/relative paths, repeated slash, dot, dot-dot, and root boundary", c -> {
                c.mutate(FileSystemMessageTypes.AddDirectory, "a");
                c.mutate(FileSystemMessageTypes.AddDirectory, "/a/b/");
                c.put("/a/value", bytes("parent"));
                c.mutate(FileSystemMessageTypes.SetDirectory, "//a//b//");
                c.put("./local", bytes("child")); same(bytes("child"), c.read("/a/b/local"));
                same(bytes("parent"), c.read(".././value"));
                same(bytes("child"), c.read("../../a/b/../b/local"));
                c.mutate(FileSystemMessageTypes.SetDirectory, "../../../../..");
                check(c.ls(".").size() == 1, "Dot-dot clamps at root");
                same(bytes("parent"), c.read("a//./b/../value"));
                c.fsError(FileSystemMessageTypes.ReadFile, "a/value/../value", null, ServiceError.Code.NOT_DIRECTORY);
                c.fsError(FileSystemMessageTypes.ReadFile, "a/value/.", null, ServiceError.Code.NOT_DIRECTORY);
                c.fsError(FileSystemMessageTypes.ReadFile, "a/value/", null, ServiceError.Code.NOT_DIRECTORY);
            });
            test(directory, "all filesystem error replies preserve data and failed cd preserves cwd", c -> {
                c.mutate(FileSystemMessageTypes.AddDirectory, "/dir");
                c.put("/dir/item", bytes("safe"));
                c.fsError(FileSystemMessageTypes.AddDirectory, "/dir", null, ServiceError.Code.ALREADY_EXISTS);
                c.fsError(FileSystemMessageTypes.AddFile, "/dir", bytes("x"), ServiceError.Code.ALREADY_EXISTS);
                c.fsError(FileSystemMessageTypes.AddFile, "/dir/item", bytes("x"), ServiceError.Code.ALREADY_EXISTS);
                c.fsError(FileSystemMessageTypes.AddFile, "/missing/item", bytes("x"), ServiceError.Code.NOT_FOUND);
                c.fsError(FileSystemMessageTypes.RemoveDirectory, "/dir", null, ServiceError.Code.DIRECTORY_NOT_EMPTY);
                c.fsError(FileSystemMessageTypes.RemoveDirectory, "/", null, ServiceError.Code.ROOT_PROTECTED);
                c.fsError(FileSystemMessageTypes.RemoveDirectory, "/dir/item", null, ServiceError.Code.NOT_DIRECTORY);
                c.fsError(FileSystemMessageTypes.RemoveFile, "/dir", null, ServiceError.Code.IS_DIRECTORY);
                c.fsError(FileSystemMessageTypes.ReadFile, "/dir", null, ServiceError.Code.IS_DIRECTORY);
                c.fsError(FileSystemMessageTypes.List, "/dir/item", null, ServiceError.Code.NOT_DIRECTORY);
                c.fsError(FileSystemMessageTypes.WriteFile, "/dir", bytes("x"), ServiceError.Code.IS_DIRECTORY);
                for (FileSystemMessageTypes op : new FileSystemMessageTypes[] {
                        FileSystemMessageTypes.SetDirectory, FileSystemMessageTypes.RemoveFile,
                        FileSystemMessageTypes.RemoveDirectory, FileSystemMessageTypes.List,
                        FileSystemMessageTypes.ReadFile, FileSystemMessageTypes.WriteFile})
                    c.fsError(op, "/missing", bytes("x"), ServiceError.Code.NOT_FOUND);
                c.mutate(FileSystemMessageTypes.SetDirectory, "/dir");
                c.fsError(FileSystemMessageTypes.SetDirectory, "item", null, ServiceError.Code.NOT_DIRECTORY);
                same(bytes("safe"), c.read("item"));
                c.fsError(FileSystemMessageTypes.WriteFile, "item", null, ServiceError.Code.INVALID_REQUEST);
                same(bytes("safe"), c.read("item"));
            });
            test(directory, "invalid paths/payloads and unknown operations receive errors", c -> {
                for (String path : new String[] {null, "", "a\0b"})
                    c.fsError(FileSystemMessageTypes.List, path, null, ServiceError.Code.INVALID_PATH);
                c.fsError(FileSystemMessageTypes.AddFile, "/file", null, ServiceError.Code.INVALID_REQUEST);
                c.fsError(FileSystemMessageTypes.AddFile, "/file/", bytes("x"), ServiceError.Code.INVALID_PATH);
                c.fsError(FileSystemMessageTypes.AddDirectory, "/.", null, ServiceError.Code.INVALID_PATH);
                c.fsError(FileSystemMessageTypes.AddDirectory, "/..", null, ServiceError.Code.INVALID_PATH);
                c.error(c.fs, FileSystemMessageTypes.List.code(), "wrong payload", FileSystemMessageTypes.Error.code(), ServiceError.Code.INVALID_REQUEST);
                c.error(c.fs, 9999, new FileRequest("/"), FileSystemMessageTypes.Error.code(), ServiceError.Code.INVALID_REQUEST);
                check(c.ls("/").isEmpty(), "Malformed mutations did not change root");
            });
            test(directory, "zero/partial/exact/multi-block file sizes and defensive byte copies", c -> {
                for (int length : new int[] {0, 1, 4095, 4096, 4097, 8192}) {
                    byte[] input = new byte[length]; Arrays.fill(input, (byte) 42);
                    c.put("/f" + length, input);
                    Arrays.fill(input, (byte) 99);
                    byte[] read = c.read("/f" + length);
                    check(read.length == length, "Exact file byte count");
                    for (byte b : read) check(b == 42, "Request buffer alias");
                    Arrays.fill(read, (byte) 12);
                    for (byte b : c.read("/f" + length)) check(b == 42, "Read buffer alias");
                }
                for (String entry : c.ls("/")) {
                    int length = Integer.parseInt(field(entry, "bytes"));
                    check(Integer.parseInt(field(entry, "blocks")) == (length + 4095) / 4096, "Ceiling block count");
                }
                c.rewrite("/f8192", new byte[0]); same(new byte[0], c.read("/f8192"));
            });
            test(directory, "different live client PIDs retain independent working directories", c -> {
                c.mutate(FileSystemMessageTypes.AddDirectory, "/left");
                c.mutate(FileSystemMessageTypes.AddDirectory, "/right");
                c.mutate(FileSystemMessageTypes.SetDirectory, "/left"); c.put("same", bytes("left"));
                same(bytes("left"), c.read("same"));
                int parent = c.pid;
                int child = c.spawn(peer -> {
                    check(peer.ls(".").size() == 2, "New client starts at root");
                    peer.mutate(FileSystemMessageTypes.SetDirectory, "/right"); peer.put("same", bytes("right"));
                    same(bytes("right"), peer.read("./same"));
                    peer.sendMessage(new Message(parent, 901, "ready"));
                    Message command = peer.getMessage();
                    check(command.sender == parent, "Peer command sender");
                    same(bytes("right"), peer.read("same"));
                    peer.sendMessage(new Message(parent, 902, "verified"));
                });
                Message ready = c.getMessage(); check(ready.sender == child && ready.type == 901, "Peer readiness");
                same(bytes("left"), c.read("same"));
                c.mutate(FileSystemMessageTypes.SetDirectory, "/");
                check(c.ls(".").size() == 2, "Parent changed independently");
                c.sendMessage(new Message(child, 903, "check"));
                Message verified = c.getMessage(); check(verified.sender == child && verified.type == 902, "Child cwd preserved");
            });
            test(directory, "empty listing terminates, mutations are silent, and long listing survives backpressure", c -> {
                check(c.ls("/").isEmpty(), "Empty listing completion");
                for (int i = 0; i < 40; i++) c.put("/entry" + i, bytes("value" + i));
                List<String> entries = c.ls("/"); check(entries.size() == 40, "One entry per message");
                for (int i = 0; i < 40; i++) check(field(entries.get(i), "name").equals("entry" + i), "Listing order/content");
                for (int i = 0; i < 40; i++) c.mutate(FileSystemMessageTypes.RemoveFile, "/entry" + i);
                check(c.ls("/").isEmpty(), "List proves all deletions and no unexpected success replies");
            });
            test(directory, "removing an empty current directory resets that client to root", c -> {
                c.mutate(FileSystemMessageTypes.AddDirectory, "/temporary");
                c.mutate(FileSystemMessageTypes.SetDirectory, "/temporary");
                check(c.ls(".").isEmpty(), "Empty cwd");
                c.mutate(FileSystemMessageTypes.RemoveDirectory, "/temporary");
                c.put("relative", bytes("root")); same(bytes("root"), c.read("/relative"));
                check(c.ls("/").size() == 1, "No detached current-directory state");
            });
            test(directory, "disk writes snapshot caller data and returned blocks do not alias storage", c -> {
                byte[] original = DemoClient.pattern(42);
                c.writeBlock(c.disk, 4, original); Arrays.fill(original, (byte) 0);
                byte[] reply = c.readBlock(c.disk, 4); same(DemoClient.pattern(42), reply);
                Arrays.fill(reply, (byte) 1); same(DemoClient.pattern(42), c.readBlock(c.disk, 4));
            });
            System.out.println("All " + passed + " Part 3 tests passed (queue capacity " + capacity + ").");
        } finally {
            try (java.util.stream.Stream<Path> files = Files.list(directory)) {
                for (Path path : (Iterable<Path>) files::iterator) Files.deleteIfExists(path);
            }
            Files.deleteIfExists(directory);
        }
    }
}
