import java.time.Instant;

/** Common metadata for the in-memory File and Directory objects. */
public abstract class FileSystemEntry {
    private final String name;
    private final Instant creationDate;
    private Instant lastModifiedDate;
    final Directory parent;
    FileSystemEntry(String name, Directory parent) {
        this.name = name; this.parent = parent;
        creationDate = Instant.now(); lastModifiedDate = creationDate;
    }
    public final String getName() { return name; }
    public final Instant getCreationDate() { return creationDate; }
    public final Instant getLastModifiedDate() { return lastModifiedDate; }
    final void touch() { lastModifiedDate = Instant.now(); }
    public abstract String listing();
    final String metadata() {
        return "name=" + name + " | created=" + creationDate + " | modified=" + lastModifiedDate;
    }
}
