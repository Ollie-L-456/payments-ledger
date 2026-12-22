package ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import ledger.exceptions.AccountNotActiveException;
import ledger.exceptions.AccountNotFoundException;
import ledger.exceptions.InsufficientFundsException;
import ledger.exceptions.TransactionNotFoundException;
import ledger.exceptions.UnbalancedTransactionException;
import ledger.exceptions.IdempotencyConflictException;
import ledger.exceptions.ValidationException;

public abstract class LedgerContractTest {

    private static final Instant JAN_1 = Instant.parse("2026-01-01T12:00:00Z");
    private static final Instant JAN_15 = Instant.parse("2026-01-15T12:00:00Z");
    private static final Instant FEB_1 = Instant.parse("2026-02-01T12:00:00Z");
    private static final Instant FEB_15 = Instant.parse("2026-02-15T12:00:00Z");
    private static final Instant MAR_1 = Instant.parse("2026-03-01T12:00:00Z");

    protected ILedger ledger;
    protected abstract ILedger createLedger();
    private Account bank;
    private Account alice;
    private Account bob;

    // Runs before every @Test, so each test starts with a fresh, empty ledger.
    @BeforeEach
    void setUp() {
        ledger = createLedger();
        bank = ledger.createAccount("Bank", AccountType.ASSET, "GBP");
        alice = ledger.createAccount("Alice", AccountType.LIABILITY, "GBP");
        bob = ledger.createAccount("Bob", AccountType.LIABILITY, "GBP");
    }

    // ---------- Helpers ----------

    // Posts the given entries with a fresh idempotency key and the given type. effectiveAt may be null (meaning "now").
    private Transaction post(Instant effectiveAt, TransactionType type, EntryRequest... entries) {
        return ledger.postTransaction(new PostTransactionRequest(
                type, UUID.randomUUID().toString(), "test", effectiveAt, List.of(entries)));
    }

    // Money arrives from outside: the bank's cash goes up (debit) and the business owes the customer (credit).
    private Transaction deposit(Account customer, long amount) {
        return post(null, TransactionType.DEPOSIT,
                new EntryRequest(bank.id(), amount),
                new EntryRequest(customer.id(), -amount));
    }

    // Inserts a deposit-shaped entry at a chosen time. Only ADJUSTMENTs may be backdated,
    // so this is how tests build up history.
    private Transaction depositAt(Account customer, long amount, Instant effectiveAt) {
        return post(effectiveAt, TransactionType.ADJUSTMENT,
                new EntryRequest(bank.id(), amount),
                new EntryRequest(customer.id(), -amount));
    }

    // One customer pays another: the payer is debited, the payee credited.
    private Transaction pay(Account from, Account to, long amount) {
        return post(null, TransactionType.TRANSFER,
                new EntryRequest(from.id(), amount),
                new EntryRequest(to.id(), -amount));
    }

    private static Money gbp(long amount) {
        return new Money(amount, "GBP");
    }

    // ---------- 1. Accounts and balances ----------

    // A freshly created account has no entries, so its balance is zero.
    @Test
    void newAccountHasZeroBalance() {
        assertEquals(gbp(0), ledger.getBalance(alice.id()));
    }

    // Asking for the balance of an id the ledger never created is an error, not a zero balance.
    @Test
    void unknownAccountThrows() {
        assertThrows(AccountNotFoundException.class, () -> ledger.getBalance(UUID.randomUUID()));
    }

    // A deposit shows as a positive balance for both the customer (LIABILITY) and the bank (ASSET),
    // which checks toNormalBalance flips the customer's raw credit.
    @Test
    void depositIncreasesCustomerAndBankBalance() {
        deposit(alice, 10000);

        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
        assertEquals(gbp(10000), ledger.getBalance(bank.id()));
    }

    // ---------- 2. Payments ----------

    // A payment takes money from the payer and gives the same amount to the payee.
    @Test
    void paymentMovesMoneyBetweenCustomers() {
        deposit(alice, 10000);

        pay(alice, bob, 3000);

        assertEquals(gbp(7000), ledger.getBalance(alice.id()));
        assertEquals(gbp(3000), ledger.getBalance(bob.id()));
    }

