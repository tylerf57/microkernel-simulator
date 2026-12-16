/** Structured error payload; the envelope preserves the request's correlation ID. */
public final class ServiceError {
    public enum Code {
        INVALID_REQUEST, OUT_OF_RANGE, IO_ERROR, INVALID_PATH, NOT_FOUND,
        NOT_DIRECTORY, IS_DIRECTORY, ALREADY_EXISTS, DIRECTORY_NOT_EMPTY, ROOT_PROTECTED
    }
    public final Code code;
    public final String description;
    public ServiceError(Code code, String description) {
        this.code = code; this.description = description;
    }
    @Override public String toString() { return code + ": " + description; }
}
