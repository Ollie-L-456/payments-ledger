package ledger.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import ledger.Account;
import ledger.AccountStatus;
import ledger.AccountType;

class AccountEntityTest {

    @Test
    void roundTripPreservesAllFields() {
        Account account = new Account(
                UUID.randomUUID(),
                "Customer wallet",
                AccountType.LIABILITY,
                "GBP",
                Instant.now(),
                AccountStatus.FROZEN);

        Account result = AccountEntity.fromDomain(account).toDomain();

        assertEquals(account, result);
    }

    @Test
    void setStatusChangesStatusOnly() {
        Account account = new Account(
                UUID.randomUUID(),
                "Customer wallet",
                AccountType.LIABILITY,
                "GBP",
                Instant.now(),
                AccountStatus.ACTIVE);

        AccountEntity entity = AccountEntity.fromDomain(account);
        entity.setStatus(AccountStatus.CLOSED);
        Account result = entity.toDomain();

        assertEquals(AccountStatus.CLOSED, result.status());
        assertEquals(account.id(), result.id());
        assertEquals(account.name(), result.name());
        assertEquals(account.createdAt(), result.createdAt());
    }
}