    // A transaction can touch more than two accounts: here a payment with a fee to the business.
    @Test
    void paymentWithFeeTouchesThreeAccounts() {
        Account fees = ledger.createAccount("Fees", AccountType.REVENUE, "GBP");
        deposit(alice, 10000);

        post(null, TransactionType.ADJUSTMENT,
                new EntryRequest(alice.id(), 3050),
                new EntryRequest(bob.id(), -3000),
                new EntryRequest(fees.id(), -50));

        assertEquals(gbp(6950), ledger.getBalance(alice.id()));
        assertEquals(gbp(3000), ledger.getBalance(bob.id()));
        assertEquals(gbp(50), ledger.getBalance(fees.id()));
    }

    // ---------- 3. Validation ----------

    // Entries that don't sum to zero would create or destroy money, so they're rejected.
    @Test
    void unbalancedTransactionIsRejected() {
        assertThrows(UnbalancedTransactionException.class, () -> post(null, TransactionType.ADJUSTMENT,
                new EntryRequest(bank.id(), 1000),
                new EntryRequest(alice.id(), -500)));
    }

    // A single entry can never balance with anything.
    @Test
    void singleEntryIsRejected() {
        assertThrows(UnbalancedTransactionException.class, () -> post(null, TransactionType.ADJUSTMENT,
                new EntryRequest(bank.id(), 500)));
    }

    // Every entry must point at an account that exists.
    @Test
    void unknownAccountInEntryIsRejected() {
        assertThrows(AccountNotFoundException.class, () -> post(null, TransactionType.ADJUSTMENT,
                new EntryRequest(bank.id(), 500),
                new EntryRequest(UUID.randomUUID(), -500)));
    }

    // A customer can't spend more than they hold.
    @Test
    void overspendingIsRejected() {
        deposit(alice, 5000);

        assertThrows(InsufficientFundsException.class, () -> pay(alice, bob, 6000));
    }

    // Spending exactly the balance is allowed and leaves zero (the boundary of the funds check).
    @Test
    void spendingExactBalanceIsAllowed() {
        deposit(alice, 5000);

        pay(alice, bob, 5000);

        assertEquals(gbp(0), ledger.getBalance(alice.id()));
        assertEquals(gbp(5000), ledger.getBalance(bob.id()));
    }

    // A rejected transaction must leave no trace: nothing is half-written.
    @Test
    void rejectedTransactionChangesNothing() {
        deposit(alice, 5000);

        assertThrows(InsufficientFundsException.class, () -> pay(alice, bob, 6000));

        assertEquals(gbp(5000), ledger.getBalance(alice.id()));
        assertEquals(gbp(0), ledger.getBalance(bob.id()));
    }

    // Only customer (LIABILITY) accounts have an overdraft limit; business accounts can go negative.
    @Test
    void businessAccountsAreNotLimited() {
        Account cash = ledger.createAccount("Cash", AccountType.ASSET, "GBP");

        post(null, TransactionType.ADJUSTMENT,
                new EntryRequest(cash.id(), 5000),
                new EntryRequest(bank.id(), -5000));

        assertEquals(gbp(-5000), ledger.getBalance(bank.id()));
    }

    // ---------- 4. Idempotency ----------

    // Retrying with the same key returns the original transaction instead of creating a new one.
    @Test
    void sameKeyReturnsOriginalTransaction() {
        PostTransactionRequest request = new PostTransactionRequest(TransactionType.DEPOSIT, "key-1", "deposit", null, List.of(
                new EntryRequest(bank.id(), 10000),
                new EntryRequest(alice.id(), -10000)));

        Transaction first = ledger.postTransaction(request);
        Transaction second = ledger.postTransaction(request);

        assertEquals(first.id(), second.id());
    }

    // Retrying with the same key must not move the money a second time.
    @Test
    void sameKeyOnlyMovesMoneyOnce() {
        PostTransactionRequest request = new PostTransactionRequest(TransactionType.DEPOSIT, "key-1", "deposit", null, List.of(
                new EntryRequest(bank.id(), 10000),
                new EntryRequest(alice.id(), -10000)));

        ledger.postTransaction(request);
        ledger.postTransaction(request);

        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
    }

    // ---------- 5. Reversals ----------

