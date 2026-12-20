package ledger.api;

import java.util.UUID;

public record DepositRequest(UUID accountId, long amount, String currency, String description) {}
