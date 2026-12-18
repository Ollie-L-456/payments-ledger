package ledger;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import ledger.exceptions.CurrencyMismatchException;
import ledger.exceptions.InsufficientFundsException;
import ledger.exceptions.ValidationException;

public class PaymentServiceTest {

    private InMemoryLedger ledger;
    private PaymentService service;
    private Account bank;
    private Account alice;
    private Account bob;

    // Runs before every @Test, so each test starts with a fresh ledger and service.
    @BeforeEach
    void setUp() {
        ledger = new InMemoryLedger();
        bank = ledger.createAccount("Bank", AccountType.ASSET, "GBP");
        alice = ledger.createAccount("Alice", AccountType.LIABILITY, "GBP");
        bob = ledger.createAccount("Bob", AccountType.LIABILITY, "GBP");
        service = new PaymentService(ledger, bank.id());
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
        return new TransferRequest(newKey(), from.id(), to.id(), amount, "Test transfer", null);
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

    // A transfer takes money from the sender and gives the same amount to the receiver.
    @Test
    void transferMovesMoneyBetweenCustomers() {
        deposit(alice, 10000);

        transfer(alice, bob, 3000);

        assertEquals(gbp(7000), ledger.getBalance(alice.id()));
        assertEquals(gbp(3000), ledger.getBalance(bob.id()));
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
        assertEquals(gbp(3000), ledger.getBalance(bob.id()));
    }

    // The ledger's overdraft rule still applies when going through the service.
    @Test
    void transferMoreThanBalanceIsRejected() {
        deposit(alice, 5000);

        assertThrows(InsufficientFundsException.class, () -> transfer(alice, bob, 6000));
        assertEquals(gbp(5000), ledger.getBalance(alice.id()));
    }

    // ---------- Refunds ----------

    // Refunding a transfer puts both customers back where they were.
    @Test
    void refundRestoresBalances() {
        deposit(alice, 10000);
        Transaction payment = transfer(alice, bob, 3000);

        Transaction refund = service.refund(payment.id(), newKey());

        assertEquals(TransactionType.REVERSAL, refund.type());
        assertEquals(gbp(10000), ledger.getBalance(alice.id()));
        assertEquals(gbp(0), ledger.getBalance(bob.id()));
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
        TransferRequest request = new TransferRequest("  ", alice.id(), bob.id(), gbp(1000), "No key", null);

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
        service.withdraw(alice.id(), gbp(500), key, "validTransaction");
        service.withdraw(alice.id(), gbp(500), key, "idempotencyKey rejects");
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


}
