package openphotex.pod;

import openphotex.OpenPhotexException;

/**
 * Why a POD could not be read. Codes: {@code TOO_SMALL}, {@code BAD_ENTRY_COUNT}, {@code DIRECTORY_OUT_OF_BOUNDS},
 * {@code BAD_ENTRY_NAME}, {@code ENTRY_OUT_OF_BOUNDS}.
 */
public final class PodFormatException extends OpenPhotexException {
    private static final long serialVersionUID = 1L;

    private final Integer entryIndex;

    public PodFormatException(String code, String message) {
        this(code, message, null);
    }

    public PodFormatException(String code, String message, Integer entryIndex) {
        super(code, message);
        this.entryIndex = entryIndex;
    }

    /** The directory index of the offending entry, or null when the error concerns none. */
    public Integer entryIndex() {
        return entryIndex;
    }
}
