package ledger.persistence;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.transaction.annotation.Transactional;

import ledger.Account;
import ledger.AccountStatus;
import ledger.AccountType;
import ledger.Entry;
import ledger.EntryRequest;
import ledger.ILedger;
import ledger.Money;
import ledger.PostTransactionRequest;
import ledger.Transaction;
import ledger.TransactionType;
import ledger.exceptions.AccountNotActiveException;
import ledger.exceptions.AccountNotFoundException;
import ledger.exceptions.IdempotencyConflictException;
import ledger.exceptions.InsufficientFundsException;
import ledger.exceptions.TransactionNotFoundException;
import ledger.exceptions.UnbalancedTransactionException;
import ledger.exceptions.ValidationException;

@Transactional
public class JpaLedger implements ILedger {
    private final AccountRepository accounts;
    private final TransactionRepository transactions;

    private static final Instant FAR_FUTURE = Instant.parse("9999-12-31T23:59:59Z");

    public JpaLedger(AccountRepository accounts, TransactionRepository transactions) {
        this.accounts = accounts;
        this.transactions = transactions;
    }

    /** The current time, rounded to what the database can store. */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    // ---------- Group A: accounts ----------

    private AccountEntity findAccountEntity(UUID accountId) {
        return accounts.findById(accountId)
                .orElseThrow(() -> new AccountNotFoundException("Cannot find Account: " + accountId));
    }

    private Account findAccount(UUID accountId) {
        return findAccountEntity(accountId).toDomain();
    }

    @Override
    public Account createAccount(String name, AccountType type, String currency) {
        Account account = new Account(UUID.randomUUID(), name, type, currency, now(), AccountStatus.ACTIVE);
        accounts.save(AccountEntity.fromDomain(account));
        return account;
    }

    @Override
    public Account getAccount(UUID accountId) {
        return findAccount(accountId);
    }

    @Override
    public Account freezeAccount(UUID accountId) {
        Account account = findAccount(accountId);
        if (account.status() == AccountStatus.CLOSED) throw new ValidationException("Cannot freeze a closed account");
        return withStatus(accountId, AccountStatus.FROZEN);
    }

    @Override
    public Account unfreezeAccount(UUID accountId) {
        Account account = findAccount(accountId);
        if (account.status() == AccountStatus.CLOSED) throw new ValidationException("Cannot reopen a closed account");
        return withStatus(accountId, AccountStatus.ACTIVE);
    }

    @Override
    public Account closeAccount(UUID accountId) {
        Account account = findAccount(accountId);
        if (account.status() == AccountStatus.CLOSED) throw new ValidationException("Account is already closed.");
        if (getBalance(accountId).amount() != 0) throw new ValidationException("Cannot close an account with a nonzero balance");
        return withStatus(accountId, AccountStatus.CLOSED);
    }

    private Account withStatus(UUID accountId, AccountStatus status) {
        AccountEntity entity = findAccountEntity(accountId);
        entity.setStatus(status);
        accounts.save(entity);
        return entity.toDomain();
    }

    // ---------- Group B: reading  ----------

    private long sumEntries(UUID accountId, Instant asOf) {
        return transactions.sumAmountForAccount(accountId, asOf);
    }

    @Override
    public Money getBalance(UUID accountId) {
        return getBalanceAsOf(accountId, FAR_FUTURE);
    }

    @Override
    public Money getBalanceAsOf(UUID accountId, Instant asOf) {
        Account account = findAccount(accountId);
        return new Money(account.type().toNormalBalance(sumEntries(accountId, asOf)), account.currency());
    }

    @Override
    public Optional<Transaction> getTransaction(UUID transactionId) {
        return transactions.findById(transactionId).map(TransactionEntity::toDomain);
    }

    @Override
    public List<Entry> getEntries(UUID accountId, Instant from, Instant to) {
        findAccount(accountId); // throws if the account doesn't exist
        List<Entry> result = new ArrayList<>();
        for (TransactionEntity entity : transactions.findWithEntriesForAccountBetween(accountId, from, to)) {
            for (Entry entry : entity.toDomain().entries()) {
                if (entry.accountId().equals(accountId)) {
                    result.add(entry);
                }
            }
        }
        return result;
    }

    // ---------- Group C: posting ----------

    @Override
    public Transaction postTransaction(PostTransactionRequest request) {
        Optional<TransactionEntity> existing = transactions.findByIdempotencyKey(request.idempotencyKey());
        if (existing.isPresent()) {
            Transaction original = existing.get().toDomain();
            if (!sameRequest(request, original)) {
                throw new IdempotencyConflictException("Idempotency key " + request.idempotencyKey() + " was already used for a different transaction");
            }
            return original;
        }

        if (request.effectiveAt() != null && request.type() != TransactionType.ADJUSTMENT) {
            throw new ValidationException("Only adjustments can set effectiveAt; other transactions are posted now");
        }

        if (request.reversesId() != null && !transactions.existsById(request.reversesId())) {
            throw new TransactionNotFoundException("Transaction (" + request.reversesId() + ") cannot be found.");
        }

        UUID transactionId = UUID.randomUUID();
        List<Entry> entries = new ArrayList<>();
        for (EntryRequest eRequest : request.entries()) {
            String currency = findAccount(eRequest.accountId()).currency();
            entries.add(new Entry(UUID.randomUUID(), transactionId, eRequest.accountId(), new Money(eRequest.amount(), currency)));
        }
        checkAccountActive(entries);
        checkBalanced(entries);
        checkSufficientFunds(entries);

        Instant effectiveAt = (request.effectiveAt() != null) ? round(request.effectiveAt()) : now();
        Transaction transaction = new Transaction(transactionId, request.idempotencyKey(), request.description(),
                request.type(), effectiveAt, entries, request.reversesId());
        transactions.save(TransactionEntity.fromDomain(transaction));
        return transaction;
    }

