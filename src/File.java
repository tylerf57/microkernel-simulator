/** In-memory file, distinct from java.io.File. Contents are defensively copied. */
public final class File extends FileSystemEntry {
    private byte[] bytes;
    File(String name, Directory parent, byte[] bytes) {
        super(name, parent); this.bytes = bytes.clone();
    }
    public int getSizeInBlocks() {
        return (int) (((long) bytes.length + Disk.BLOCK_SIZE - 1) / Disk.BLOCK_SIZE);
    }
    public int getSizeInBytes() { return bytes.length; }
    public byte[] getBytes() { return bytes.clone(); }
    void write(byte[] replacement) { bytes = replacement.clone(); touch(); }
    @Override public String listing() {
        return "FILE | " + metadata() + " | blocks=" + getSizeInBlocks() + " | bytes=" + bytes.length;
    }
}
