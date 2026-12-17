package ledger;

import java.util.UUID;

/** One line of a transaction to post. Positive amount = debit, negative = credit. */
public record EntryRequest(UUID accountId, long amount) {}
