public final class MemoryAccessViolation extends Exception {
    private static final long serialVersionUID = 1L;
    public MemoryAccessViolation(int address) { super("Unmapped virtual address " + address); }
}
