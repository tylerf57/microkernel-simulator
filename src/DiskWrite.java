/** A one-block write request. Null/wrong-sized data is rejected by Disk. */
public final class DiskWrite {
    public final int block;
    private final byte[] bytes;
    public DiskWrite(int block, byte[] bytes) {
        this.block = block; this.bytes = bytes == null ? null : bytes.clone();
    }
    public byte[] getBytes() { return bytes == null ? null : bytes.clone(); }
}
