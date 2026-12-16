import java.util.Arrays;
public final class Memory implements LineStore {
    long reads, writes, cycles;
    public static final int BLOCK_SIZE = MemoryConfig.BLOCK_SIZE;
    public static final int NUMBER_OF_BLOCKS = MemoryConfig.NUMBER_OF_BLOCKS;
    private final int[] values = new int[Math.multiplyExact(BLOCK_SIZE, NUMBER_OF_BLOCKS)];
    public Memory() {
        if (BLOCK_SIZE <= 0 || NUMBER_OF_BLOCKS <= 0 || MemoryConfig.CACHE_LINE_SIZE <= 0
            || BLOCK_SIZE % MemoryConfig.CACHE_LINE_SIZE != 0)
            throw new IllegalArgumentException("Pages must contain whole cache lines");
    }
    static void checkBase(int base) {
        if (base < 0 || base % MemoryConfig.CACHE_LINE_SIZE != 0
            || (long)base + MemoryConfig.CACHE_LINE_SIZE > (long)BLOCK_SIZE * NUMBER_OF_BLOCKS)
            throw new IllegalArgumentException("Invalid physical line: " + base);
    }
    public int[] loadLine(int base) {
        checkBase(base);
        reads++; cycles += 200;
        return Arrays.copyOfRange(values, base, base + MemoryConfig.CACHE_LINE_SIZE);
    }
    public void storeLine(int base, int[] value) {
        checkBase(base);
        if (value == null || value.length != MemoryConfig.CACHE_LINE_SIZE)
            throw new IllegalArgumentException("Expected one complete cache line");
        writes++; cycles += 200;
        System.arraycopy(value, 0, values, base, value.length);
    }
}
