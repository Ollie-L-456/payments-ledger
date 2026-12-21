package ledger.api;

public record PartialRefundRequest(long amount, String currency) {}
