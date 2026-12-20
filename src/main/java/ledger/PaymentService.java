package ledger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import ledger.exceptions.CurrencyMismatchException;
import ledger.exceptions.ValidationException;
import ledger.exceptions.TransactionNotFoundException;

public class PaymentService {
    private final ILedger ledger;
    private final UUID settlementAccountId;
    private final UUID feeAccountId;

    public PaymentService(ILedger ledger, UUID bank, UUID feeAccountId) {
        this.ledger = ledger;
        this.settlementAccountId = bank;
        this.feeAccountId = feeAccountId;
    }

    public Transaction deposit(UUID accountId, Money amount, String idempotencyKey, String description) {
        if (amount.amount() <= 0) throw new ValidationException("Cannot deposit a negative number");
    
        Account account = ledger.getAccount(accountId);
        EntryRequest customer = new EntryRequest(accountId, -amount.amount());
        EntryRequest settlementAccount = new EntryRequest(settlementAccountId, amount.amount());
        if (!account.currency().equals(ledger.getAccount(settlementAccountId).currency())) throw new CurrencyMismatchException("At the moment Bank's can only accept local currency");

        if (!account.currency().equals(amount.currency())) throw new CurrencyMismatchException("Currency on deposit and user account do not match");

        return post(TransactionType.DEPOSIT, idempotencyKey, null, description, customer, settlementAccount);
    }


    public Transaction withdraw(UUID accountId, Money amount, String idempotencyKey, String description) {
        Account account = ledger.getAccount(accountId);
        if (amount.amount() <= 0) throw new ValidationException("You must withdraw a postitive value.");
        if (!account.currency().equals(amount.currency())) throw new CurrencyMismatchException("Cannot withdraw a different currency than the account's currency");
        if(!account.type().equals(AccountType.LIABILITY)) throw new ValidationException("Can only withdraw from a liability account.");
        
        EntryRequest customer = new EntryRequest(accountId, amount.amount());
        EntryRequest settlementAccount = new EntryRequest(settlementAccountId, -amount.amount());
        return post(TransactionType.WITHDRAWAL, idempotencyKey, null, description, customer, settlementAccount);
    }

    /**
     * Fully reverses a transfer, including its fee.
     * Refused once the transfer has been partially refunded: a full reversal on top would over-refund.
     * Synchronized with partialRefund so the two can't race past each other's checks.
     */
    public synchronized Transaction refund(UUID transactionId, String idempotencyKey) {
        requireKey(idempotencyKey);
        Transaction original = findTransfer(transactionId);

        if (!refundsOf(original, TransactionType.PARTIAL_REFUND).isEmpty()) {
            throw new ValidationException("Transfer " + transactionId + " has partial refunds, so it can't be fully refunded");
        }
        return ledger.reverseTransaction(transactionId, idempotencyKey);
    }

    /**
     * Moves part of a transfer back from the receiver to the sender. The fee is kept.
     * In total, partial refunds can't exceed what the receiver actually got (amount minus fee).
     * Synchronized so two refunds arriving together can't both pass the limit check.
     */
    public synchronized Transaction partialRefund(UUID transactionId, Money amount, String idempotencyKey) {
        requireKey(idempotencyKey);
        if (amount.amount() <= 0) throw new ValidationException("Refund amount must be positive");

        Transaction original = findTransfer(transactionId);
        Entry senderEntry = senderEntryOf(original);
        Entry receiverEntry = receiverEntryOf(original);
        if (!amount.currency().equals(receiverEntry.amount().currency())) {
            throw new CurrencyMismatchException("Refund currency must match the transfer's currency");
        }

        PostTransactionRequest request = new PostTransactionRequest(
                TransactionType.PARTIAL_REFUND, idempotencyKey, "Partial refund of " + transactionId, null,
                List.of(new EntryRequest(receiverEntry.accountId(), amount.amount()),     // receiver gives it back (debit)
                        new EntryRequest(senderEntry.accountId(), -amount.amount())),    // sender gets it back (credit)
                transactionId);

        List<Transaction> partialRefunds = refundsOf(original, TransactionType.PARTIAL_REFUND);

        // A retry of a refund we've already made: let the ledger return it (or report a key conflict)
        // instead of counting it against the limit a second time.
        for (Transaction earlier : partialRefunds) {
            if (earlier.idempotencyKey().equals(idempotencyKey)) return ledger.postTransaction(request);
        }

        if (!refundsOf(original, TransactionType.REVERSAL).isEmpty()) {
            throw new ValidationException("Transfer " + transactionId + " has already been fully refunded");
        }

        long received = -receiverEntry.amount().amount();
        long refundedSoFar = 0;
        for (Transaction earlier : partialRefunds) {
            refundedSoFar += amountMovedFrom(earlier, receiverEntry.accountId());
        }
        if (refundedSoFar + amount.amount() > received) {
            throw new ValidationException("Only " + (received - refundedSoFar) + " of transfer " + transactionId + " is left to refund");
        }

        return ledger.postTransaction(request);
    }

