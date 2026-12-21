package ledger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class LedgerConfig {

    private static final Logger log = LoggerFactory.getLogger(LedgerConfig.class);

    @Bean
    public ILedger ledger() {
        return new InMemoryLedger();
    }

    @Bean
    public PaymentService paymentService(ILedger ledger) {
        Account bank = ledger.createAccount("Bank", AccountType.ASSET, "GBP");
        Account fees = ledger.createAccount("Fees", AccountType.REVENUE, "GBP");
        log.info("Bank account id: {}", bank.id());
        log.info("Fees account id: {}", fees.id());
        return new PaymentService(ledger, bank.id(), fees.id());
    }
}