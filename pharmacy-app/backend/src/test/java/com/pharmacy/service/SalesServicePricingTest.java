package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class SalesServicePricingTest {
    @Test
    void onePackOf118WithTenRupeesOffTotals108() {
        BigDecimal discount = SalesService.discountAmountForUnits(new BigDecimal("10"), 5, 5);
        BigDecimal discounted = SalesService.discountedLineTotal(new BigDecimal("118.00"), discount);

        assertEquals(new BigDecimal("10.00"), discount);
        assertEquals(new BigDecimal("108.00"), discounted);
        assertEquals(new BigDecimal("108.00"), SalesService.roundGrandTotal(discounted));
    }

    @Test
    void appliesPackDiscountProportionallyToLooseUnits() {
        BigDecimal discount = SalesService.discountAmountForUnits(new BigDecimal("10"), 1, 5);
        BigDecimal discounted = SalesService.discountedLineTotal(new BigDecimal("23.60"), discount);

        assertEquals(new BigDecimal("2.00"), discount);
        assertEquals(new BigDecimal("21.60"), discounted);
    }
}
