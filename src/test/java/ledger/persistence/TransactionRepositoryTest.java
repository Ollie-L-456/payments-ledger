package ledger.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;

import jakarta.persistence.EntityManager;
import ledger.Entry;
import ledger.Money;
import ledger.Transaction;
import ledger.TransactionType;

@DataJpaTest
class TransactionRepositoryTest {

    @Autowired
    private TransactionRepository transactions;

    @Autowired
    private EntityManager entityManager;

    // Databases store time to the microsecond, so round to avoid false mismatches.
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    /** Builds a balanced transfer of 2500 from one account to another. */
    private static Transaction transfer(String key, UUID from, UUID to, Instant effectiveAt) {
        UUID id = UUID.randomUUID();
        return new Transaction(
                id,
                key,
                "Test transfer",
                TransactionType.TRANSFER,
                effectiveAt,
                List.of(
                        new Entry(UUID.randomUUID(), id, from, new Money(-2500, "GBP")),
                        new Entry(UUID.randomUUID(), id, to, new Money(2500, "GBP"))),
                null);
    }

    private void save(Transaction transaction) {
        transactions.save(TransactionEntity.fromDomain(transaction));
    }

    /** Sends pending saves to the database and forgets cached objects, so the next read really hits H2. */
    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void savedTransactionLoadsBackEqual() {
        Transaction transaction = transfer("key-1", UUID.randomUUID(), UUID.randomUUID(), NOW);
        save(transaction);
        flushAndClear();

        Transaction loaded = transactions.findById(transaction.id()).orElseThrow().toDomain();

        assertEquals(transaction, loaded);
    }

    @Test
    void findByIdempotencyKeyFindsTheRightTransaction() {
        Transaction transaction = transfer("key-1", UUID.randomUUID(), UUID.randomUUID(), NOW);
        save(transaction);
        save(transfer("key-2", UUID.randomUUID(), UUID.randomUUID(), NOW));
        flushAndClear();

        assertEquals(transaction.id(), transactions.findByIdempotencyKey("key-1").orElseThrow().toDomain().id());
        assertTrue(transactions.findByIdempotencyKey("unknown").isEmpty());
    }

    @Test
    void duplicateIdempotencyKeyIsRejectedByTheDatabase() {
        save(transfer("same-key", UUID.randomUUID(), UUID.randomUUID(), NOW));
        flushAndClear();

        assertThrows(DataIntegrityViolationException.class, () -> transactions.saveAndFlush(
                TransactionEntity.fromDomain(transfer("same-key", UUID.randomUUID(), UUID.randomUUID(), NOW))));
    }

    @Test
    void findByReversesIdAndTypeOnlyFindsFullReversals() {
        Transaction original = transfer("original", UUID.randomUUID(), UUID.randomUUID(), NOW);
        save(original);
        UUID partialId = UUID.randomUUID();
        save(new Transaction(partialId, "partial", "Partial refund", TransactionType.PARTIAL_REFUND, NOW,
                List.of(
                        new Entry(UUID.randomUUID(), partialId, UUID.randomUUID(), new Money(-100, "GBP")),
                        new Entry(UUID.randomUUID(), partialId, UUID.randomUUID(), new Money(100, "GBP"))),
                original.id()));
        flushAndClear();

        assertTrue(transactions.findByReversesIdAndType(original.id(), TransactionType.REVERSAL).isEmpty());
        assertEquals(partialId, transactions
                .findByReversesIdAndType(original.id(), TransactionType.PARTIAL_REFUND).orElseThrow().toDomain().id());
    }

    @Test
    void sumIsZeroForAccountWithNoEntries() {
        assertEquals(0, transactions.sumAmountForAccount(UUID.randomUUID(), NOW));
    }

    @Test
    void sumIncludesTransactionExactlyAtAsOfButNotAfter() {
        UUID account = UUID.randomUUID();
        save(transfer("before", UUID.randomUUID(), account, NOW.minusSeconds(60)));
        save(transfer("exactly", UUID.randomUUID(), account, NOW));
        save(transfer("after", UUID.randomUUID(), account, NOW.plusSeconds(1)));
        flushAndClear();

        assertEquals(5000, transactions.sumAmountForAccount(account, NOW));
    }

    @Test
    void sumOnlyCountsTheRequestedAccount() {
        UUID from = UUID.randomUUID();
        UUID to = UUID.randomUUID();
        save(transfer("key-1", from, to, NOW));
        flushAndClear();

        assertEquals(-2500, transactions.sumAmountForAccount(from, NOW));
        assertEquals(2500, transactions.sumAmountForAccount(to, NOW));
    }

    @Test
    void betweenExcludesBothBoundariesAndSortsByTime() {
        UUID account = UUID.randomUUID();
        Instant from = NOW;
        Instant to = NOW.plusSeconds(100);
        save(transfer("at-from", UUID.randomUUID(), account, from));
        Transaction later = transfer("later", UUID.randomUUID(), account, NOW.plusSeconds(50));
        save(later);
        Transaction earlier = transfer("earlier", UUID.randomUUID(), account, NOW.plusSeconds(10));
        save(earlier);
        save(transfer("at-to", UUID.randomUUID(), account, to));
        flushAndClear();

        List<UUID> ids = transactions.findWithEntriesForAccountBetween(account, from, to).stream()
                .map(entity -> entity.toDomain().id())
                .toList();

        assertEquals(List.of(earlier.id(), later.id()), ids);
    }

    @Test
    void betweenReturnsEachTransactionOnceEvenWithTwoEntriesOnTheAccount() {
        UUID account = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        save(new Transaction(id, "self", "Two entries on one account", TransactionType.ADJUSTMENT, NOW.plusSeconds(5),
                List.of(
                        new Entry(UUID.randomUUID(), id, account, new Money(-100, "GBP")),
                        new Entry(UUID.randomUUID(), id, account, new Money(100, "GBP"))),
                null));
        flushAndClear();

        List<TransactionEntity> found = transactions.findWithEntriesForAccountBetween(
                account, NOW, NOW.plusSeconds(100));

        assertEquals(1, found.size());
    }
}
