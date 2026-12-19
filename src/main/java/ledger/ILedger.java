package ledger;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import ledger.exceptions.AccountNotFoundException;
import ledger.exceptions.CurrencyMismatchException;
import ledger.exceptions.InsufficientFundsException;
import ledger.exceptions.UnbalancedTransactionException;
import ledger.exceptions.IdempotencyConflictException;

/**
 * A double-entry ledger. This is the only way money moves.
 * Entries are append-only: mistakes are corrected by reversing, never by editing.
 */
public interface ILedger {

    Account createAccount(String name, AccountType type, String currency);

    Account getAccount(UUID accountId);

    /**
     * Atomically posts a balanced transaction.
     * Idempotent: posting the same idempotencyKey again returns the original transaction.
     *
     * @throws UnbalancedTransactionException if entries don't sum to zero per currency
     * @throws AccountNotFoundException if an account id is unknown
     * @throws CurrencyMismatchException if an entry's currency differs from its account's
     * @throws InsufficientFundsException if an account would go below its allowed minimum
     * @throws IdempotencyConflictException if the idempotency key was already used for a different request
     */
    Transaction postTransaction(PostTransactionRequest request);

    /** Posts a new transaction that exactly offsets the original. Never edits or deletes.
     *  @throws IdempotencyConflictException if the key is used for a different transaction
     */
    Transaction reverseTransaction(UUID transactionId, String idempotencyKey);

    Money getBalance(UUID accountId);

    Money getBalanceAsOf(UUID accountId, Instant asOf);

    Optional<Transaction> getTransaction(UUID transactionId);

    List<Entry> getEntries(UUID accountId, Instant from, Instant to);
}
