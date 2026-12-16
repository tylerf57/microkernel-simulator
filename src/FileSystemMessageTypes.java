public enum FileSystemMessageTypes {
    SetDirectory, AddFile, AddDirectory, RemoveFile, RemoveDirectory,
    List, ReadFile, WriteFile, Entry, ListEnd, Data, Error;
    public int code() { return 300 + ordinal(); }
}
