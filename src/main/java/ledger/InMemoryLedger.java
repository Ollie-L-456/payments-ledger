package ledger;

import java.util.Map;
import java.util.HashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;
import java.util.Optional;
import java.util.Collection;

import java.time.Instant;

import ledger.exceptions.AccountNotFoundException;
import ledger.exceptions.TransactionNotFoundException;
import ledger.exceptions.CurrencyMismatchException;
import ledger.exceptions.InsufficientFundsException;
import ledger.exceptions.UnbalancedTransactionException;
import ledger.exceptions.IdempotencyConflictException;
import ledger.exceptions.ValidationException;
import ledger.exceptions.AccountNotActiveException;

public class InMemoryLedger implements ILedger{
    private final Map<UUID, Account> accounts = new HashMap<>();
    private final Map<UUID, Transaction> transactions = new HashMap<>();
    private final Map<String, Transaction> transactionsByIdempotencyKey = new HashMap<>();
    private final Map<String, PostTransactionRequest> requestByIdempotencyKey = new HashMap<>();
    private final Map<UUID, List<Entry>> accountEntries = new HashMap<>();

    @Override
    public synchronized Account createAccount(String name, AccountType type, String currency) {
        Account account = new Account(UUID.randomUUID(), name, type, currency, Instant.now(), AccountStatus.ACTIVE);
        addAccount(account);
        return account;
    }

    @Override
    public synchronized Account getAccount(UUID accountId) {
        return findAccount(accountId);
    }

    private void addAccount(Account account) {
        accounts.put(account.id(), account);
        accountEntries.put(account.id(), new ArrayList<Entry>());
    }

    private void addTransaction(Transaction transaction) {
        transactions.put(transaction.id(), transaction);
        transactionsByIdempotencyKey.put(transaction.idempotencyKey(), transaction);
        for (Entry entry: transaction.entries()) {
            accountEntries.get(entry.accountId()).add(entry);
        }
    }

    @Override
    public synchronized Transaction postTransaction(PostTransactionRequest request) {
        Transaction existing = transactionsByIdempotencyKey.get(request.idempotencyKey());
        if (existing != null) {
            if (!request.equals(requestByIdempotencyKey.get(request.idempotencyKey()))) {
                throw new IdempotencyConflictException("Idempotency key " + request.idempotencyKey() + " was already used for a different transaction");
            }
            return existing;
        }

        if (request.effectiveAt() != null && request.type() != TransactionType.ADJUSTMENT) {
            throw new ValidationException("Only adjustments can set effectiveAt; other transactions are posted now");
        }

        if (request.reversesId() != null && !transactions.containsKey(request.reversesId())) {
            throw new TransactionNotFoundException("Transaction (" + request.reversesId() + ") cannot be found.");
        }

        UUID transactionId = UUID.randomUUID();
        List<Entry> entries = new ArrayList<>();
        for (EntryRequest eRequest: request.entries()) {
            String currency = findAccount(eRequest.accountId()).currency();
            Entry entry = new Entry(UUID.randomUUID(), transactionId, eRequest.accountId(), new Money(eRequest.amount(), currency));
            entries.add(entry);
        }
        checkAccountActive(entries);
        checkBalanced(entries);
        checkSufficientFunds(entries);

        Transaction transaction = new Transaction(transactionId, request.idempotencyKey(), request.description(), request.type(), ((request.effectiveAt() != null) ? request.effectiveAt() : Instant.now()), entries, request.reversesId());
        addTransaction(transaction);
        requestByIdempotencyKey.put(request.idempotencyKey(), request);
        return transaction;
    }

    @Override
    public synchronized Transaction reverseTransaction(UUID transactionId, String idempotencyKey) {
        Transaction existing = transactionsByIdempotencyKey.get(idempotencyKey);
        if (existing != null) {
            if (existing.type() != TransactionType.REVERSAL || !transactionId.equals(existing.reversesId())) {
                throw new IdempotencyConflictException(
                        "Idempotency key " + idempotencyKey + " was already used for a different request");
            }
            return existing;
        }
        for (Transaction transaction: transactions.values()) {
            if (transaction.type() == TransactionType.REVERSAL && transactionId.equals(transaction.reversesId())) return transaction;
        }

        Transaction transaction = transactions.get(transactionId);
        if (transaction == null) throw new TransactionNotFoundException("Transaction (" + transactionId + ") cannot be found.");

        UUID reverseId = UUID.randomUUID();
        List<Entry> entries = new ArrayList<>();
        for (Entry entry: transaction.entries()) {
            Money reverseBalance = new Money(-entry.amount().amount(), entry.amount().currency());
            Entry reverseEntry = new Entry(UUID.randomUUID(), reverseId, entry.accountId(), reverseBalance);
            entries.add(reverseEntry);
        }
        checkAccountActive(entries);
        checkBalanced(entries);
        checkSufficientFunds(entries);

        String description = "Reversal of: " + transactionId + " (" + transaction.description() + ")";
        Transaction reverse = new Transaction(reverseId, idempotencyKey, description, TransactionType.REVERSAL, Instant.now(), entries, transactionId);
        addTransaction(reverse);
        return reverse;
    }

