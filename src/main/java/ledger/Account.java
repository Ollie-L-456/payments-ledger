package ledger;

import java.time.Instant;
import java.util.UUID;

public record Account(UUID id, String name, AccountType type, String currency, Instant createdAt, AccountStatus status) {}
