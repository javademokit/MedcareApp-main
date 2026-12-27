package com.pharmacy.billtext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.pharmacy.common.ApiException;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class SavedBillTest {
    @Test
    void findsTheDetailsOnABill() {
        String text = "GST INVOICE\nMAHENDRA SALES SRI SAI PHARMA Tax Inv No : MS11571\nCOMPOUND Inv.Date :13-12-2026\nGSTIN : 29CKOPR0552C12Z\nNET TOTAL 3834.82\nGRAND TOTAL 3,835.00";

        assertEquals(new BillDetails("", "MS11571", LocalDate.of(2026, 12, 13), "3835.00"), BillDetails.find(text, "x.jpg", List.of()));
        assertEquals("s1", BillDetails.find(text, "x.jpg", List.of(new BillDetails.Known("s1", "29CKOPR0552C1ZZ"))).supplierId());
        assertEquals(new BillDetails("", "F-26-855686", null, ""), BillDetails.find("unreadable Inv.Date: 45-13-2026", "Avenues_Invoice_F-26-855686.pdf", List.of()));
        List<BillDetails.Known> two = List.of(new BillDetails.Known("renuka", "29ABIFR2129L1Z5"), new BillDetails.Known("mahendra", "29CKOPR0552C1ZD"));
        assertEquals("mahendra", BillDetails.find("GSTIN : 29CKOPRO552C12Z0", "x.jpg", two).supplierId());
        assertEquals("", BillDetails.find("GSTIN : 29BXBPR6933E1Z7", "x.jpg", two).supplierId(), "the pharmacy's own number is not a supplier");
        assertEquals("", BillDetails.find("Tax Inv NO 11-12-2026", "renuka.jpeg", List.of()).invoiceNo(), "a date is not an invoice number");
    }

    @Test
    void anyTableIsKeptAsItIsAndCorrectedRowsAreTestedAgain() {
        BillView.Table bill = new BillView.Table(List.of("Item", "Shelf", "Qty", "Rate", "Amount"), List.of("ITEM", "NONSENSE", "QTY", "RATE", "TOTAL"), null, List.of(
                row("PAN 40", "Z9", "2", "10.50", "21.00"), row("DOLO", "", "2", "10.50", "31.00"), row("", "", "", "", "")));

        BillView.Table kept = SavedBillService.tables(List.of(bill)).get(0);

        assertEquals(List.of("ITEM", "OTHER", "QTY", "RATE", "TOTAL"), kept.kinds());
        assertEquals(List.of("OK", "WRONG"), kept.rows().stream().map(BillView.Line::check).toList());
        assertEquals("Z9", kept.rows().get(0).cells().get(1).text());
        assertThrows(ApiException.class, () -> SavedBillService.tables(List.of(new BillView.Table(List.of("A", "B"), null, null, List.of(row("1"))))));
    }

    @Test
    void aSavedRowBecomesAStockLine() {
        SavedBill bill = SavedBill.builder().supplierId("s1").invoiceNo("A1").billTotal("79.00").tables(List.of(new BillView.Table(
                List.of("Item", "Qty", "Pack", "Batch", "Exp", "MRP", "Rate", "GST%", "Amount"),
                List.of("ITEM", "QTY", "PACK", "BATCH", "EXP", "MRP", "RATE", "GST", "TOTAL"), null,
                List.of(row("CYRA-D CAP | 54.4", "2", "10", "3CD1350", "02/28", "51.0", "38.86", "2.5 2.5", "1,079.15"), row("PAN", "x", "", "B", "13/28", "", "1", "7", ""))))).build();

        List<BillStock.Line> lines = BillStock.draft(bill).lines();

        assertEquals(new BillStock.Line("CYRA-D CAP", 2, null, "10", "3CD1350", null, LocalDate.of(2028, 2, 29), new java.math.BigDecimal("51.0"),
                new java.math.BigDecimal("38.86"), new java.math.BigDecimal("5"), new java.math.BigDecimal("1079.15"), List.of()), lines.get(0));
        assertEquals(new BillStock.Line("PAN", null, null, null, "B", null, null, null, new java.math.BigDecimal("1"), null, null, List.of()), lines.get(1), "nothing is guessed");
    }

    private static BillView.Line row(String... cells) {
        return new BillView.Line(java.util.Arrays.stream(cells).map(c -> new BillView.Cell(c, false)).toList(), "OK");
    }
}
