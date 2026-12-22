package ledger.persistence;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Id;
import jakarta.persistence.Column;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;

import ledger.Entry;
import ledger.Money;


@Entity
@Table(name = "entries")
public class EntryEntity {
    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID accountId;

    private long amount;

    @Column(nullable = false, length = 3)
    private String currency;

    protected EntryEntity() {}

    public static EntryEntity fromDomain(Entry entry) {
        EntryEntity entity = new EntryEntity();
        entity.id = entry.id();
        entity.accountId = entry.accountId();
        entity.amount = entry.amount().amount();
        entity.currency = entry.amount().currency();
        return entity;
    }

    public Entry toDomain(UUID transactionId) {
        return new Entry(id, transactionId, accountId, new Money(amount, currency));
    }
}