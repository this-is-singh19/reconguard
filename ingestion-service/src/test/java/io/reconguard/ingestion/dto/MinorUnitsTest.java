package io.reconguard.ingestion.dto;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class MinorUnitsTest {

    @Test
    void twoDecimalCurrencyDividesBy100() {
        assertEquals(0, new BigDecimal("50.00").compareTo(MinorUnits.toMajor(5000, "usd")));
    }

    @Test
    void jpyIsZeroDecimal() {
        assertEquals(0, new BigDecimal("5000").compareTo(MinorUnits.toMajor(5000, "JPY")));
    }

    @Test
    void kwdIsThreeDecimal() {
        assertEquals(0, new BigDecimal("5.000").compareTo(MinorUnits.toMajor(5000, "KWD")));
    }

    @Test
    void unknownCurrencyRejected() {
        assertThrows(IllegalArgumentException.class, () -> MinorUnits.toMajor(1, "ZZZ"));
    }
}
