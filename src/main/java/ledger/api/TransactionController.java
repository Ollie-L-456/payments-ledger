package ledger.api;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ledger.ILedger;
import ledger.Money;
import ledger.PaymentService;
import ledger.Transaction;
import ledger.exceptions.TransactionNotFoundException;

@RestController
@RequestMapping("/transactions")
public class TransactionController {

    private final ILedger ledger;
    private final PaymentService paymentService;

    public TransactionController(ILedger ledger, PaymentService paymentService) {
        this.ledger = ledger;
        this.paymentService = paymentService;
    }

    @GetMapping("/{id}")
    public TransactionResponse getTransaction(@PathVariable UUID id) {
        Transaction transaction = ledger.getTransaction(id)
                .orElseThrow(() -> new TransactionNotFoundException("Transaction (" + id + ") cannot be found."));
        return TransactionResponse.from(transaction);
    }

    @PostMapping("/{id}/refund")
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionResponse refund(@PathVariable UUID id,
                                      @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return TransactionResponse.from(paymentService.refund(id, idempotencyKey));
    }

    @PostMapping("/{id}/partial-refund")
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionResponse partialRefund(@PathVariable UUID id,
                                             @RequestHeader("Idempotency-Key") String idempotencyKey,
                                             @RequestBody PartialRefundRequest request) {
        Money amount = new Money(request.amount(), request.currency());
        return TransactionResponse.from(paymentService.partialRefund(id, amount, idempotencyKey));
    }
}
