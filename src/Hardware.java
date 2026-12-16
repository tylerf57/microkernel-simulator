import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
/** One simulated CPU. Kernel serializes process dispatch with user accesses. */
public final class Hardware {
    private static final Hardware INSTANCE = new Hardware();
    final Cache l1, l2, l3;
    final Memory memory;
    private final Mapping[] tlb = new Mapping[MemoryConfig.TLB_ENTRIES];
    private Map<Integer, Integer> mapping = new HashMap<>();
    private int victim;
    long tlbHits, tlbMisses, tlbCycles;
    Hardware() {
        if (tlb.length == 0) throw new IllegalArgumentException("Empty TLB");
        memory = new Memory();
        l3 = MemoryConfig.L3_ENTRIES == 0 ? null : new Cache(MemoryConfig.L3_ENTRIES, MemoryConfig.L3_WAYS, memory);
        LineStore lower = l3 == null ? memory : l3;
        l2 = MemoryConfig.L2_ENTRIES == 0 ? null : new Cache(MemoryConfig.L2_ENTRIES, MemoryConfig.L2_WAYS, lower);
        l1 = new Cache(MemoryConfig.L1_ENTRIES, MemoryConfig.L1_WAYS, l2 == null ? lower : l2);
    }
    public static Hardware getInstance() { return INSTANCE; }
    public synchronized int load(int vaddress) throws MemoryAccessViolation { return l1.load(translate(vaddress)); }
    public synchronized void store(int vaddress, int value) throws MemoryAccessViolation { l1.store(translate(vaddress), value); }
    private int translate(int address) throws MemoryAccessViolation {
        if (address < 0) throw new MemoryAccessViolation(address);
        int base = address - address % Memory.BLOCK_SIZE;
        for (Mapping entry : tlb) if (entry != null && entry.vAddress == base) {
            tlbHits++; return entry.pAddress + address % Memory.BLOCK_SIZE;
        }
        tlbMisses++;
        Integer physical = mapping.get(base);
        if (physical == null) throw new MemoryAccessViolation(address);
        tlbCycles += 200; // Successful mapping refill; counted here, not again in Memory.
        tlb[victim] = new Mapping(base, physical); victim = (victim + 1) % tlb.length;
        return physical + address % Memory.BLOCK_SIZE;
    }
    public synchronized long totalCycles() {
        return tlbCycles + memory.cycles + l1.cycles + (l2 == null ? 0 : l2.cycles) + (l3 == null ? 0 : l3.cycles);
    }
    public synchronized void remap(Mapping[] newOne) {
        if (newOne == null) throw new IllegalArgumentException("Null mapping");
        Map<Integer, Integer> replacement = new HashMap<>();
        for (Mapping m : newOne) {
            if (m == null || m.vAddress < 0 || m.vAddress % Memory.BLOCK_SIZE != 0
                || (long)m.vAddress + Memory.BLOCK_SIZE > (long)Integer.MAX_VALUE + 1
                || m.pAddress < 0 || m.pAddress % Memory.BLOCK_SIZE != 0
                || (long)m.pAddress + Memory.BLOCK_SIZE > (long)Memory.BLOCK_SIZE * Memory.NUMBER_OF_BLOCKS
                || replacement.put(m.vAddress, m.pAddress) != null)
                throw new IllegalArgumentException("Invalid or duplicate page mapping");
        }
        l1.flushAndClear();
        Arrays.fill(tlb, null); victim = 0; mapping = replacement;
    }
}
