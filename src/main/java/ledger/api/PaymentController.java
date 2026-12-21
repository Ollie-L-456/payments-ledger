package ledger.api;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ledger.Money;
import ledger.PaymentService;
import ledger.Transaction;
import ledger.TransferRequest;

@RestController
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping("/deposits")
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionResponse deposit(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                       @RequestBody DepositRequest request) {
        Money amount = new Money(request.amount(), request.currency());
        Transaction transaction = paymentService.deposit(request.accountId(), amount, idempotencyKey, request.description());
        return TransactionResponse.from(transaction);
    }

    @PostMapping("/withdrawals")
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionResponse withdraw(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                        @RequestBody WithdrawalRequest request) {
        Money amount = new Money(request.amount(), request.currency());
        Transaction transaction = paymentService.withdraw(request.accountId(), amount, idempotencyKey, request.description());
        return TransactionResponse.from(transaction);
    }

    @PostMapping("/transfers")
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionResponse transfer(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                        @RequestBody CreateTransferRequest request) {
        TransferRequest transfer = new TransferRequest(
                idempotencyKey,
                request.senderAccountId(),
                request.receiverAccountId(),
                new Money(request.amount(), request.currency()),
                request.description());
        return TransactionResponse.from(paymentService.transfer(transfer));
    }
}
