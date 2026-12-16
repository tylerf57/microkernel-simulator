import java.util.ArrayDeque;
/** Access only while holding Kernel.lock. Capacity zero means unbounded. */
public final class MessageQueue {
    private final ArrayDeque<Message> messages = new ArrayDeque<>();
    private final int capacity;
    public MessageQueue(int capacity) { this.capacity = capacity; }
    public boolean isEmpty() { return messages.isEmpty(); }
    public boolean isFull() { return capacity > 0 && messages.size() >= capacity; }
    public boolean offer(Message m) {
        if (isFull()) return false;
        messages.addLast(m); return true;
    }
    public Message peek() { return messages.peekFirst(); }
    public Message poll() { return messages.pollFirst(); }
}
