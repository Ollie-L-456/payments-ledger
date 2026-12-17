package ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class AccountTypeTest {

    // Credit-normal accounts (what the business owes or has earned) are flipped so they read positive.
    @Test
    void creditNormalTypesAreFlipped() {
        assertEquals(500, AccountType.LIABILITY.toNormalBalance(-500));
        assertEquals(500, AccountType.EQUITY.toNormalBalance(-500));
        assertEquals(500, AccountType.REVENUE.toNormalBalance(-500));
    }

    // Debit-normal accounts (what the business holds or has spent) keep the raw sign.
    @Test
    void debitNormalTypesAreUnchanged() {
        assertEquals(-500, AccountType.ASSET.toNormalBalance(-500));
        assertEquals(-500, AccountType.EXPENSE.toNormalBalance(-500));
    }
}
