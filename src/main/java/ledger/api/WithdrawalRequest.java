package ledger.api;

import java.util.UUID;

public record WithdrawalRequest(UUID accountId, long amount, String currency, String description) {}
