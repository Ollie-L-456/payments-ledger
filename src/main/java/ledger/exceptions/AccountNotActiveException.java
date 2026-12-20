package ledger.exceptions;

public class AccountNotActiveException extends LedgerException {
    public AccountNotActiveException(String message) {
        super(message);
    }
}