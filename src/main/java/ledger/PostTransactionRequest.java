package ledger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 
 * This is the user abstraction of a transaction. What the user sees and decides.
 * The Transaction class is the lower level abstraction of the program.
 *
 * @param reversesId the transaction this one (partly) undoes, e.g. a partial refund's transfer, or null
 * */
public record PostTransactionRequest(
        TransactionType type,
        String idempotencyKey,
        String description,
        Instant effectiveAt,
        List<EntryRequest> entries,
        UUID reversesId) {

    public PostTransactionRequest {
        entries = List.copyOf(entries);
    }

    /** For the common case: a transaction that isn't linked to an earlier one. */
    public PostTransactionRequest(TransactionType type, String idempotencyKey, String description,
                                  Instant effectiveAt, List<EntryRequest> entries) {
        this(type, idempotencyKey, description, effectiveAt, entries, null);
    }
}
