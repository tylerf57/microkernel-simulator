public enum DiskMessageTypes {
    Read, Write, GetSize, ReadResult, SizeResult, Error;
    public int code() { return 200 + ordinal(); }
}