    // Reversing a payment puts both balances back where they were.
    @Test
    void reversalRestoresBalances() {
        deposit(alice, 10000);
        Transaction payment = pay(alice, bob, 3000);

        ledger.reverseTransaction(payment.id(), "reverse-1");

        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
        assertEquals(gbp(0), ledger.getBalance(bob.id()));
    }

    // The reversal is a new, stored transaction that records which transaction it undoes.
    @Test
    void reversalRecordsOriginal() {
        deposit(alice, 10000);
        Transaction payment = pay(alice, bob, 3000);

        Transaction reversal = ledger.reverseTransaction(payment.id(), "reverse-1");

        assertEquals(payment.id(), reversal.reversesId());
        assertTrue(ledger.getTransaction(reversal.id()).isPresent());
    }

    // Reversing the same transaction again, even with a different key, must not refund it twice.
    @Test
    void reversingTwiceDoesNotDoubleRefund() {
        deposit(alice, 10000);
        Transaction payment = pay(alice, bob, 3000);

        Transaction first = ledger.reverseTransaction(payment.id(), "reverse-1");
        Transaction second = ledger.reverseTransaction(payment.id(), "reverse-2");

        assertEquals(first.id(), second.id());
        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
        assertEquals(gbp(0), ledger.getBalance(bob.id()));
    }

    // Reversing a transaction id the ledger has never seen is an error.
    @Test
    void reversingUnknownTransactionThrows() {
        assertThrows(TransactionNotFoundException.class,
                () -> ledger.reverseTransaction(UUID.randomUUID(), "reverse-1"));
    }

    // Reversals go through the same funds check: undoing a deposit the customer already spent is rejected.
    @Test
    void reversingSpentDepositIsRejected() {
        Transaction depositTx = deposit(alice, 10000);
        pay(alice, bob, 10000);

        assertThrows(InsufficientFundsException.class,
                () -> ledger.reverseTransaction(depositTx.id(), "reverse-1"));
    }

    // ---------- 6. Time ----------

    // A balance "as of" a date ignores transactions that happened after it.
    @Test
    void balanceAsOfExcludesLaterTransactions() {
        depositAt(alice, 5000, JAN_1);
        depositAt(alice, 3000, FEB_1);

        assertEquals(gbp(5000), ledger.getBalanceAsOf(alice.id(), JAN_15));
        assertEquals(gbp(8000), ledger.getBalanceAsOf(alice.id(), FEB_15));
    }

    // A transaction at exactly the "as of" time is included.
    @Test
    void balanceAsOfIncludesTransactionAtExactTime() {
        depositAt(alice, 5000, JAN_1);

        assertEquals(gbp(5000), ledger.getBalanceAsOf(alice.id(), JAN_1));
    }

    // getEntries only returns entries whose transaction falls inside the range.
    @Test
    void getEntriesReturnsOnlyEntriesInRange() {
        depositAt(alice, 1000, JAN_1);
        Transaction middle = depositAt(alice, 2000, FEB_1);
        depositAt(alice, 3000, MAR_1);

        List<Entry> entries = ledger.getEntries(alice.id(), JAN_15, FEB_15);

        assertEquals(1, entries.size());
        assertEquals(middle.id(), entries.get(0).transactionId());
    }

    // Both ends of the range are exclusive: entries at exactly "from" or "to" aren't returned.
    @Test
    void getEntriesExcludesBoundaries() {
        depositAt(alice, 1000, JAN_1);
        Transaction middle = depositAt(alice, 2000, FEB_1);
        depositAt(alice, 3000, MAR_1);

        List<Entry> entries = ledger.getEntries(alice.id(), JAN_1, MAR_1);

        assertEquals(1, entries.size());
        assertEquals(middle.id(), entries.get(0).transactionId());
    }

    // ---------- 7. Transaction types ----------

    // The ledger stores the type the caller gave it, unchanged.
    @Test
    void postedTransactionKeepsItsType() {
        Transaction depositTx = deposit(alice, 10000);

        assertEquals(TransactionType.DEPOSIT, depositTx.type());
        assertEquals(TransactionType.DEPOSIT, ledger.getTransaction(depositTx.id()).orElseThrow().type());
    }

