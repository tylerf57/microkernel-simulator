public final class Part5Tests {
    private static int checks;
    private static void check(boolean ok, String message) {
        checks++; if (!ok) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        Memory m = new Memory(); Cache c = new Cache(1, 1, m);
        check(c.load(0) == 0, "Cold read");
        c.store(0, 42); c.load(8); c.flushAndClear();
        check(c.cycles == 3 && c.hits == 1 && c.misses == 2, "One charge per read/write lookup");
        check(m.cycles == 600 && m.reads == 2 && m.writes == 1, "Refill and dirty eviction timing");
        check(m.loadLine(0)[0] == 42, "Dirty value survives eviction");
        Hardware h = new Hardware(); h.remap(new Mapping[]{new Mapping(0, 0)});
        h.load(0);
        check(h.totalCycles() == 410, "Cold path: 200 TLB + 1 L1 + 3 L2 + 6 L3 + 200 memory");
        h.load(1);
        check(h.totalCycles() == 411 && h.tlbCycles == 200, "TLB hits free; L1 hit charged");
        h.store(1, 99); h.remap(new Mapping[0]);
        check(h.memory.writes == 1 && h.memory.loadLine(0)[1] == 99, "Cascading flush reaches memory");
        long before = h.tlbCycles;
        try { h.load(0); throw new AssertionError("Unmapped address accepted"); }
        catch (MemoryAccessViolation expected) { check(h.tlbCycles == before, "Only successful refills charged"); }
        check(CostModel.cache(new Cache(1, 1, new Memory())) == 1809, "Data, tag, valid/dirty, comparator cost");
        check(CostModel.tlb() == 498, "Two-entry TLB cost");
        Cache replacement = new Cache(2, 2, new Memory());
        for (int a : new int[]{0, 8, 0, 16, 0}) replacement.load(a);
        check(replacement.misses == (MemoryConfig.POLICY.equals("LRU") ? 3 : 4), "Replacement policy behavior");
        System.out.println("PASS: " + checks + " Part 5 checks (" + MemoryConfig.POLICY + ")");
    }
}
