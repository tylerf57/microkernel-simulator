import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Fixed traces through the actual Part 4 Hardware, Cache and Memory classes.
 * Deterministic round-robin dispatch replaces host wall-clock scheduling ONLY in experiments.
 */
public final class Part5Experiments {
    static final class Workload {
        final String name;
        final int[] addresses, expected;
        final Mapping[] mappings;
        int position;
        Workload(boolean random, boolean large, boolean longer, int firstPage, int seed) {
            name = (random ? "random" : "ascending") + "_" + (large ? "large" : "small") + "_" + (longer ? "long" : "short");
            int size = large ? 16384 : 256;
            addresses = new int[longer ? 32768 : 2048]; expected = new int[size];
            Random rng = new Random(seed);
            for (int i = 0; i < addresses.length; i++) addresses[i] = random ? rng.nextInt(size) : i % size;
            mappings = new Mapping[(size + Memory.BLOCK_SIZE - 1) / Memory.BLOCK_SIZE];
            for (int i = 0; i < mappings.length; i++) mappings[i] = new Mapping(i * Memory.BLOCK_SIZE, (firstPage + i) * Memory.BLOCK_SIZE);
        }
        void step(Hardware h) throws MemoryAccessViolation {
            int a = addresses[position];
            if (position % 4 == 0) {
                int value = position + 1;
                h.store(a, value); expected[a] = value;
            } else {
                int actual = h.load(a);
                if (actual != expected[a]) throw new AssertionError(name + " wrong value at " + position);
            }
            position++;
        }
    }
    static List<Workload> workloads() {
        List<Workload> result = new ArrayList<>(); int firstPage = 0, seed = 412;
        for (boolean random : new boolean[]{false, true})
            for (boolean large : new boolean[]{false, true})
                for (boolean longer : new boolean[]{false, true}) {
                    Workload w = new Workload(random, large, longer, firstPage, seed++);
                    result.add(w); firstPage += w.mappings.length;
                }
        return result;
    }
    static String cacheValues(Cache c) {
        return c == null ? ",0,0,0,0,0" : "," + CostModel.cache(c) + "," + c.cycles + "," + c.hits + "," + c.misses + "," + c.writebacks;
    }
    static void run(String config, String mode, List<Workload> jobs, long quantum) throws Exception {
        Hardware h = new Hardware(); long accesses = 0, dispatches = 0, maxSlice = 0, checksum = 0;
        Workload previous = null;
        boolean remaining;
        do {
            remaining = false;
            for (Workload w : jobs) {
                if (w.position == w.addresses.length) continue;
                remaining = true;
                // A sole runnable process keeps its mapping/caches across quantum boundaries.
                if (previous != w) { h.remap(w.mappings); previous = w; dispatches++; }
                long start = h.totalCycles();
                do { w.step(h); accesses++; }
                while (w.position < w.addresses.length && h.totalCycles() - start < quantum);
                maxSlice = Math.max(maxSlice, h.totalCycles() - start);
            }
        } while (remaining);
        // Include final drain so dirty data is not silently left uncharged.
        h.remap(new Mapping[0]);
        long measuredCycles = h.totalCycles();
        // Verify every physical working-set cell after draining; validation is outside measurement.
        for (Workload w : jobs) {
            for (int base = 0; base < w.expected.length; base += MemoryConfig.CACHE_LINE_SIZE) {
                int physical = w.mappings[base / Memory.BLOCK_SIZE].pAddress + base % Memory.BLOCK_SIZE;
                int[] values = h.memory.loadLine(physical);
                for (int j = 0; j < values.length; j++) {
                    if (values[j] != w.expected[base+j]) throw new AssertionError("Final memory mismatch " + w.name);
                    checksum += values[j];
                }
            }
        }
        // Remove only explicit verification reads from measurement counters.
        long verificationReads = 0;
        for (Workload w : jobs) verificationReads += w.expected.length / MemoryConfig.CACHE_LINE_SIZE;
        h.memory.reads -= verificationReads; h.memory.cycles -= verificationReads * 200;
        long design = CostModel.cache(h.l1) + CostModel.cache(h.l2) + CostModel.cache(h.l3) + CostModel.tlb();
        System.out.println(config + "," + mode + "," + quantum + "," + accesses + "," + dispatches + "," + maxSlice
            + cacheValues(h.l1) + cacheValues(h.l2) + cacheValues(h.l3)
            + "," + CostModel.tlb() + "," + h.tlbCycles + "," + h.tlbHits + "," + h.tlbMisses
            + "," + CostModel.memory() + "," + h.memory.cycles + "," + h.memory.reads + "," + h.memory.writes
            + "," + design + "," + (design + CostModel.memory()) + "," + measuredCycles
            + "," + String.format(Locale.ROOT, "%.6f", (double)measuredCycles / accesses) + "," + checksum);
    }
    public static void main(String[] args) throws Exception {
        String config = args.length == 0 ? "baseline" : args[0];
        long quantum = Long.getLong("mk.quantum", 20000L);
        if (quantum <= 0) throw new IllegalArgumentException("Positive quantum required");
        if (Integer.bitCount(MemoryConfig.CACHE_LINE_SIZE) != 1) throw new IllegalArgumentException("Power-of-two line required");
        System.out.println("config,workload,quantum_cycles,accesses,dispatches,max_slice_cycles,l1_transistors,l1_cycles,l1_hits,l1_misses,l1_writebacks,l2_transistors,l2_cycles,l2_hits,l2_misses,l2_writebacks,l3_transistors,l3_cycles,l3_hits,l3_misses,l3_writebacks,tlb_transistors,tlb_cycles,tlb_hits,tlb_misses,memory_transistors,memory_cycles,memory_reads,memory_writes,design_transistors,total_transistors,total_cycles,cycles_per_access,checksum");
        for (Workload w : workloads()) run(config, w.name, java.util.Collections.singletonList(w), quantum);
        run(config, "mixed_all_eight", workloads(), quantum);
    }
}