    // A reversal is created by the ledger itself, so the ledger labels it REVERSAL.
    @Test
    void reversalHasReversalType() {
        deposit(alice, 10000);
        Transaction payment = pay(alice, bob, 3000);

        Transaction reversal = ledger.reverseTransaction(payment.id(), "reverse-1");

        assertEquals(TransactionType.REVERSAL, reversal.type());
    }

    // ---------------------- 8. Idempotency Conflicts ------------------------------

    // Same key with different amounts
    @Test
    void sameKeyDifferentAmounts() {
        deposit(alice, 10000);
        PostTransactionRequest request1 = new PostTransactionRequest(TransactionType.TRANSFER, "key-1", "transfer", null, List.of(
                new EntryRequest(bob.id(), -1000),
                new EntryRequest(alice.id(), 1000)));
        
        PostTransactionRequest request2 = new PostTransactionRequest(TransactionType.TRANSFER, "key-1", "transfer", null, List.of(
                new EntryRequest(bob.id(), -500),
                new EntryRequest(alice.id(), 500)));
        ledger.postTransaction(request1);
        assertThrows(IdempotencyConflictException.class, () -> ledger.postTransaction(request2));
    }

    // Same key, same amount, but different accounts: still a different request, so it's a conflict.
    @Test
    void sameKeyDifferentAccountsIsConflict() {
        Account carol = ledger.createAccount("Carol", AccountType.LIABILITY, "GBP");
        deposit(alice, 10000);
        PostTransactionRequest toBob = new PostTransactionRequest(TransactionType.TRANSFER, "key-1", "transfer", null, List.of(
                new EntryRequest(alice.id(), 1000),
                new EntryRequest(bob.id(), -1000)));
        PostTransactionRequest toCarol = new PostTransactionRequest(TransactionType.TRANSFER, "key-1", "transfer", null, List.of(
                new EntryRequest(alice.id(), 1000),
                new EntryRequest(carol.id(), -1000)));

        ledger.postTransaction(toBob);

        assertThrows(IdempotencyConflictException.class, () -> ledger.postTransaction(toCarol));
    }

    // A rejected conflicting request must leave no trace: only the original moved money.
    @Test
    void conflictChangesNoBalances() {
        Account carol = ledger.createAccount("Carol", AccountType.LIABILITY, "GBP");
        deposit(alice, 10000);
        PostTransactionRequest toBob = new PostTransactionRequest(TransactionType.TRANSFER, "key-1", "transfer", null, List.of(
                new EntryRequest(alice.id(), 1000),
                new EntryRequest(bob.id(), -1000)));
        PostTransactionRequest toCarol = new PostTransactionRequest(TransactionType.TRANSFER, "key-1", "transfer", null, List.of(
                new EntryRequest(alice.id(), 5000),
                new EntryRequest(carol.id(), -5000)));

        ledger.postTransaction(toBob);
        assertThrows(IdempotencyConflictException.class, () -> ledger.postTransaction(toCarol));

        assertEquals(gbp(9000), ledger.getBalance(alice.id()));
        assertEquals(gbp(1000), ledger.getBalance(bob.id()));
        assertEquals(gbp(0), ledger.getBalance(carol.id()));
    }

    // ---------- Reversal keys ----------

    // Retrying a reversal with the same key and the same transaction returns the original reversal.
    @Test
    void retriedReversalReturnsOriginalReversal() {
        deposit(alice, 10000);
        Transaction payment = pay(alice, bob, 3000);

        Transaction first = ledger.reverseTransaction(payment.id(), "reverse-1");
        Transaction second = ledger.reverseTransaction(payment.id(), "reverse-1");

        assertEquals(first.id(), second.id());
        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
    }

    // Using one reversal key to reverse a *different* transaction is a conflict: the second payment
    // must not be silently left un-reversed while the caller is told it succeeded.
    @Test
    void reversalKeyReusedForDifferentTransactionIsConflict() {
        deposit(alice, 10000);
        Transaction paymentOne = pay(alice, bob, 3000);
        Transaction paymentTwo = pay(alice, bob, 2000);

        ledger.reverseTransaction(paymentOne.id(), "reverse-1");

        assertThrows(IdempotencyConflictException.class,
                () -> ledger.reverseTransaction(paymentTwo.id(), "reverse-1"));
        assertEquals(gbp(2000), ledger.getBalance(bob.id()));
    }

