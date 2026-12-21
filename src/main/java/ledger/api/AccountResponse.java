package ledger.api;

import java.util.UUID;

import ledger.Account;
import ledger.AccountStatus;
import ledger.AccountType;
import ledger.Money;

public record AccountResponse(
        UUID id,
        String name,
        AccountType type,
        AccountStatus status,
        Money balance) {

    public static AccountResponse from(Account account, Money balance) {
        return new AccountResponse(account.id(), account.name(), account.type(), account.status(), balance);
    }
}
