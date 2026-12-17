package ledger;

import java.time.Instant;
import java.util.List;

/** 
 * This is the user abstraction of a transaction. What the user sees and decides.
 * The Transaction class is the lower level abstraction of the program.
 * */
public record PostTransactionRequest(
        String idempotencyKey,
        String description,
        Instant effectiveAt,
        List<EntryRequest> entries) {

    public PostTransactionRequest {
        entries = List.copyOf(entries);
    }
}
