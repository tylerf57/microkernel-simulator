/** One malloc-style allocation may contain noncontiguous physical pages. */
public final class Allocation {
    public final int vAddress;
    private final int[] pages;
    public Allocation(int vAddress, int[] pages) { this.vAddress = vAddress; this.pages = pages.clone(); }
    public int[] pages() { return pages.clone(); }
}