    private void checkBalanced(List<Entry> entries) {
        if (entries.size() < 2) {
            throw new UnbalancedTransactionException("A transaction needs at least two entries");
        }
        Map<String, Long> totalByCurrency = new HashMap<>();
        for (Entry entry: entries) {
            totalByCurrency.merge(entry.amount().currency(), entry.amount().amount(), Long::sum);
        }
        for (Map.Entry<String, Long> total: totalByCurrency.entrySet()) {
            if (total.getValue() != 0) {
                throw new UnbalancedTransactionException(
                        total.getKey() + " entries sum to " + total.getValue() + ", not 0");
            }
        }
    }

    /**
     *  Customers (LIABILITY accounts) can't spend more than they hold: rejects the transaction.
     *  If any customer's balance would go below zero, Business accounts aren't limited
     */
    private void checkSufficientFunds(List<Entry> entries) {
        Map<UUID, Long> changeByAccount = new HashMap<>();
        for (Entry entry: entries) {
            changeByAccount.merge(entry.accountId(), entry.amount().amount(), Long::sum);
        }

        for (Map.Entry<UUID, Long> change: changeByAccount.entrySet()) {
            Account account = findAccount(change.getKey());
            if (account.type() != AccountType.LIABILITY) { // only customer accounts have an overdraft limit
                continue;
            }
            long after = account.type().toNormalBalance(sumEntries(account.id(), Instant.MAX) + change.getValue());
            if (after < 0) {
                throw new InsufficientFundsException("Insufficient funds in account " + account.id());
            }
        }
    }

    @Override
    public synchronized Money getBalance(UUID accountId) {
        Account account = findAccount(accountId);
        Money balance = new Money(account.type().toNormalBalance(sumEntries(accountId, Instant.MAX)), account.currency());
        return balance;
    }

    private Account findAccount(UUID accountId) {
        if (accounts.get(accountId) == null) throw new AccountNotFoundException("Cannot find Account: " + accountId);
        else {
            return accounts.get(accountId);
        }
    }

    @Override
    public synchronized Money getBalanceAsOf (UUID accountId, Instant asOf) {
        Account account = findAccount(accountId);
        Money balance = new Money(account.type().toNormalBalance(sumEntries(accountId, asOf)), account.currency());
        return balance;
    }

    private long sumEntries(UUID accountId, Instant asOf) {
        long total = 0;
        for (Entry entry: accountEntries.get(accountId)) {
            Transaction transaction = transactions.get(entry.transactionId());

            if (!transaction.effectiveAt().isAfter(asOf)) {
                total += entry.amount().amount();
            }
        }
        return total;
    }

    @Override
    public synchronized Optional<Transaction> getTransaction(UUID transactionId) {
        return Optional.ofNullable(transactions.get(transactionId));
    }

    @Override
    public synchronized List<Entry> getEntries(UUID accountId, Instant from, Instant to) {
        List<Entry> entries = new ArrayList<>();
        findAccount(accountId);

        for (Entry entry: accountEntries.get(accountId)) {
            Transaction transaction = transactions.get(entry.transactionId());

            if (transaction.effectiveAt().isBefore(to) && transaction.effectiveAt().isAfter(from)) {
                entries.add(entry);
            }
        }
        return entries;
    }

    @Override
    public synchronized Account freezeAccount(UUID accountId) {
        Account account = findAccount(accountId);
        if (account.status() == AccountStatus.CLOSED) throw new ValidationException("Cannot freeze a closed account");
        return withStatus(account, AccountStatus.FROZEN);
    }

    @Override
    public synchronized Account unfreezeAccount(UUID accountId) {
        Account account = findAccount(accountId);
        if (account.status() == AccountStatus.CLOSED) throw new ValidationException("Cannot reopen a closed account");
        return withStatus(account, AccountStatus.ACTIVE);
    }

    @Override
    public synchronized Account closeAccount(UUID accountId) {
        Account account = findAccount(accountId);
        if (account.status() == AccountStatus.CLOSED) throw new ValidationException("Account is already closed.");
        if (getBalance(accountId).amount() != 0) throw new ValidationException("Cannot close an account with a nonzero balance");
        return withStatus(account, AccountStatus.CLOSED);
    }

    private Account withStatus(Account account, AccountStatus status) {
        Account updated = new Account(account.id(), account.name(), account.type(),
                account.currency(), account.createdAt(), status);
        accounts.put(updated.id(), updated);
        return updated;
    }

    private void checkAccountActive(List<Entry> entries) {
        for (Entry entry: entries) {
            Account account = findAccount(entry.accountId());
            if (account.status() != AccountStatus.ACTIVE) {
                throw new AccountNotActiveException("Account " + account.id() + " is " + account.status());
            }
        }
    }
}