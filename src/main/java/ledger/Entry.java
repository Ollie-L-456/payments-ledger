package ledger;

import java.util.UUID;

/** A posted debit (positive) or credit (negative) against one account. */
public record Entry(UUID id, UUID transactionId, UUID accountId, Money amount) {}
