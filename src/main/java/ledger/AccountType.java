package ledger;

public enum AccountType { 
    ASSET, 
    LIABILITY,
    EQUITY, 
    REVENUE, 
    EXPENSE;

    /**
     * Converts a raw total (debits positive) into the balance people expect for this type.
     * Credit-normal types are flipped so they read positive when they hold money.
     */
    public long toNormalBalance(long rawTotal) {
        return switch (this) {
            case ASSET, EXPENSE -> rawTotal;
            case LIABILITY, EQUITY, REVENUE -> -rawTotal;
        };
    }
    
}

 
