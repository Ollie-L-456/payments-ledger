package ledger.exceptions;

public class AccountNotFoundException extends LedgerException {
    public AccountNotFoundException(String message) {
        super(message);
    }
}