    /** Looks up a transaction and checks it's a transfer: only transfers can be refunded. */
    private Transaction findTransfer(UUID transactionId) {
        Transaction original = ledger.getTransaction(transactionId)
                .orElseThrow(() -> new TransactionNotFoundException("Transaction (" + transactionId + ") cannot be found."));
        if (original.type() != TransactionType.TRANSFER) throw new ValidationException("Can only refund a transfer");
        return original;
    }

    /** In a transfer, the sender is the only account debited (positive entry). */
    private Entry senderEntryOf(Transaction transfer) {
        for (Entry entry : transfer.entries()) {
            if (entry.amount().amount() > 0) return entry;
        }
        throw new IllegalStateException("Transfer " + transfer.id() + " has no sender entry");
    }

    /** The receiver is credited (negative entry) and isn't the fee account. */
    private Entry receiverEntryOf(Transaction transfer) {
        for (Entry entry : transfer.entries()) {
            if (entry.amount().amount() < 0 && !entry.accountId().equals(feeAccountId)) return entry;
        }
        throw new IllegalStateException("Transfer " + transfer.id() + " has no receiver entry");
    }

    /** Refunds of the given type linked to the original. Every refund touches the receiver, so we search their history. */
    private List<Transaction> refundsOf(Transaction original, TransactionType type) {
        UUID receiverId = receiverEntryOf(original).accountId();
        List<Transaction> refunds = new ArrayList<>();
        for (Entry entry : ledger.getEntries(receiverId, Instant.MIN, Instant.MAX)) {
            Transaction transaction = ledger.getTransaction(entry.transactionId()).orElseThrow();
            if (transaction.type() == type && original.id().equals(transaction.reversesId()) && !refunds.contains(transaction)) {
                refunds.add(transaction);
            }
        }
        return refunds;
    }

    /** How much a transaction took out of an account (its debit there). */
    private static long amountMovedFrom(Transaction transaction, UUID accountId) {
        long total = 0;
        for (Entry entry : transaction.entries()) {
            if (entry.accountId().equals(accountId)) total += entry.amount().amount();
        }
        return total;
    }

    public Transaction transfer(TransferRequest request) {
        if (request.amount().amount() <= 0) throw new ValidationException("Transfer amount must be positive");

        if (request.senderAccountID().equals(request.receieverAccountID())) throw new ValidationException("The sender and receiever cannot be the same account.");

        Account sender = ledger.getAccount(request.senderAccountID());
        Account receiver = ledger.getAccount(request.receieverAccountID());
        if (sender.type() != AccountType.LIABILITY || receiver.type() != AccountType.LIABILITY) throw new ValidationException("Transfers are only allowed between customer accounts");

        String currency = request.amount().currency();
        if (!sender.currency().equals(currency) || !receiver.currency().equals(currency)) throw new CurrencyMismatchException("The Currency of the sender, receiver, and money being sent must all be the same.");

        long fee = calculateFee(request);
        EntryRequest senderEntry = new EntryRequest(request.senderAccountID(), request.amount().amount()); // Positive mean debit
        EntryRequest receiverEntry = new EntryRequest(request.receieverAccountID(), -(request.amount().amount() - fee)); // Negative means Credit
        EntryRequest feeEntry = new EntryRequest(feeAccountId, -fee);
        return post(TransactionType.TRANSFER, request.idempotencyKey(), null, request.description(), senderEntry, receiverEntry, feeEntry);
    }

    private long calculateFee(TransferRequest request) {
        long fee = (request.amount().amount() + 99) / 100;
        if (request.amount().amount() <= Math.max(20, fee)) throw new ValidationException("The amount cannot be less than the fee");
        return Math.max(20, fee);
    }

    private Transaction post(TransactionType type, String idempotencyKey, Instant effectiveAt, String description, EntryRequest... entries) {
        requireKey(idempotencyKey);

        PostTransactionRequest request = new PostTransactionRequest(type, idempotencyKey, description, effectiveAt, List.of(entries));
        return ledger.postTransaction(request);
    }

    private static void requireKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) throw new ValidationException("Idempotency key is required");
    }
}
