package ledger.exceptions;

/** A request broke a business rule, e.g. a non-positive amount or a transfer to the same account. */
public class ValidationException extends LedgerException {
    public ValidationException(String message) {
        super(message);
    }
}
