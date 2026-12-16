public final class PCB {
    public final Process process;
    public ProcessState state = ProcessState.RUNNABLE;
    final java.util.List<Allocation> allocations = new java.util.ArrayList<>();
    long nextVirtualAddress;
    Mapping[] mappings() {
        java.util.List<Mapping> result = new java.util.ArrayList<>();
        for (Allocation allocation : allocations) {
            int address = allocation.vAddress;
            for (int page : allocation.pages()) {
                result.add(new Mapping(address, page * Memory.BLOCK_SIZE));
                address += Memory.BLOCK_SIZE;
            }
        }
        return result.toArray(new Mapping[0]);
    }
    PCB(Process process) { this.process = process; }
}
