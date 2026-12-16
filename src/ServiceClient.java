import java.util.ArrayList;
import java.util.List;

/** Small synchronous client helper. Mutations remain asynchronous and error-only. */
public abstract class ServiceClient extends UserProcess {
    private long nextRequest = 1;
    protected ServiceClient(Kernel kernel, String name) { super(kernel, name); }
    protected final long request(int destination, int type, Object payload) throws InterruptedException {
        cooperate();
        long id = nextRequest++;
        sendMessage(new Message(destination, type, payload, id)); return id;
    }
    protected final Message response(int service, long id) throws InterruptedException {
        Message response = getMessage();
        if (response.sender != service || response.requestId != id)
            throw new AssertionError("Unexpected response (including an error from an earlier mutation): "
                + response.sender + "/" + response.requestId + " " + response.data);
        return response;
    }
    protected final Message expect(int service, long id, int type) throws InterruptedException {
        Message response = response(service, id);
        if (response.type != type) throw new AssertionError("Unexpected reply type " + response.type + ": " + response.data);
        return response;
    }
    protected final void mutate(int fs, FileSystemMessageTypes type, String path, byte[] bytes) throws InterruptedException {
        request(fs, type.code(), new FileRequest(path, bytes));
    }
    protected final byte[] readFile(int fs, String path) throws InterruptedException {
        long id = request(fs, FileSystemMessageTypes.ReadFile.code(), new FileRequest(path));
        return (byte[]) expect(fs, id, FileSystemMessageTypes.Data.code()).data;
    }
    protected final List<String> list(int fs, String path) throws InterruptedException {
        long id = request(fs, FileSystemMessageTypes.List.code(), new FileRequest(path));
        List<String> entries = new ArrayList<>();
        for (;;) {
            Message response = response(fs, id);
            if (response.type == FileSystemMessageTypes.ListEnd.code()) {
                if (!Integer.valueOf(entries.size()).equals(response.data)) throw new AssertionError("List count mismatch");
                return entries;
            }
            if (response.type != FileSystemMessageTypes.Entry.code() || !(response.data instanceof String))
                throw new AssertionError("List failed: " + response.data);
            entries.add((String) response.data);
        }
    }
    protected final byte[] readBlock(int disk, int block) throws InterruptedException {
        long id = request(disk, DiskMessageTypes.Read.code(), block);
        return (byte[]) expect(disk, id, DiskMessageTypes.ReadResult.code()).data;
    }
    protected final int diskSize(int disk) throws InterruptedException {
        long id = request(disk, DiskMessageTypes.GetSize.code(), null);
        return (Integer) expect(disk, id, DiskMessageTypes.SizeResult.code()).data;
    }
    protected final void writeBlock(int disk, int block, byte[] bytes) throws InterruptedException {
        request(disk, DiskMessageTypes.Write.code(), new DiskWrite(block, bytes));
    }
}
