package ledger;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ledger.exceptions.CurrencyMismatchException;
import ledger.exceptions.ValidationException;
import ledger.exceptions.LedgerException;
import ledger.exceptions.TransactionNotFoundException;
import ledger.exceptions.InsufficientFundsException;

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
     * Refunds transfers.
     * Could potentially include Fees - however may keep fees unrfundable because businesswise that makes sense.
     */
    public Transaction refund(UUID transactionId, String idempotencyKey) {
        if (idempotencyKey == null) throw new ValidationException("Cannot have a blank idempotencyKey");

        Transaction original = ledger.getTransaction(transactionId)
                .orElseThrow(() -> new TransactionNotFoundException("Transaction (" + transactionId + ") cannot be found."));
        if (original.type() != TransactionType.TRANSFER) throw new ValidationException("Can only refund a transfer");
        
        return ledger.reverseTransaction(transactionId, idempotencyKey);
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
        if (idempotencyKey == null || idempotencyKey.isBlank()) throw new ValidationException("Idempotency key is required");

        PostTransactionRequest request = new PostTransactionRequest(type, idempotencyKey, description, effectiveAt, List.of(entries));
        return ledger.postTransaction(request);
    }
}