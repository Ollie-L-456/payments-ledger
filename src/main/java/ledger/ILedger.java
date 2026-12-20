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
import ledger.exceptions.AccountNotActiveException;
import ledger.exceptions.ValidationException;
import ledger.exceptions.TransactionNotFoundException;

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
     * If the request has a reversesId, the new transaction is linked to that earlier transaction.
     *
     * @throws UnbalancedTransactionException if entries don't sum to zero per currency
     * @throws AccountNotFoundException if an account id is unknown
     * @throws CurrencyMismatchException if an entry's currency differs from its account's
     * @throws InsufficientFundsException if an account would go below its allowed minimum
     * @throws IdempotencyConflictException if the idempotency key was already used for a different request
     * @throws ValidationException if a transaction uses effective at and the transaction type is not an "Adjustment"
     * @throws AccountNotActiveException if the account is not active.
     * @throws TransactionNotFoundException if reversesId names a transaction that doesn't exist
     */
    Transaction postTransaction(PostTransactionRequest request);

    /** Posts a new transaction that exactly offsets the original. Never edits or deletes.
     *  @throws IdempotencyConflictException if the key is used for a different transaction
     * @throws AccountNotActiveException if the account is not active.
     */
    Transaction reverseTransaction(UUID transactionId, String idempotencyKey);

    Money getBalance(UUID accountId);

    Money getBalanceAsOf(UUID accountId, Instant asOf);

    Optional<Transaction> getTransaction(UUID transactionId);

    List<Entry> getEntries(UUID accountId, Instant from, Instant to);

    /**
     * Stops all money moving into or out of the account. Balances and history stay readable.
     * @throws ValidationException if the account is closed
     */
    Account freezeAccount(UUID accountId);

    /**
     * Makes a frozen account active again.
     * @throws ValidationException if the account is closed (closing is permanent)
     */
    Account unfreezeAccount(UUID accountId);

    /**
     * @throws ValidationException if the account's balance is not zero or already closed.
     */
    Account closeAccount(UUID accountId);
}