    // A key already used to post a transaction can't be reused for a reversal.
    @Test
    void postedKeyReusedForReversalIsConflict() {
        deposit(alice, 10000);
        Transaction payment = pay(alice, bob, 3000);
        PostTransactionRequest other = new PostTransactionRequest(TransactionType.TRANSFER, "shared-key", "transfer", null, List.of(
                new EntryRequest(alice.id(), 100),
                new EntryRequest(bob.id(), -100)));
        ledger.postTransaction(other);

        assertThrows(IdempotencyConflictException.class,
                () -> ledger.reverseTransaction(payment.id(), "shared-key"));
    }

    // And the other way round: a reversal's key can't be reused to post a new transaction.
    @Test
    void reversalKeyReusedForPostIsConflict() {
        deposit(alice, 10000);
        Transaction payment = pay(alice, bob, 3000);
        ledger.reverseTransaction(payment.id(), "shared-key");
        PostTransactionRequest other = new PostTransactionRequest(TransactionType.TRANSFER, "shared-key", "transfer", null, List.of(
                new EntryRequest(alice.id(), 100),
                new EntryRequest(bob.id(), -100)));

        assertThrows(IdempotencyConflictException.class, () -> ledger.postTransaction(other));
    }

    // ---------- 9. Backdating ----------

    // Customer transactions happen "now": a deposit dated in the past is rejected and moves nothing.
    @Test
    void backdatedDepositIsRejected() {
        assertThrows(ValidationException.class, () -> post(JAN_1, TransactionType.DEPOSIT,
                new EntryRequest(bank.id(), 5000),
                new EntryRequest(alice.id(), -5000)));

        assertEquals(gbp(0), ledger.getBalance(alice.id()));
    }

    // A backdated transfer could make a past balance negative, so it's rejected.
    @Test
    void backdatedTransferIsRejected() {
        deposit(alice, 10000);

        assertThrows(ValidationException.class, () -> post(JAN_1, TransactionType.TRANSFER,
                new EntryRequest(alice.id(), 3000),
                new EntryRequest(bob.id(), -3000)));

        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
        assertEquals(gbp(0), ledger.getBalance(bob.id()));
    }

    // A future-dated transfer would make today's balance wrong; scheduling is a separate feature.
    @Test
    void futureDatedTransferIsRejected() {
        deposit(alice, 10000);
        Instant tomorrow = Instant.now().plus(Duration.ofDays(1));

        assertThrows(ValidationException.class, () -> post(tomorrow, TransactionType.TRANSFER,
                new EntryRequest(alice.id(), 3000),
                new EntryRequest(bob.id(), -3000)));
    }

    // Operators can still backdate corrections, and historical balances reflect them.
    @Test
    void adjustmentCanBeBackdated() {
        Transaction adjustment = depositAt(alice, 5000, JAN_1);

        assertEquals(JAN_1, adjustment.effectiveAt());
        assertEquals(gbp(5000), ledger.getBalanceAsOf(alice.id(), JAN_15));
    }

    // With no effectiveAt, any type is posted "now" exactly as before.
    @Test
    void undatedTransactionIsPostedNow() {
        Instant before = Instant.now();

        Transaction depositTx = deposit(alice, 5000);

        assertEquals(TransactionType.DEPOSIT, depositTx.type());
        assertTrue(!depositTx.effectiveAt().isBefore(before));
        assertEquals(gbp(5000), ledger.getBalance(alice.id()));
    }

    // A rejected backdated request must not use up its idempotency key: the caller can fix the date and retry.
    @Test
    void rejectedBackdatedRequestDoesNotUseUpKey() {
        List<EntryRequest> entries = List.of(
                new EntryRequest(bank.id(), 5000),
                new EntryRequest(alice.id(), -5000));

        assertThrows(ValidationException.class, () -> ledger.postTransaction(
                new PostTransactionRequest(TransactionType.DEPOSIT, "key-1", "deposit", JAN_1, entries)));
        ledger.postTransaction(new PostTransactionRequest(TransactionType.DEPOSIT, "key-1", "deposit", null, entries));

        assertEquals(gbp(5000), ledger.getBalance(alice.id()));
    }

