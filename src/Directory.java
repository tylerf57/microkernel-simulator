import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Directory extends FileSystemEntry {
    private final Map<String, FileSystemEntry> children = new LinkedHashMap<>();
    Directory(String name, Directory parent) { super(name, parent); }
    public List<FileSystemEntry> getEntries() {
        return Collections.unmodifiableList(new ArrayList<>(children.values()));
    }
    FileSystemEntry child(String name) { return children.get(name); }
    void add(FileSystemEntry entry) { children.put(entry.getName(), entry); touch(); }
    void remove(String name) { children.remove(name); touch(); }
    boolean isEmpty() { return children.isEmpty(); }
    @Override public String listing() { return "DIRECTORY | " + metadata(); }
}
