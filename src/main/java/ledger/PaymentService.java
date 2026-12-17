package ledger;

public class PaymentService {
    private final ILedger ledger;
    private final UUID bankId;

    public PaymentService(ILedger ledger, UUID bank) {
        this.ledger = ledger;
        this.bankId = bank;
    }

    public Transaction deposit(UUID accountId, Money amount) {
        EntryRequest request = new EntryRequest(accountId, -amount);
        EntryRequest bankAccount = new EntryReqeust(bankId, amount);
        if (!findAccount(accountId).currency().equals(findAccount(bankId).currency())) throw new CurrencyMismatchException("At the moment Bank's can only accept local currency");
        Transaction transaction = post(null, request, bankAccount);
        return transaction;
    }

    public Transaction refund(UUID transactionId, String idempotencyKey) {
        return ledger.reverseTransaction(transactionId, idempotencyKey);
    }

    public Transaction transfer(TransferRequest request) {
        EntryRequest sender = new EntryRequest(request.senderAccountID(), -request.amount());
        EntryRequest receiver = new EntryRequest(request.receieverAccountID(), request.amount());
        return post(request.effectAt(), request.description(), sender, receiver);
    }

    private Transaction post(Instant effectiveAt, String description, EntryRequest... entries) {
        PostTransactionRequest request = new PostTransactionRequest(UUID.randomUUID(), description, effectiveAt, entries);
        return ledger.postTransaction(request);
    }
}