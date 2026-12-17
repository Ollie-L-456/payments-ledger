package ledger;

/** An amount in minor units (cents): $10.50 is {@code new Money(1050, "USD")}. */
public record Money(long amount, String currency) {
    public Money {
        if (currency == null || currency.length() != 3) {
            throw new IllegalArgumentException("currency must be a 3-letter ISO-4217 code");
        }
    }
}
