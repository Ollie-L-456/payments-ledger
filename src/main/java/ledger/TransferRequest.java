package ledger;

public record TransferRequest(
    UUID senderAccountID,
    UUID receieverAccountID,
    Money amount,
    String description,
    Instant effectiveAt) {}