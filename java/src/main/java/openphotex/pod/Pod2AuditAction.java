package openphotex.pod;

/** What a POD2 audit record says happened to an entry. {@link #code()} is the stored value. */
public enum Pod2AuditAction {
    ADD("add"),
    REMOVE("remove"),
    CHANGE("change");

    private final String text;

    Pod2AuditAction(String text) {
        this.text = text;
    }

    public int code() {
        return ordinal();
    }

    /** The action of a stored code, or null for one not seen in any archive. */
    public static Pod2AuditAction of(long code) {
        return code >= 0 && code < values().length ? values()[(int) code] : null;
    }

    @Override
    public String toString() {
        return text;
    }
}
