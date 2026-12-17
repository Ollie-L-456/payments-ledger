package ledger.exceptions;

public class UnbalancedTransactionException extends LedgerException {
    public UnbalancedTransactionException(String message) {
        super(message);
    }
}
