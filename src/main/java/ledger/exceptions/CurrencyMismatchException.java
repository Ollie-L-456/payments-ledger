package ledger.exceptions;

public class CurrencyMismatchException extends LedgerException {
    public CurrencyMismatchException(String message) {
        super(message);
    }
}
