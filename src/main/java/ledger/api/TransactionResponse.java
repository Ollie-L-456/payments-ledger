package ledger.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import ledger.Transaction;
import ledger.TransactionType;

public record TransactionResponse(
        UUID id,
        TransactionType type,
        String description,
        Instant effectiveAt,
        UUID reversesId,
        List<EntryResponse> entries) {

    public static TransactionResponse from(Transaction transaction) {
        List<EntryResponse> entries = transaction.entries().stream()
                .map(EntryResponse::from)
                .toList();
        return new TransactionResponse(transaction.id(), transaction.type(), transaction.description(),
                transaction.effectiveAt(), transaction.reversesId(), entries);
    }
}
