package ledger.exceptions;

/** Base type for all ledger errors, so callers can catch them in one place. */
public class LedgerException extends RuntimeException {
    public LedgerException(String message) {
        super(message);
    }
}
