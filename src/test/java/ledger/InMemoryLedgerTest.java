package ledger;

public class InMemoryLedgerTest extends LedgerContractTest {

    @Override
    protected ILedger createLedger() {
        return new InMemoryLedger();
    }
}