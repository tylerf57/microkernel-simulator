/** Immutable path request. AddFile/WriteFile include bytes; other operations use only path. */
public final class FileRequest {
    public final String path;
    private final byte[] bytes;
    public FileRequest(String path) { this(path, null); }
    public FileRequest(String path, byte[] bytes) {
        this.path = path; this.bytes = bytes == null ? null : bytes.clone();
    }
    public byte[] getBytes() { return bytes == null ? null : bytes.clone(); }
}
