package ledger.persistence;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import java.util.ArrayList;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Id;
import jakarta.persistence.Column;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;
import jakarta.persistence.OneToMany;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.CascadeType;
import jakarta.persistence.FetchType;
import jakarta.persistence.OrderColumn;

import ledger.Transaction;
import ledger.TransactionType;
import ledger.Entry;

@Entity
@Table(name = "transactions")
public class TransactionEntity {
    @Id
    private UUID id;

    @Column(nullable = false, unique = true, updatable = false)
    private String idempotencyKey;

    @Column(updatable = false)
    private String description;

     @Enumerated(EnumType.STRING)
     @Column(nullable = false, updatable = false)
     private TransactionType type;

     @Column(nullable = false, updatable = false)
     private Instant effectiveAt;

     @Column(updatable = false)
     private UUID reversesId;

     @OneToMany(cascade = CascadeType.ALL, fetch = FetchType.EAGER)
     @JoinColumn(name = "transaction_id", nullable = false, updatable = false)
     @OrderColumn(name = "entry_index")
     private List<EntryEntity> entries = new ArrayList<>();

     protected TransactionEntity() {}

     public static TransactionEntity fromDomain(Transaction transaction) {
        TransactionEntity entity = new TransactionEntity();
        entity.id = transaction.id();
        entity.idempotencyKey = transaction.idempotencyKey();
        entity.description = transaction.description();
        entity.type = transaction.type();
        entity.effectiveAt = transaction.effectiveAt();
        entity.reversesId = transaction.reversesId();
        for (Entry entry: transaction.entries()) {
            EntryEntity entryEntity = EntryEntity.fromDomain(entry);
            entity.entries.add(entryEntity);
        }
        return entity;
     }

     public Transaction toDomain() {
        ArrayList<Entry> entryList = new ArrayList<>();
        for (EntryEntity entry: entries) {
            entryList.add(entry.toDomain(id));
        }
        return new Transaction(id, idempotencyKey, description, type, effectiveAt, entryList, reversesId);
     }
}