    /** True if a retried request asks for the same thing as the transaction already stored under its key. */
    private boolean sameRequest(PostTransactionRequest request, Transaction existing) {
        if (request.type() != existing.type()
                || !Objects.equals(request.description(), existing.description())
                || !Objects.equals(request.reversesId(), existing.reversesId())) {
            return false;
        }
        // If the request didn't set a time, the stored one was "now" and can't be compared.
        if (request.effectiveAt() != null && !round(request.effectiveAt()).equals(existing.effectiveAt())) {
            return false;
        }
        if (request.entries().size() != existing.entries().size()) {
            return false;
        }
        for (int i = 0; i < request.entries().size(); i++) {
            EntryRequest asked = request.entries().get(i);
            Entry stored = existing.entries().get(i);
            if (!asked.accountId().equals(stored.accountId()) || asked.amount() != stored.amount().amount()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public Transaction reverseTransaction(UUID transactionId, String idempotencyKey) {
        Optional<TransactionEntity> existing = transactions.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            Transaction original = existing.get().toDomain();
            if (original.type() != TransactionType.REVERSAL || !transactionId.equals(original.reversesId())) {
                throw new IdempotencyConflictException(
                        "Idempotency key " + idempotencyKey + " was already used for a different request");
            }
            return original;
        }

        Optional<TransactionEntity> alreadyReversed =
                transactions.findByReversesIdAndType(transactionId, TransactionType.REVERSAL);
        if (alreadyReversed.isPresent()) {
            return alreadyReversed.get().toDomain();
        }

        Transaction transaction = transactions.findById(transactionId)
                .map(TransactionEntity::toDomain)
                .orElseThrow(() -> new TransactionNotFoundException("Transaction (" + transactionId + ") cannot be found."));

        UUID reverseId = UUID.randomUUID();
        List<Entry> entries = new ArrayList<>();
        for (Entry entry : transaction.entries()) {
            Money reverseBalance = new Money(-entry.amount().amount(), entry.amount().currency());
            entries.add(new Entry(UUID.randomUUID(), reverseId, entry.accountId(), reverseBalance));
        }
        checkAccountActive(entries);
        checkBalanced(entries);
        checkSufficientFunds(entries);

        String description = "Reversal of: " + transactionId + " (" + transaction.description() + ")";
        Transaction reverse = new Transaction(reverseId, idempotencyKey, description, TransactionType.REVERSAL,
                now(), entries, transactionId);
        transactions.save(TransactionEntity.fromDomain(reverse));
        return reverse;
    }

    // ---------- Checks (same rules as InMemoryLedger) ----------

    private void checkBalanced(List<Entry> entries) {
        if (entries.size() < 2) {
            throw new UnbalancedTransactionException("A transaction needs at least two entries");
        }
        Map<String, Long> totalByCurrency = new HashMap<>();
        for (Entry entry : entries) {
            totalByCurrency.merge(entry.amount().currency(), entry.amount().amount(), Long::sum);
        }
        for (Map.Entry<String, Long> total : totalByCurrency.entrySet()) {
            if (total.getValue() != 0) {
                throw new UnbalancedTransactionException(
                        total.getKey() + " entries sum to " + total.getValue() + ", not 0");
            }
        }
    }

    /** Customers (LIABILITY accounts) can't go below zero; business accounts aren't limited. */
    private void checkSufficientFunds(List<Entry> entries) {
        Map<UUID, Long> changeByAccount = new HashMap<>();
        for (Entry entry : entries) {
            changeByAccount.merge(entry.accountId(), entry.amount().amount(), Long::sum);
        }
        for (Map.Entry<UUID, Long> change : changeByAccount.entrySet()) {
            Account account = findAccount(change.getKey());
            if (account.type() != AccountType.LIABILITY) {
                continue;
            }
            long after = account.type().toNormalBalance(sumEntries(account.id(), FAR_FUTURE) + change.getValue());
            if (after < 0) {
                throw new InsufficientFundsException("Insufficient funds in account " + account.id());
            }
        }
    }

    private void checkAccountActive(List<Entry> entries) {
        for (Entry entry : entries) {
            Account account = findAccount(entry.accountId());
            if (account.status() != AccountStatus.ACTIVE) {
                throw new AccountNotActiveException("Account " + account.id() + " is " + account.status());
            }
        }
    }

    private static Instant round(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}
