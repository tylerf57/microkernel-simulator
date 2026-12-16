/** Integer-addressed memory. Override experiment parameters with -Dmk.NAME=value. */
public final class MemoryConfig {
    public static final int BLOCK_SIZE = 1024, NUMBER_OF_BLOCKS = 128;
    public static final int CACHE_LINE_SIZE = value("line", 8);
    public static final int L1_ENTRIES = value("l1", 8), L2_ENTRIES = value("l2", 32), L3_ENTRIES = value("l3", 64);
    public static final int L1_WAYS = value("w1", L1_ENTRIES), L2_WAYS = value("w2", 2), L3_WAYS = value("w3", 1);
    public static final int TLB_ENTRIES = value("tlb", 2);
    public static final String POLICY = System.getProperty("mk.policy", "FIFO");
    private static int value(String key, int fallback) { return Integer.getInteger("mk." + key, fallback); }
    private MemoryConfig() {}
}
