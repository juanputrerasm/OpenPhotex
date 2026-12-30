package openphotex;

/**
 * Data that cannot be read or written. {@link #code()} is the same stable identifier the TypeScript library reports:
 * the error's own code ({@code BAD_ENTRY_NAME}...), or {@code RangeError} or {@code Error} where it has none.
 */
public class OpenPhotexException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final String code;

    public OpenPhotexException(String code, String message) {
        super(message);
        this.code = code;
    }

    /** A plain {@code Error} of the TypeScript library. */
    public static OpenPhotexException error(String message) {
        return new OpenPhotexException("Error", message);
    }

    /** A {@code RangeError}: a value or an offset outside what the data can hold. */
    public static OpenPhotexException range(String message) {
        return new OpenPhotexException("RangeError", message);
    }

    public String code() {
        return code;
    }
}
