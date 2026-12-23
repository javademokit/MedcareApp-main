package com.pharmacy.service;

import com.pharmacy.model.Grn;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/** Works out taxable value and GST of a bill from its printed row totals, for the GST reports. */
final class InvoiceGst {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private InvoiceGst() {}

    /**
     * Some suppliers print row totals with GST, others without. The printed Grand Total shows which: the reading that
     * comes closer to it is used, and "with GST" when both are equally close.
     */
    static void apply(Grn bill, String pharmacyState) {
        if (bill.getItems() == null || bill.getTotal() == null) return;
        BigDecimal with = BigDecimal.ZERO, without = BigDecimal.ZERO;
        for (Grn.Item item : bill.getItems()) {
            BigDecimal amount = n(item.getLineTotal());
            with = with.add(amount);
            without = without.add(amount.add(share(amount, n(item.getGstPercent()), HUNDRED)));
        }
        boolean excluded = without.subtract(bill.getTotal()).abs().compareTo(with.subtract(bill.getTotal()).abs()) < 0;
        BigDecimal taxableSum = BigDecimal.ZERO, taxSum = BigDecimal.ZERO;
        for (Grn.Item item : bill.getItems()) {
            BigDecimal amount = n(item.getLineTotal()), rate = n(item.getGstPercent());
            BigDecimal tax = excluded ? share(amount, rate, HUNDRED) : share(amount, rate, HUNDRED.add(rate));
            BigDecimal taxable = excluded ? amount : amount.subtract(tax);
            item.setLineTaxAmount(tax);
            item.setLineTaxableAmount(taxable);
            taxableSum = taxableSum.add(taxable);
            taxSum = taxSum.add(tax);
        }
        String gstin = bill.getSupplierGstin();
        boolean interState = gstin != null && gstin.length() >= 2 && !Objects.equals(gstin.substring(0, 2), pharmacyState);
        BigDecimal half = taxSum.divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
        bill.setSubtotal(taxableSum);
        bill.setCgstAmount(interState ? BigDecimal.ZERO : half);
        bill.setSgstAmount(interState ? BigDecimal.ZERO : taxSum.subtract(half));
        bill.setIgstAmount(interState ? taxSum : BigDecimal.ZERO);
        bill.setRoundOff(bill.getTotal().subtract(taxableSum).subtract(taxSum));
    }

    private static BigDecimal share(BigDecimal amount, BigDecimal rate, BigDecimal of) {
        return amount.multiply(rate).divide(of, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal n(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }
}
