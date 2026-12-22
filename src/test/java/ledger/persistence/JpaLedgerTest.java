package ledger.persistence;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

import ledger.ILedger;
import ledger.LedgerContractTest;

@DataJpaTest
public class JpaLedgerTest extends LedgerContractTest {

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private TransactionRepository transactions;

    @Override
    protected ILedger createLedger() {
        transactions.deleteAll();
        accounts.deleteAll();
        return new JpaLedger(accounts, transactions);
    }

}