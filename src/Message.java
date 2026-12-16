/** Immutable envelope. The sender is assigned by the sending process. */
public final class Message {
    public final int sender, receiver, type;
    public final Object data;
    public final long requestId;
    public Message(int receiver, int type, Object data) { this(receiver, type, data, 0); }
    public Message(int receiver, int type, Object data, long requestId) { this(-1, receiver, type, data, requestId); }
    private Message(int sender, int receiver, int type, Object data, long requestId) {
        this.sender = sender; this.receiver = receiver; this.type = type; this.data = data; this.requestId = requestId;
    }
    Message from(int pid) { return new Message(pid, receiver, type, data, requestId); }
}
