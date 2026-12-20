package ledger;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import ledger.exceptions.CurrencyMismatchException;
import ledger.exceptions.TransactionNotFoundException;
import ledger.exceptions.IdempotencyConflictException;
import ledger.exceptions.InsufficientFundsException;
import ledger.exceptions.ValidationException;

public class PaymentServiceTest {

    private InMemoryLedger ledger;
    private PaymentService service;
    private Account bank;
    private Account alice;
    private Account bob;
    private Account fees;

    // Runs before every @Test, so each test starts with a fresh ledger and service.
    @BeforeEach
    void setUp() {
        ledger = new InMemoryLedger();
        bank = ledger.createAccount("Bank", AccountType.ASSET, "GBP");
        alice = ledger.createAccount("Alice", AccountType.LIABILITY, "GBP");
        bob = ledger.createAccount("Bob", AccountType.LIABILITY, "GBP");
        fees = ledger.createAccount("Fees", AccountType.REVENUE, "GBP");
        service = new PaymentService(ledger, bank.id(), fees.id());
    }

    // ---------- Helpers ----------

    private static Money gbp(long amount) {
        return new Money(amount, "GBP");
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private Transaction deposit(Account customer, long amount) {
        return service.deposit(customer.id(), gbp(amount), newKey(), "Test deposit");
    }

    // Builds a transfer request with a fresh key and no backdating.
    private TransferRequest transferRequest(Account from, Account to, Money amount) {
        return new TransferRequest(newKey(), from.id(), to.id(), amount, "Test transfer");
    }

    private Transaction transfer(Account from, Account to, long amount) {
        return service.transfer(transferRequest(from, to, gbp(amount)));
    }

    private Transaction withdraw(Account customer, long amount) {
        return service.withdraw(customer.id(), gbp(amount), newKey(), "Test withdrawal");
    }

    // =====================================================================
    // Part 1: behaviour the service already has. These should pass now.
    // =====================================================================

    // ---------- Deposits ----------

    // A deposit gives the customer money, and the bank's cash goes up by the same amount.
    @Test
    void depositIncreasesCustomerAndBankBalance() {
        deposit(alice, 10000);

        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
        assertEquals(gbp(10000), ledger.getBalance(bank.id()));
    }

    // The service labels what it posts, so statements can show "Deposit".
    @Test
    void depositIsRecordedAsDeposit() {
        Transaction depositTx = deposit(alice, 10000);

        assertEquals(TransactionType.DEPOSIT, depositTx.type());
    }

    // ---------- Transfers ----------

    // A transfer takes money from the sender and gives it to the receiver, minus the fee.
    @Test
    void transferMovesMoneyBetweenCustomers() {
        deposit(alice, 10000);

        transfer(alice, bob, 3000);

        assertEquals(gbp(7000), ledger.getBalance(alice.id()));
        assertEquals(gbp(2970), ledger.getBalance(bob.id()));
    }

    @Test
    void transferIsRecordedAsTransfer() {
        deposit(alice, 10000);

        Transaction transferTx = transfer(alice, bob, 3000);

        assertEquals(TransactionType.TRANSFER, transferTx.type());
    }

    // Retrying the exact same request (same key) must not move the money twice.
    @Test
    void retriedTransferOnlyMovesMoneyOnce() {
        deposit(alice, 10000);
        TransferRequest request = transferRequest(alice, bob, gbp(3000));

        Transaction first = service.transfer(request);
        Transaction second = service.transfer(request);

        assertEquals(first.id(), second.id());
        assertEquals(gbp(7000), ledger.getBalance(alice.id()));
        assertEquals(gbp(2970), ledger.getBalance(bob.id()));
        assertEquals(gbp(30), ledger.getBalance(fees.id()));   // the fee is charged once too
    }

    // The ledger's overdraft rule still applies when going through the service.
    @Test
    void transferMoreThanBalanceIsRejected() {
        deposit(alice, 5000);

        assertThrows(InsufficientFundsException.class, () -> transfer(alice, bob, 6000));
        assertEquals(gbp(5000), ledger.getBalance(alice.id()));
    }

    // ---------- Refunds ----------

    // Refunding a transfer puts everyone back where they were, including returning the fee.
    @Test
    void refundRestoresBalances() {
        deposit(alice, 10000);
        Transaction payment = transfer(alice, bob, 3000);

        Transaction refund = service.refund(payment.id(), newKey());

        assertEquals(TransactionType.REVERSAL, refund.type());
        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
        assertEquals(gbp(0), ledger.getBalance(bob.id()));
        assertEquals(gbp(0), ledger.getBalance(fees.id()));
    }

    // =====================================================================
    // Part 2: validation rules. These FAIL until you add the checks to
    // PaymentService. Make them pass one at a time.
    // =====================================================================

    // ---------- Amounts ----------

    // A zero transfer is pointless and would clutter the ledger.
    @Test
    void zeroAmountTransferIsRejected() {
        deposit(alice, 10000);

        assertThrows(ValidationException.class, () -> transfer(alice, bob, 0));
    }

    // A negative transfer would pull money from the receiver to the sender.
    @Test
    void negativeAmountTransferIsRejected() {
        deposit(alice, 10000);
        deposit(bob, 10000);

        assertThrows(ValidationException.class, () -> transfer(alice, bob, -500));
        assertEquals(gbp(10000), ledger.getBalance(bob.id()));
    }

    // A negative deposit would take money out of the customer's account.
    @Test
    void negativeAmountDepositIsRejected() {
        deposit(alice, 10000);

        assertThrows(ValidationException.class,
                () -> service.deposit(alice.id(), gbp(-500), newKey(), "Bad deposit"));
    }

    // ---------- Accounts ----------

    // Paying yourself moves nothing and is almost certainly a mistake.
    @Test
    void transferToSameAccountIsRejected() {
        deposit(alice, 10000);

        assertThrows(ValidationException.class, () -> transfer(alice, alice, 1000));
    }

    // Customers can only send from customer (LIABILITY) accounts, never from the business's own accounts.
    @Test
    void transferFromBankAccountIsRejected() {
        assertThrows(ValidationException.class, () -> transfer(bank, bob, 1000));
    }

    // Nor can they send money into the business's own accounts.
    @Test
    void transferToBankAccountIsRejected() {
        deposit(alice, 10000);

        assertThrows(ValidationException.class, () -> transfer(alice, bank, 1000));
    }

    // ---------- Currency ----------

    // A USD amount must not be silently treated as pence in a GBP account.
    @Test
    void transferInWrongCurrencyIsRejected() {
        deposit(alice, 10000);

        assertThrows(CurrencyMismatchException.class,
                () -> service.transfer(transferRequest(alice, bob, new Money(1000, "USD"))));
    }

    @Test
    void depositInWrongCurrencyIsRejected() {
        assertThrows(CurrencyMismatchException.class,
                () -> service.deposit(alice.id(), new Money(1000, "USD"), newKey(), "USD deposit"));
    }

    // ---------- Idempotency keys ----------

    // Without a real key, retries can't be detected, so a blank key is refused.
    @Test
    void blankIdempotencyKeyIsRejected() {
        deposit(alice, 10000);
        TransferRequest request = new TransferRequest("  ", alice.id(), bob.id(), gbp(1000), "No key");

        assertThrows(ValidationException.class, () -> service.transfer(request));
    }

    @Test
    void missingIdempotencyKeyIsRejected() {
        assertThrows(ValidationException.class,
                () -> service.deposit(alice.id(), gbp(1000), null, "No key"));
    }

    // ---------- Refund rules ----------

    // Only transfers can be refunded; a deposit is reversed by an operator, not refunded.
    @Test
    void refundingDepositIsRejected() {
        Transaction depositTx = deposit(alice, 10000);

        assertThrows(ValidationException.class, () -> service.refund(depositTx.id(), newKey()));
    }

    //------------Withdrawals----------------

    // Tests the balances are correctly adjusted.
    @Test
    void withdrawalDecreasesCustomerAndBankBalance() {
        Transaction deposit = deposit(alice, 10000);
        Transaction withdrawal = withdraw(alice, 500);

        assertAll("Balance of Accounts:",
            () -> assertEquals(ledger.getBalance(alice.id()), gbp(9500)),
            () -> assertEquals(ledger.getBalance(bank.id()), gbp(9500))
        );
    }

    // Checks the transaction type is correctly recorded as "Withdrawal"
    @Test
    void transactionTypeWithdrawal() {
        Transaction deposit = deposit(alice, 10000);
        Transaction withdrawal = withdraw(alice, 500);
        assertEquals(TransactionType.WITHDRAWAL, withdrawal.type());
    }

    // Withdrawing too much from an account throws InsuffientFundsException
    @Test
    void overWithdrawal() {
        Transaction deposit = deposit(bob, 100);
        assertThrows(InsufficientFundsException.class, () -> withdraw(bob, 500));
    }

    // Cannot withdraw an amount of 0 or less
    @Test
    void withdrawalValueOfZeroAndNegative() {
        Transaction deposit = deposit(bob, 100);

        assertAll("Check Errors are thrown: ",
            () -> assertThrows(ValidationException.class, () -> withdraw(bob, 0)),
            () -> assertThrows(ValidationException.class, () -> withdraw(bob, -50))
        );
    }

    // Checks Currency of customer balance and withdrawal request must be the same
    @Test
    void withdrawalOfDifferentCurrency() {
        Transaction deposit = deposit(alice, 10000);
        assertThrows(CurrencyMismatchException.class, () -> service.withdraw(alice.id(), new Money(1000, "USD"), newKey(), "USD deposit"));
    }

    // Checks the withdrawal is idempotent
    @Test
    void idempotencyTest() {
        String key = newKey();
        Transaction deposit = deposit(alice, 10000);
        service.withdraw(alice.id(), gbp(500), key, "Cash withdrawal");
        service.withdraw(alice.id(), gbp(500), key, "Cash withdrawal");
        assertEquals(ledger.getBalance(alice.id()), gbp(9500));
    }

    // Checks non-customer accounts cannot withdraw
    @Test
    void nonCustomerWithdrawal() {
        assertThrows(ValidationException.class, () -> withdraw(bank, 500));
    }

    // Checks withdrawals cannot be refunded
    @Test
    void refundingWithdrawal() {
        Transaction deposit = deposit(alice, 10000);
        Transaction withdrawal = withdraw(alice, 9500);
        assertThrows(ValidationException.class, () -> service.refund(withdrawal.id(), newKey()));
    }

    // ---------- Fees ----------
    // Policy: the RECEIVER pays. The fee is 1% of the amount, rounded UP to the next penny,
    // with a minimum of 20p. The sender is debited exactly the amount they chose to send.

    // The sender pays exactly what they asked to send, nothing more.
    @Test
    void senderIsDebitedExactlyTheAmount() {
        deposit(alice, 10000);

        transfer(alice, bob, 3000);

        assertEquals(gbp(7000), ledger.getBalance(alice.id()));
    }

    // The fee comes out of what the receiver gets: 1% of 3000 is 30.
    @Test
    void receiverGetsAmountMinusFee() {
        deposit(alice, 10000);

        transfer(alice, bob, 3000);

        assertEquals(gbp(2970), ledger.getBalance(bob.id()));
    }

    // The business's fees account collects the fee.
    @Test
    void feesAccountCollectsTheFee() {
        deposit(alice, 10000);

        transfer(alice, bob, 3000);

        assertEquals(gbp(30), ledger.getBalance(fees.id()));
    }

    // The transfer and its fee are ONE atomic transaction with three entries, not two separate postings.
    @Test
    void transferAndFeeAreOneTransaction() {
        deposit(alice, 10000);

        Transaction transferTx = transfer(alice, bob, 3000);

        assertEquals(3, transferTx.entries().size());
        assertEquals(TransactionType.TRANSFER, transferTx.type());
    }

    // No money is created or lost: what left Alice is exactly what Bob and the fees account gained.
    @Test
    void feeConservesMoney() {
        deposit(alice, 10000);

        transfer(alice, bob, 3000);

        long total = ledger.getBalance(alice.id()).amount()
                + ledger.getBalance(bob.id()).amount()
                + ledger.getBalance(fees.id()).amount();
        assertEquals(10000, total);
    }

    // A fee above the minimum that's an exact 1%: 1% of 2500 is 25.
    @Test
    void feeIsOnePercent() {
        deposit(alice, 10000);

        transfer(alice, bob, 2500);

        assertEquals(gbp(25), ledger.getBalance(fees.id()));
        assertEquals(gbp(2475), ledger.getBalance(bob.id()));
    }

    // Fractions of a penny round UP: 1% of 2550 is 25.5, so the fee is 26.
    @Test
    void feeRoundsUpToNextPenny() {
        deposit(alice, 10000);

        transfer(alice, bob, 2550);

        assertEquals(gbp(26), ledger.getBalance(fees.id()));
        assertEquals(gbp(2524), ledger.getBalance(bob.id()));
    }

    // Small transfers pay the 20p minimum: 1% of 1000 is only 10.
    @Test
    void minimumFeeApplies() {
        deposit(alice, 10000);

        transfer(alice, bob, 1000);

        assertEquals(gbp(20), ledger.getBalance(fees.id()));
        assertEquals(gbp(980), ledger.getBalance(bob.id()));
    }

    // If the amount only covers the fee, the receiver would get nothing, so it's rejected.
    @Test
    void amountEqualToFeeIsRejected() {
        deposit(alice, 10000);

        assertThrows(ValidationException.class, () -> transfer(alice, bob, 20));
        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
        assertEquals(gbp(0), ledger.getBalance(fees.id()));
    }

    // Below the fee, the receiver would be DEBITED: paying to receive money. Rejected.
    @Test
    void amountBelowFeeIsRejected() {
        deposit(alice, 10000);

        assertThrows(ValidationException.class, () -> transfer(alice, bob, 10));
        assertEquals(gbp(0), ledger.getBalance(bob.id()));
    }

    // The smallest allowed transfer is one penny more than the minimum fee.
    @Test
    void smallestAllowedTransfer() {
        deposit(alice, 10000);

        transfer(alice, bob, 21);

        assertEquals(gbp(1), ledger.getBalance(bob.id()));
        assertEquals(gbp(20), ledger.getBalance(fees.id()));
    }

    // The payoff of receiver-pays: a customer can send their entire balance.
    @Test
    void senderCanSendEntireBalance() {
        deposit(alice, 5000);

        transfer(alice, bob, 5000);

        assertEquals(gbp(0), ledger.getBalance(alice.id()));
        assertEquals(gbp(4950), ledger.getBalance(bob.id()));
    }

    // The fees account is a business account, so customers can't transfer into it directly.
    @Test
    void transferToFeesAccountIsRejected() {
        deposit(alice, 10000);

        assertThrows(ValidationException.class, () -> transfer(alice, fees, 1000));
    }

    // ---------- Partial refunds ----------
    // Policy: a partial refund moves part of a transfer back from the receiver to the sender.
    // The fee is NOT returned. In total, partial refunds can't exceed what the receiver actually
    // got (amount - fee). Full and partial refunds don't mix: once one kind is used, the other is refused.
    //
    // All tests below start from: Alice deposits 10000, then sends Bob 3000.
    // Bob receives 2970, the fees account keeps 30, Alice has 7000.

    private Transaction partialRefund(Transaction original, long amount) {
        return service.partialRefund(original.id(), gbp(amount), newKey());
    }

    private Transaction aliceSendsBob3000() {
        deposit(alice, 10000);
        return transfer(alice, bob, 3000);
    }

    // The refunded amount goes from the receiver back to the sender.
    @Test
    void partialRefundMovesMoneyBackToSender() {
        Transaction payment = aliceSendsBob3000();

        partialRefund(payment, 1000);

        assertEquals(gbp(8000), ledger.getBalance(alice.id()));
        assertEquals(gbp(1970), ledger.getBalance(bob.id()));
    }

    // The business keeps its fee on partial refunds.
    @Test
    void partialRefundKeepsTheFee() {
        Transaction payment = aliceSendsBob3000();

        partialRefund(payment, 1000);

        assertEquals(gbp(30), ledger.getBalance(fees.id()));
    }

    // It's recorded as its own type, so statements can show "Partial refund", not "Reversal".
    @Test
    void partialRefundIsRecordedAsPartialRefund() {
        Transaction payment = aliceSendsBob3000();

        Transaction refundTx = partialRefund(payment, 1000);

        assertEquals(TransactionType.PARTIAL_REFUND, refundTx.type());
        assertEquals(2, refundTx.entries().size());
    }

    // Several partial refunds add up.
    @Test
    void multiplePartialRefundsAddUp() {
        Transaction payment = aliceSendsBob3000();

        partialRefund(payment, 1000);
        partialRefund(payment, 1500);

        assertEquals(gbp(9500), ledger.getBalance(alice.id()));
        assertEquals(gbp(470), ledger.getBalance(bob.id()));
    }

    // Refunding exactly what the receiver got is allowed, and leaves them at zero.
    @Test
    void partialRefundUpToAmountReceivedIsAllowed() {
        Transaction payment = aliceSendsBob3000();

        partialRefund(payment, 2970);

        assertEquals(gbp(0), ledger.getBalance(bob.id()));
        assertEquals(gbp(9970), ledger.getBalance(alice.id()));
    }

    // One refund can't exceed what the receiver got: 3000 was sent, but Bob only received 2970.
    @Test
    void partialRefundAboveAmountReceivedIsRejected() {
        Transaction payment = aliceSendsBob3000();

        assertThrows(ValidationException.class, () -> partialRefund(payment, 2971));
        assertEquals(gbp(2970), ledger.getBalance(bob.id()));
    }

    // Nor can several refunds together: 2000 + 1000 = 3000 > 2970. Only the first goes through.
    @Test
    void partialRefundsCannotExceedAmountReceivedInTotal() {
        Transaction payment = aliceSendsBob3000();
        partialRefund(payment, 2000);

        assertThrows(ValidationException.class, () -> partialRefund(payment, 1000));
        assertEquals(gbp(970), ledger.getBalance(bob.id()));
        assertEquals(gbp(9000), ledger.getBalance(alice.id()));
    }

    // Once everything has been refunded, even a 1p partial refund is rejected.
    @Test
    void nothingLeftToRefundIsRejected() {
        Transaction payment = aliceSendsBob3000();
        partialRefund(payment, 2970);

        assertThrows(ValidationException.class, () -> partialRefund(payment, 1));
    }

    // Refunds of different transfers are tracked separately.
    @Test
    void partialRefundLimitIsPerTransfer() {
        deposit(alice, 10000);
        Transaction first = transfer(alice, bob, 3000);
        Transaction second = transfer(alice, bob, 3000);

        partialRefund(first, 2970);
        partialRefund(second, 2970);

        assertEquals(gbp(0), ledger.getBalance(bob.id()));
    }

    // ---------- Partial refunds: validation ----------

    @Test
    void zeroPartialRefundIsRejected() {
        Transaction payment = aliceSendsBob3000();

        assertThrows(ValidationException.class, () -> partialRefund(payment, 0));
    }

    @Test
    void negativePartialRefundIsRejected() {
        Transaction payment = aliceSendsBob3000();

        assertThrows(ValidationException.class, () -> partialRefund(payment, -500));
        assertEquals(gbp(2970), ledger.getBalance(bob.id()));
    }

    @Test
    void partialRefundInWrongCurrencyIsRejected() {
        Transaction payment = aliceSendsBob3000();

        assertThrows(CurrencyMismatchException.class,
                () -> service.partialRefund(payment.id(), new Money(1000, "USD"), newKey()));
    }

    @Test
    void partialRefundOfUnknownTransactionThrows() {
        assertThrows(TransactionNotFoundException.class,
                () -> service.partialRefund(UUID.randomUUID(), gbp(1000), newKey()));
    }

    // Same allow-list as full refunds: only transfers can be refunded.
    @Test
    void partialRefundOfDepositIsRejected() {
        Transaction depositTx = deposit(alice, 10000);

        assertThrows(ValidationException.class, () -> partialRefund(depositTx, 1000));
    }

    // A refund can't itself be refunded.
    @Test
    void partialRefundOfPartialRefundIsRejected() {
        Transaction payment = aliceSendsBob3000();
        Transaction refundTx = partialRefund(payment, 1000);

        assertThrows(ValidationException.class, () -> partialRefund(refundTx, 500));
        assertThrows(ValidationException.class, () -> service.refund(refundTx.id(), newKey()));
    }

    @Test
    void partialRefundWithoutKeyIsRejected() {
        Transaction payment = aliceSendsBob3000();

        assertThrows(ValidationException.class,
                () -> service.partialRefund(payment.id(), gbp(1000), null));
    }

    // If the receiver has already spent the money, the ledger's overdraft rule stops the refund.
    @Test
    void partialRefundReceiverCannotAffordIsRejected() {
        Transaction payment = aliceSendsBob3000();
        withdraw(bob, 2500);

        assertThrows(InsufficientFundsException.class, () -> partialRefund(payment, 1000));
        assertEquals(gbp(470), ledger.getBalance(bob.id()));
    }

    // ---------- Partial refunds: idempotency ----------

    // Retrying the same partial refund (same key, same amount) only refunds once.
    @Test
    void retriedPartialRefundOnlyRefundsOnce() {
        Transaction payment = aliceSendsBob3000();
        String key = newKey();

        Transaction first = service.partialRefund(payment.id(), gbp(1000), key);
        Transaction second = service.partialRefund(payment.id(), gbp(1000), key);

        assertEquals(first.id(), second.id());
        assertEquals(gbp(1970), ledger.getBalance(bob.id()));
    }

    // Reusing the key for a different amount is a conflict, as everywhere else.
    @Test
    void partialRefundKeyReusedForDifferentAmountIsConflict() {
        Transaction payment = aliceSendsBob3000();
        String key = newKey();
        service.partialRefund(payment.id(), gbp(1000), key);

        assertThrows(IdempotencyConflictException.class,
                () -> service.partialRefund(payment.id(), gbp(500), key));
        assertEquals(gbp(1970), ledger.getBalance(bob.id()));
    }

    // ---------- Full and partial refunds don't mix ----------

    // After a partial refund, a full refund would also return the fee and over-refund, so it's refused.
    @Test
    void fullRefundAfterPartialRefundIsRejected() {
        Transaction payment = aliceSendsBob3000();
        partialRefund(payment, 1000);

        assertThrows(ValidationException.class, () -> service.refund(payment.id(), newKey()));
        assertEquals(gbp(1970), ledger.getBalance(bob.id()));
    }

    // After a full refund there's nothing left to partially refund.
    @Test
    void partialRefundAfterFullRefundIsRejected() {
        Transaction payment = aliceSendsBob3000();
        service.refund(payment.id(), newKey());

        assertThrows(ValidationException.class, () -> partialRefund(payment, 1000));
        assertEquals(gbp(0), ledger.getBalance(bob.id()));
    }

    // Retrying a refund that used up the whole amount must return the original, not fail the limit check.
    @Test
    void retriedPartialRefundOfFullAmountReturnsOriginal() {
        Transaction payment = aliceSendsBob3000();
        String key = newKey();

        Transaction first = service.partialRefund(payment.id(), gbp(2970), key);
        Transaction second = service.partialRefund(payment.id(), gbp(2970), key);

        assertEquals(first.id(), second.id());
        assertEquals(gbp(0), ledger.getBalance(bob.id()));
    }

    // The partial refund records which transfer it belongs to.
    @Test
    void partialRefundIsLinkedToItsTransfer() {
        Transaction payment = aliceSendsBob3000();

        Transaction refundTx = partialRefund(payment, 1000);

        assertEquals(payment.id(), refundTx.reversesId());
    }
}
