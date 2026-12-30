package openphotex.video;

import openphotex.OpenPhotexException;

/** Data that is not a readable Smacker film. Its code is {@code Error}, as the TypeScript's {@code SmkError} has none. */
public final class SmkException extends OpenPhotexException {
    private static final long serialVersionUID = 1L;

    public SmkException(String message) {
        super("Error", message);
    }
}
