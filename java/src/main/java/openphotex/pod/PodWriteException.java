package openphotex.pod;

import openphotex.OpenPhotexException;

/**
 * Why entries cannot be stored as a POD. Codes: {@code BAD_ENTRY_COUNT}, {@code BAD_NAME}, {@code NAME_TOO_LONG},
 * {@code DUPLICATE_NAME}, {@code BAD_PALETTE}, {@code BAD_TEXT}, {@code TOO_LARGE}.
 */
public final class PodWriteException extends OpenPhotexException {
    private static final long serialVersionUID = 1L;

    private final Integer entryIndex;

    public PodWriteException(String code, String message, Integer entryIndex) {
        super(code, message);
        this.entryIndex = entryIndex;
    }

    /** The index of the offending entry, or null when the error concerns none. */
    public Integer entryIndex() {
        return entryIndex;
    }
}
