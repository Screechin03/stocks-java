package com.stocks.order.domain;

import java.math.BigDecimal;

/**
 * Converts between rupees (what humans and the API use) and paise (what the system stores).
 * Conversion happens ONCE, at the API boundary; everything inside works in exact long paise.
 */
public final class Money {

    private Money() {
    }

    /** "100.50" → 10050. Rejects fractions of a paisa ("100.505") instead of silently rounding. */
    public static long toPaise(BigDecimal rupees) {
        try {
            return rupees.movePointRight(2).longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("price must have at most 2 decimal places: " + rupees.toPlainString());
        }
    }

    /** 10050 → 100.50 */
    public static BigDecimal toRupees(long paise) {
        return BigDecimal.valueOf(paise, 2);
    }
}
