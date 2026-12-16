import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;

/** Message-driven block device. The filesystem does not store its tree here. */
public final class Disk extends UserProcess {
    public static final int BLOCK_SIZE = 4096;
    private final Path image;
    private final int blocks;
    public Disk(Kernel kernel, Path image, int blocks) {
        super(kernel, "Disk");
        if (image == null || blocks <= 0) throw new IllegalArgumentException("Disk path and positive size required");
        this.image = image; this.blocks = blocks;
    }
    @Override protected void main() throws InterruptedException {
        try (RandomAccessFile disk = new RandomAccessFile(image.toFile(), "rw")) {
            long expected = (long) blocks * BLOCK_SIZE;
            if (disk.length() == 0) disk.setLength(expected);
            else if (disk.length() != expected)
                throw new IOException("Existing disk length does not match configured block count");
            while (true) {
                cooperate();
                Message request = getMessage();
                try {
                    if (request.type == DiskMessageTypes.GetSize.code()) {
                        if (request.data != null) throw new IllegalArgumentException("GetSize takes no payload");
                        reply(request, DiskMessageTypes.SizeResult, blocks);
                    } else if (request.type == DiskMessageTypes.Read.code()) {
                        if (!(request.data instanceof Integer)) throw new IllegalArgumentException("Read requires an integer block number");
                        int block = (Integer) request.data;
                        if (!valid(block)) { rangeError(request); continue; }
                        byte[] bytes = new byte[BLOCK_SIZE];
                        disk.seek((long) block * BLOCK_SIZE); disk.readFully(bytes);
                        reply(request, DiskMessageTypes.ReadResult, bytes);
                    } else if (request.type == DiskMessageTypes.Write.code()) {
                        if (!(request.data instanceof DiskWrite)) throw new IllegalArgumentException("Write requires DiskWrite");
                        DiskWrite write = (DiskWrite) request.data;
                        if (!valid(write.block)) { rangeError(request); continue; }
                        byte[] bytes = write.getBytes();
                        if (bytes == null || bytes.length != BLOCK_SIZE)
                            throw new IllegalArgumentException("Write requires exactly 4096 bytes");
                        disk.seek((long) write.block * BLOCK_SIZE); disk.write(bytes);
                        // A successful write intentionally sends NO reply.
                    } else throw new IllegalArgumentException("Unknown disk operation: " + request.type);
                } catch (IllegalArgumentException e) {
                    reply(request, DiskMessageTypes.Error, new ServiceError(ServiceError.Code.INVALID_REQUEST, e.getMessage()));
                } catch (IOException e) {
                    reply(request, DiskMessageTypes.Error, new ServiceError(ServiceError.Code.IO_ERROR, e.getMessage()));
                }
            }
        } catch (IOException e) {
            // Startup/close failures cannot be attributed to a particular client request.
            throw new IllegalStateException("Cannot open or close disk image: " + image, e);
        }
    }
    private boolean valid(int block) { return block >= 0 && block < blocks; }
    private void rangeError(Message request) throws InterruptedException {
        reply(request, DiskMessageTypes.Error, new ServiceError(ServiceError.Code.OUT_OF_RANGE,
            "Block must be between 0 and " + (blocks - 1)));
    }
    private void reply(Message request, DiskMessageTypes type, Object data) throws InterruptedException {
        sendMessage(new Message(request.sender, type.code(), data, request.requestId));
    }
}
