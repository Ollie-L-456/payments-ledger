package ledger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import ledger.persistence.JpaLedger;
import ledger.persistence.AccountRepository;
import ledger.persistence.TransactionRepository;
import java.util.Optional;
import ledger.persistence.AccountEntity;

@Configuration
public class LedgerConfig {

    private static final Logger log = LoggerFactory.getLogger(LedgerConfig.class);

    @Bean
    public ILedger ledger(AccountRepository accounts, TransactionRepository transactions) {
        return new JpaLedger(accounts, transactions);
    }

    @Bean
    public PaymentService paymentService(ILedger ledger, AccountRepository accounts) {
        Account bank = findOrCreate(accounts, ledger, "Bank", AccountType.ASSET);
        Account fees = findOrCreate(accounts, ledger, "Fees", AccountType.REVENUE);
        log.info("Bank account id: {}", bank.id());
        log.info("Fees account id: {}", fees.id());
        return new PaymentService(ledger, bank.id(), fees.id());
    }

    private Account findOrCreate(AccountRepository accounts, ILedger ledger, String name, AccountType type) {
        Optional<AccountEntity> existing = accounts.findByName(name);
        if (existing.isPresent()) {
            return existing.get().toDomain();
        }
        return ledger.createAccount(name, type, "GBP");
    }
}