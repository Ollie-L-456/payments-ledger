package ledger.exceptions;

public class IdempotencyConflictException extends LedgerException {
    public IdempotencyConflictException(String message) {
        super(message);
    }
}