    // ---------- 10. Account status ----------
    // Status controls whether money can MOVE. Reading balances and history always works.
    // Illegal status changes (e.g. reopening a closed account) are a ValidationException;
    // trying to move money on a non-active account is an AccountNotActiveException.

    // Every new account starts out active.
    @Test
    void newAccountIsActive() {
        assertEquals(AccountStatus.ACTIVE, alice.status());
    }

    // Freezing returns the updated account, and the ledger remembers it.
    @Test
    void freezingChangesStatus() {
        Account frozen = ledger.freezeAccount(alice.id());

        assertEquals(AccountStatus.FROZEN, frozen.status());
        assertEquals(AccountStatus.FROZEN, ledger.getAccount(alice.id()).status());
    }

    // A frozen account can't send money, and nothing moves.
    @Test
    void transferFromFrozenAccountIsRejected() {
        deposit(alice, 10000);
        ledger.freezeAccount(alice.id());

        assertThrows(AccountNotActiveException.class, () -> pay(alice, bob, 3000));
        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
        assertEquals(gbp(0), ledger.getBalance(bob.id()));
    }

    // A frozen account can't receive money either.
    @Test
    void transferToFrozenAccountIsRejected() {
        deposit(alice, 10000);
        ledger.freezeAccount(bob.id());

        assertThrows(AccountNotActiveException.class, () -> pay(alice, bob, 3000));
        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
    }

    // Deposits are blocked too: status applies to every transaction type, not just transfers.
    @Test
    void depositToFrozenAccountIsRejected() {
        ledger.freezeAccount(alice.id());

        assertThrows(AccountNotActiveException.class, () -> deposit(alice, 5000));
    }

    // Reversals are blocked as well (strict for now): money can't be pushed into or out of a frozen account.
    @Test
    void reversalInvolvingFrozenAccountIsRejected() {
        deposit(alice, 10000);
        Transaction payment = pay(alice, bob, 3000);
        ledger.freezeAccount(bob.id());

        assertThrows(AccountNotActiveException.class,
                () -> ledger.reverseTransaction(payment.id(), "reverse-1"));
        assertEquals(gbp(3000), ledger.getBalance(bob.id()));
    }

    // Unfreezing makes the account usable again.
    @Test
    void unfrozenAccountCanTransferAgain() {
        deposit(alice, 10000);
        ledger.freezeAccount(alice.id());

        Account unfrozen = ledger.unfreezeAccount(alice.id());
        pay(alice, bob, 3000);

        assertEquals(AccountStatus.ACTIVE, unfrozen.status());
        assertEquals(gbp(7000), ledger.getBalance(alice.id()));
    }

    // Freezing doesn't hide anything: balances and history are still readable.
    @Test
    void frozenAccountCanStillBeRead() {
        deposit(alice, 10000);
        ledger.freezeAccount(alice.id());

        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
        assertEquals(1, ledger.getEntries(alice.id(), Instant.EPOCH, Instant.now().plusSeconds(1)).size());
    }

    // Closing an account that still holds money would strand the customer's funds.
    @Test
    void closingAccountWithBalanceIsRejected() {
        deposit(alice, 10000);

        assertThrows(ValidationException.class, () -> ledger.closeAccount(alice.id()));
        assertEquals(AccountStatus.ACTIVE, ledger.getAccount(alice.id()).status());
    }

    // An empty account can be closed.
    @Test
    void closingEmptyAccountWorks() {
        Account closed = ledger.closeAccount(bob.id());

        assertEquals(AccountStatus.CLOSED, closed.status());
        assertEquals(AccountStatus.CLOSED, ledger.getAccount(bob.id()).status());
    }

    // An account that was used and emptied back to zero can also be closed.
    @Test
    void closingAccountEmptiedToZeroWorks() {
        deposit(alice, 5000);
        pay(alice, bob, 5000);

        Account closed = ledger.closeAccount(alice.id());

        assertEquals(AccountStatus.CLOSED, closed.status());
    }

    // Once closed, nothing can be posted to the account.
    @Test
    void transferToClosedAccountIsRejected() {
        deposit(alice, 10000);
        ledger.closeAccount(bob.id());

        assertThrows(AccountNotActiveException.class, () -> pay(alice, bob, 3000));
    }

