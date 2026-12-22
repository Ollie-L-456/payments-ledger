package ledger.persistence;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Id;
import jakarta.persistence.Column;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;

import ledger.Account;
import ledger.AccountType;
import ledger.AccountStatus;

@Entity
@Table(name = "accounts")
public class AccountEntity {
    @Id
    private UUID id;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING) 
    @Column(nullable = false)
    private AccountType type;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AccountStatus status;

    protected AccountEntity() {}

    public static AccountEntity fromDomain(Account account) {
        AccountEntity entity = new AccountEntity();
        entity.id = account.id();
        entity.name = account.name();
        entity.type = account.type();
        entity.currency = account.currency();
        entity.createdAt = account.createdAt();
        entity.status = account.status();
        return entity;
    }

    public Account toDomain() {
        return new Account(id, name, type, currency, createdAt, status);
    }

    public void setStatus(AccountStatus status) {
        this.status = status;
    }
}