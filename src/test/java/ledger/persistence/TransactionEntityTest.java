package ledger.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import ledger.Entry;
import ledger.Money;
import ledger.Transaction;
import ledger.TransactionType;

class TransactionEntityTest {

    private static Transaction transfer(UUID transactionId, UUID reversesId) {
        UUID from = UUID.randomUUID();
        UUID to = UUID.randomUUID();
        return new Transaction(
                transactionId,
                "key-" + UUID.randomUUID(),
                "Rent payment",
                reversesId == null ? TransactionType.TRANSFER : TransactionType.REVERSAL,
                Instant.now(),
                List.of(
                        new Entry(UUID.randomUUID(), transactionId, from, new Money(-2500, "GBP")),
                        new Entry(UUID.randomUUID(), transactionId, to, new Money(2500, "GBP"))),
                reversesId);
    }

    @Test
    void roundTripPreservesAllFieldsAndEntryOrder() {
        Transaction transaction = transfer(UUID.randomUUID(), null);

        Transaction result = TransactionEntity.fromDomain(transaction).toDomain();

        assertEquals(transaction, result);
        assertNull(result.reversesId());
    }

    @Test
    void roundTripPreservesReversesId() {
        UUID original = UUID.randomUUID();
        Transaction reversal = transfer(UUID.randomUUID(), original);

        Transaction result = TransactionEntity.fromDomain(reversal).toDomain();

        assertEquals(reversal, result);
        assertEquals(original, result.reversesId());
    }

    @Test
    void everyEntryGetsTheTransactionsId() {
        UUID transactionId = UUID.randomUUID();
        Transaction transaction = transfer(transactionId, null);

        Transaction result = TransactionEntity.fromDomain(transaction).toDomain();

        assertEquals(2, result.entries().size());
        for (Entry entry : result.entries()) {
            assertEquals(transactionId, entry.transactionId());
        }
    }

    @Test
    void roundTripAllowsNullDescription() {
        UUID transactionId = UUID.randomUUID();
        Transaction transaction = new Transaction(
                transactionId,
                "key-" + UUID.randomUUID(),
                null,
                TransactionType.DEPOSIT,
                Instant.now(),
                List.of(new Entry(UUID.randomUUID(), transactionId, UUID.randomUUID(), new Money(100, "USD"))),
                null);

        Transaction result = TransactionEntity.fromDomain(transaction).toDomain();

        assertEquals(transaction, result);
    }
}
