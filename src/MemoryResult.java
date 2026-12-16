/** Kernel reply: failure leaves allocation state unchanged. */
public final class MemoryResult {
    public final boolean success;
    public final int address;
    public final String error;
    private MemoryResult(boolean success, int address, String error) {
        this.success = success; this.address = address; this.error = error;
    }
    static MemoryResult ok(int address) { return new MemoryResult(true, address, null); }
    static MemoryResult fail(String error) { return new MemoryResult(false, -1, error); }
}