    // Closing is permanent: a closed account can't be unfrozen back to active...
    @Test
    void closedAccountCannotBeReopened() {
        ledger.closeAccount(bob.id());

        assertThrows(ValidationException.class, () -> ledger.unfreezeAccount(bob.id()));
        assertEquals(AccountStatus.CLOSED, ledger.getAccount(bob.id()).status());
    }

    // ...or frozen (which would let it be unfrozen later).
    @Test
    void closedAccountCannotBeFrozen() {
        ledger.closeAccount(bob.id());

        assertThrows(ValidationException.class, () -> ledger.freezeAccount(bob.id()));
        assertEquals(AccountStatus.CLOSED, ledger.getAccount(bob.id()).status());
    }

    // History of a closed account is kept and readable.
    @Test
    void closedAccountCanStillBeRead() {
        deposit(alice, 5000);
        pay(alice, bob, 5000);
        ledger.closeAccount(alice.id());

        assertEquals(gbp(0), ledger.getBalance(alice.id()));
        assertEquals(2, ledger.getEntries(alice.id(), Instant.EPOCH, Instant.now().plusSeconds(1)).size());
    }

    // Status changes on unknown accounts are errors, like every other lookup.
    @Test
    void freezingUnknownAccountThrows() {
        assertThrows(AccountNotFoundException.class, () -> ledger.freezeAccount(UUID.randomUUID()));
    }

    // ---------- 11. Linked transactions (reversesId) ----------

    // A posted transaction can point back at the one it partly undoes, and the ledger stores the link.
    @Test
    void postedTransactionKeepsItsLink() {
        deposit(alice, 10000);
        Transaction payment = pay(alice, bob, 3000);

        Transaction linked = ledger.postTransaction(new PostTransactionRequest(
                TransactionType.PARTIAL_REFUND, "refund-1", "partial refund", null, List.of(
                        new EntryRequest(bob.id(), 1000),
                        new EntryRequest(alice.id(), -1000)),
                payment.id()));

        assertEquals(payment.id(), linked.reversesId());
    }

    // A link must point at a real transaction.
    @Test
    void linkToUnknownTransactionIsRejected() {
        deposit(alice, 10000);

        assertThrows(TransactionNotFoundException.class, () -> ledger.postTransaction(new PostTransactionRequest(
                TransactionType.PARTIAL_REFUND, "refund-1", "partial refund", null, List.of(
                        new EntryRequest(alice.id(), 1000),
                        new EntryRequest(bob.id(), -1000)),
                UUID.randomUUID())));
    }

    // A linked partial refund is not a full reversal: reverseTransaction must still create a real one,
    // not hand back the partial refund as if the transaction were already reversed.
    @Test
    void linkedPartialRefundDoesNotCountAsReversal() {
        deposit(alice, 10000);
        deposit(bob, 5000);   // so Bob can afford the full reversal on top of the partial refund
        Transaction payment = pay(alice, bob, 3000);
        Transaction partial = ledger.postTransaction(new PostTransactionRequest(
                TransactionType.PARTIAL_REFUND, "refund-1", "partial refund", null, List.of(
                        new EntryRequest(bob.id(), 1000),
                        new EntryRequest(alice.id(), -1000)),
                payment.id()));

        Transaction reversal = ledger.reverseTransaction(payment.id(), "reverse-1");

        assertTrue(!reversal.id().equals(partial.id()));
        assertEquals(TransactionType.REVERSAL, reversal.type());
    }

    // A partial refund's key can't be reused to reverse the same transaction.
    @Test
    void partialRefundKeyReusedForReversalIsConflict() {
        deposit(alice, 10000);
        Transaction payment = pay(alice, bob, 3000);
        ledger.postTransaction(new PostTransactionRequest(
                TransactionType.PARTIAL_REFUND, "shared-key", "partial refund", null, List.of(
                        new EntryRequest(bob.id(), 1000),
                        new EntryRequest(alice.id(), -1000)),
                payment.id()));

        assertThrows(IdempotencyConflictException.class,
                () -> ledger.reverseTransaction(payment.id(), "shared-key"));
    }
}
