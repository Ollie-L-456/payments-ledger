package ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void storesMinorUnits() {
        Money m = new Money(1050, "USD");
        assertEquals(1050, m.amount());
        assertEquals("USD", m.currency());
    }

    @Test
    void rejectsInvalidCurrency() {
        assertThrows(IllegalArgumentException.class, () -> new Money(100, "US"));
        assertThrows(IllegalArgumentException.class, () -> new Money(100, null));
    }
}
