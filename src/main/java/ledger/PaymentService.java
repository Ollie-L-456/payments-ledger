package ledger;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ledger.exceptions.CurrencyMismatchException;

public class PaymentService {
    private final ILedger ledger;
    private final UUID bankId;

    public PaymentService(ILedger ledger, UUID bank) {
        this.ledger = ledger;
        this.bankId = bank;
    }

    public Transaction deposit(UUID accountId, Money amount, String idempotencyKey, String description) {
        EntryRequest customer = new EntryRequest(accountId, -amount.amount());
        EntryRequest bank = new EntryRequest(bankId, amount.amount());
        if (!ledger.getAccount(accountId).currency().equals(ledger.getAccount(bankId).currency())) throw new CurrencyMismatchException("At the moment Bank's can only accept local currency");
        return post(TransactionType.DEPOSIT, idempotencyKey, null, description, customer, bank);
    }

    public Transaction refund(UUID transactionId, String idempotencyKey) {
        return ledger.reverseTransaction(transactionId, idempotencyKey);
    }

    public Transaction transfer(TransferRequest request) {
        EntryRequest sender = new EntryRequest(request.senderAccountID(), request.amount().amount()); // Positive mean debit
        EntryRequest receiver = new EntryRequest(request.receieverAccountID(), -request.amount().amount()); // Negative means Credit
        return post(TransactionType.TRANSFER, request.idempotencyKey(), request.effectiveAt(), request.description(), sender, receiver);
    }

    private Transaction post(TransactionType type, String idempotencyKey, Instant effectiveAt, String description, EntryRequest... entries) {
        PostTransactionRequest request = new PostTransactionRequest(type, idempotencyKey, description, effectiveAt, List.of(entries));
        return ledger.postTransaction(request);
    }
}