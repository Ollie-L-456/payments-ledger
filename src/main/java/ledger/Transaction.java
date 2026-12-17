package ledger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * @param reversesId the transaction this one reverses, or null
 */
public record Transaction(
        UUID id,
        String idempotencyKey,
        String description,
        TransactionType type,
        Instant effectiveAt,
        List<Entry> entries,
        UUID reversesId) {

    public Transaction {
        entries = List.copyOf(entries);
    }
}
