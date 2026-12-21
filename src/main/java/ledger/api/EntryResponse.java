package ledger.api;

import java.util.UUID;

import ledger.Entry;
import ledger.Money;

public record EntryResponse(UUID accountId, Money amount) {

    public static EntryResponse from(Entry entry) {
        return new EntryResponse(entry.accountId(), entry.amount());
    }
}
