/** Architectural state estimate, excluding host-Java objects and control logic. */
public final class CostModel {
    private CostModel() {}
    static int bits(int n) { return n <= 1 ? 0 : 32 - Integer.numberOfLeadingZeros(n - 1); }
    static long cache(Cache c) {
        if (c == null) return 0;
        int tag = 32 - bits(MemoryConfig.CACHE_LINE_SIZE);
        long replacement = MemoryConfig.POLICY.equals("LRU")
            ? (long)c.entries * bits(c.ways) : (long)(c.entries / c.ways) * bits(c.ways);
        long stored = (long)c.entries * (32L * MemoryConfig.CACHE_LINE_SIZE + tag + 2) + replacement;
        return 6 * stored + 3L * tag * c.ways;
    }
    static long tlb() {
        int virtualPage = 32 - bits(Memory.BLOCK_SIZE);
        int physicalPage = bits(Memory.NUMBER_OF_BLOCKS);
        return 6L * (MemoryConfig.TLB_ENTRIES * (virtualPage + physicalPage + 1L)
            + bits(MemoryConfig.TLB_ENTRIES)) + 3L * virtualPage * MemoryConfig.TLB_ENTRIES;
    }
    static long memory() { return 6L * 32 * Memory.BLOCK_SIZE * Memory.NUMBER_OF_BLOCKS; }
}
