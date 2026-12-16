/** Page-aligned virtual and physical BASE addresses (integer units). */
public final class Mapping {
    public final int vAddress, pAddress;
    public Mapping(int vAddress, int pAddress) { this.vAddress = vAddress; this.pAddress = pAddress; }
}
