package ledger;
import java.time.Instant;
import java.util.UUID;

public record TransferRequest(
    String idempotencyKey,
    UUID senderAccountID,
    UUID receieverAccountID,
    Money amount,
    String description,
    Instant effectiveAt) {}