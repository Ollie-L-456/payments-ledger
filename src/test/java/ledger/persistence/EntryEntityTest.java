package ledger.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import ledger.Entry;
import ledger.Money;

class EntryEntityTest {

    @Test
    void roundTripPreservesDebit() {
        UUID transactionId = UUID.randomUUID();
        Entry entry = new Entry(
                UUID.randomUUID(),
                transactionId,
                UUID.randomUUID(),
                new Money(1050, "GBP"));

        Entry result = EntryEntity.fromDomain(entry).toDomain(transactionId);

        assertEquals(entry, result);
    }

    @Test
    void roundTripPreservesNegativeCredit() {
        UUID transactionId = UUID.randomUUID();
        Entry entry = new Entry(
                UUID.randomUUID(),
                transactionId,
                UUID.randomUUID(),
                new Money(-1050, "GBP"));

        Entry result = EntryEntity.fromDomain(entry).toDomain(transactionId);

        assertEquals(entry, result);
        assertEquals(-1050, result.amount().amount());
    }

    @Test
    void toDomainUsesTheGivenTransactionId() {
        Entry entry = new Entry(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new Money(500, "USD"));
        UUID otherTransactionId = UUID.randomUUID();

        Entry result = EntryEntity.fromDomain(entry).toDomain(otherTransactionId);

        assertEquals(otherTransactionId, result.transactionId());
    }
}
