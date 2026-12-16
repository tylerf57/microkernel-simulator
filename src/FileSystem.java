import java.util.HashMap;
import java.util.Map;

/** Owns a single in-memory tree and a working-directory entry for each client PID. */
public final class FileSystem extends UserProcess {
    private final Directory root = new Directory("/", null);
    private final Map<Integer, Directory> currentDirectories = new HashMap<>();
    public FileSystem(Kernel kernel) { super(kernel, "FileSystem"); }

    @Override protected void main() throws InterruptedException {
        while (true) {
            cooperate();
            Message message = getMessage();
            // A new sender connects implicitly on its first request, starting at root.
            Directory cwd = currentDirectories.computeIfAbsent(message.sender, pid -> root);
            try {
                if (!(message.data instanceof FileRequest))
                    throw error(ServiceError.Code.INVALID_REQUEST, "Expected FileRequest");
                FileRequest request = (FileRequest) message.data;
                validate(request.path);
                int op = message.type;
                if (op == FileSystemMessageTypes.SetDirectory.code()) {
                    currentDirectories.put(message.sender, directory(resolve(request.path, cwd)));
                } else if (op == FileSystemMessageTypes.AddDirectory.code()) {
                    Target target = target(request.path, cwd);
                    absent(target); target.parent.add(new Directory(target.name, target.parent));
                } else if (op == FileSystemMessageTypes.AddFile.code()) {
                    byte[] bytes = requiredBytes(request);
                    if (request.path.endsWith("/")) throw error(ServiceError.Code.INVALID_PATH, "File path cannot end in /");
                    Target target = target(request.path, cwd);
                    absent(target); target.parent.add(new File(target.name, target.parent, bytes));
                } else if (op == FileSystemMessageTypes.RemoveFile.code()) {
                    File file = file(resolve(request.path, cwd));
                    file.parent.remove(file.getName());
                } else if (op == FileSystemMessageTypes.RemoveDirectory.code()) {
                    Directory dir = directory(resolve(request.path, cwd));
                    if (dir == root) throw error(ServiceError.Code.ROOT_PROTECTED, "Cannot remove root");
                    if (!dir.isEmpty()) throw error(ServiceError.Code.DIRECTORY_NOT_EMPTY, "Directory is not empty");
                    dir.parent.remove(dir.getName());
                    // Never retain a detached working directory after deletion.
                    currentDirectories.replaceAll((pid, current) -> current == dir ? root : current);
                } else if (op == FileSystemMessageTypes.List.code()) {
                    Directory dir = directory(resolve(request.path, cwd));
                    int count = 0;
                    for (FileSystemEntry entry : dir.getEntries()) {
                        cooperate();
                        reply(message, FileSystemMessageTypes.Entry, entry.listing()); count++;
                    }
                    // Distinct completion marker lets a client finish even for an empty directory.
                    reply(message, FileSystemMessageTypes.ListEnd, count);
                } else if (op == FileSystemMessageTypes.ReadFile.code()) {
                    reply(message, FileSystemMessageTypes.Data, file(resolve(request.path, cwd)).getBytes());
                } else if (op == FileSystemMessageTypes.WriteFile.code()) {
                    byte[] bytes = requiredBytes(request);
                    file(resolve(request.path, cwd)).write(bytes);
                } else throw error(ServiceError.Code.INVALID_REQUEST, "Unknown filesystem operation: " + op);
                // Successful mutations intentionally send NO reply.
            } catch (FsException e) {
                reply(message, FileSystemMessageTypes.Error, new ServiceError(e.code, e.getMessage()));
            }
        }
    }
    private void reply(Message request, FileSystemMessageTypes type, Object data) throws InterruptedException {
        sendMessage(new Message(request.sender, type.code(), data, request.requestId));
    }
    private static byte[] requiredBytes(FileRequest request) throws FsException {
        byte[] bytes = request.getBytes();
        if (bytes == null) throw error(ServiceError.Code.INVALID_REQUEST, "Missing byte array; use byte[0] for an empty file");
        return bytes;
    }
    private static void validate(String path) throws FsException {
        if (path == null || path.isEmpty() || path.indexOf('\0') >= 0)
            throw error(ServiceError.Code.INVALID_PATH, "Path must be nonempty and contain no NUL");
    }
    private FileSystemEntry resolve(String path, Directory cwd) throws FsException {
        FileSystemEntry current = path.startsWith("/") ? root : cwd;
        for (String component : path.split("/")) {
            if (component.isEmpty()) continue;
            Directory dir = directory(current); // Even file/.. and file/. must fail.
            if (component.equals(".")) continue;
            if (component.equals("..")) { current = dir.parent == null ? root : dir.parent; continue; }
            current = dir.child(component);
            if (current == null) throw error(ServiceError.Code.NOT_FOUND, "Missing path component: " + component);
        }
        if (path.endsWith("/")) directory(current);
        return current;
    }
    private Target target(String path, Directory cwd) throws FsException {
        String trimmed = path;
        while (trimmed.endsWith("/") && !trimmed.isEmpty()) trimmed = trimmed.substring(0, trimmed.length() - 1);
        if (trimmed.isEmpty()) throw error(ServiceError.Code.ALREADY_EXISTS, "Root already exists");
        int slash = trimmed.lastIndexOf('/');
        String name = trimmed.substring(slash + 1);
        if (name.equals(".") || name.equals("..")) throw error(ServiceError.Code.INVALID_PATH, "Reserved final component");
        String parent = slash < 0 ? "." : slash == 0 ? "/" : trimmed.substring(0, slash);
        return new Target(directory(resolve(parent, cwd)), name);
    }
    private static void absent(Target target) throws FsException {
        if (target.parent.child(target.name) != null) throw error(ServiceError.Code.ALREADY_EXISTS, "Name already exists: " + target.name);
    }
    private static Directory directory(FileSystemEntry entry) throws FsException {
        if (!(entry instanceof Directory)) throw error(ServiceError.Code.NOT_DIRECTORY, "Expected a directory");
        return (Directory) entry;
    }
    private static File file(FileSystemEntry entry) throws FsException {
        if (!(entry instanceof File)) throw error(ServiceError.Code.IS_DIRECTORY, "Expected a file");
        return (File) entry;
    }
    private static FsException error(ServiceError.Code code, String message) { return new FsException(code, message); }
    private static final class Target {
        final Directory parent; final String name;
        Target(Directory parent, String name) { this.parent = parent; this.name = name; }
    }
    private static final class FsException extends Exception {
        private static final long serialVersionUID = 1L;
        final ServiceError.Code code;
        FsException(ServiceError.Code code, String message) { super(message); this.code = code; }
    }
}
