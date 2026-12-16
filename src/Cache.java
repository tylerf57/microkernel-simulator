/** Write-back, write-allocate cache; FIFO or LRU replacement per set; one timing charge per lookup. */
public final class Cache implements LineStore {
    private static final class Line {
        int base; int[] data; boolean valid, dirty; long used;
    }
    private final Line[][] sets;
    private final int[] nextVictim;
    private final LineStore next;
    final int entries, ways, accessCycles;
    private final boolean lru;
    private long sequence;
    long cycles;
    long hits, misses, writebacks; // Package-private diagnostics for tests.
    public Cache(int entries, int ways, LineStore next) {
        if (entries <= 0 || ways <= 0 || entries % ways != 0 || next == null)
            throw new IllegalArgumentException("Invalid cache geometry");
        this.next = next;
        this.entries = entries; this.ways = ways;
        accessCycles = Math.max(1, (entries * MemoryConfig.CACHE_LINE_SIZE + 99) / 100);
        if (!MemoryConfig.POLICY.equals("FIFO") && !MemoryConfig.POLICY.equals("LRU"))
            throw new IllegalArgumentException("Policy must be FIFO or LRU");
        lru = MemoryConfig.POLICY.equals("LRU");
        sets = new Line[entries / ways][ways]; nextVictim = new int[sets.length];
        for (Line[] set : sets) for (int w = 0; w < ways; w++) set[w] = new Line();
    }
    private Line find(int base) {
        Memory.checkBase(base);
        cycles += accessCycles;
        int group = (base / MemoryConfig.CACHE_LINE_SIZE) % sets.length;
        for (Line line : sets[group]) if (line.valid && line.base == base) { hits++; line.used = ++sequence; return line; }
        misses++;
        Line victim = sets[group][nextVictim[group]];
        if (lru) {
            for (Line candidate : sets[group]) {
                if (!candidate.valid) { victim = candidate; break; }
                if (candidate.used < victim.used) victim = candidate;
            }
        }
        writeBack(victim); // Evict BEFORE asking the lower level for the new line.
        victim.data = next.loadLine(base);
        victim.used = ++sequence;
        victim.base = base; victim.valid = true; victim.dirty = false;
        nextVictim[group] = (nextVictim[group] + 1) % sets[group].length;
        return victim;
    }
    private void writeBack(Line line) {
        if (line.valid && line.dirty) {
            next.storeLine(line.base, line.data); line.dirty = false; writebacks++;
        }
    }
    public int load(int address) {
        checkAddress(address);
        return find(address - address % MemoryConfig.CACHE_LINE_SIZE).data[address % MemoryConfig.CACHE_LINE_SIZE];
    }
    public void store(int address, int value) {
        checkAddress(address);
        Line line = find(address - address % MemoryConfig.CACHE_LINE_SIZE);
        line.data[address % MemoryConfig.CACHE_LINE_SIZE] = value; line.dirty = true;
    }
    private static void checkAddress(int a) {
        if (a < 0 || (long)a >= (long)Memory.BLOCK_SIZE * Memory.NUMBER_OF_BLOCKS)
            throw new IllegalArgumentException("Invalid physical address: " + a);
    }
    public int[] loadLine(int base) { return find(base).data.clone(); }
    public void storeLine(int base, int[] value) {
        if (value == null || value.length != MemoryConfig.CACHE_LINE_SIZE)
            throw new IllegalArgumentException("Expected one complete cache line");
        Line line = find(base); line.data = value.clone(); line.dirty = true;
    }
    /** Cascading top-to-bottom flush ensures L1 writes reach main memory. */
    void flushAndClear() {
        for (Line[] set : sets) for (Line line : set) {
            writeBack(line); line.valid = false; line.data = null;
        }
        java.util.Arrays.fill(nextVictim, 0);
        if (next instanceof Cache) ((Cache) next).flushAndClear();
    }
}
