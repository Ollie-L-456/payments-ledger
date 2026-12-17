package ledger.exceptions;

public class TransactionNotFoundException extends LedgerException {
    public TransactionNotFoundException(String message) {
        super(message);
    }
}