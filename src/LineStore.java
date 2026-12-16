/** Physical, cache-line-aligned transfers; implementations copy all arrays. */
interface LineStore {
    int[] loadLine(int baseAddress);
    void storeLine(int baseAddress, int[] value);
}
