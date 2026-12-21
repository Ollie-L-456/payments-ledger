package ledger.api;

import java.util.UUID;

public record CreateTransferRequest(
        UUID senderAccountId,
        UUID receiverAccountId,
        long amount,
        String currency,
        String description) {}
