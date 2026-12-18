package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class AvenuesInvoiceOcrServiceTest {
    private final AvenuesInvoiceOcrService service = new AvenuesInvoiceOcrService("tesseract", null);

    @Test
    void extractsExpectedRowsAndCorrectedValuesFromAvenuesInvoice() throws IOException {
        SupplierPdfInvoice invoice = extractFixture("avenues-f-26-858903.pdf");

        assertEquals(21, invoice.lines().size());
        SupplierPdfLine ecosprin = lineContaining(invoice, "ECOSPRIN GOLD");
        assertEquals(new BigDecimal("159.8"), ecosprin.rate());
        SupplierPdfLine newtel = lineContaining(invoice, "NEWTEL H");
        assertEquals("30049079", newtel.hsnCode());
        assertEquals(new BigDecimal("79.15"), newtel.totalAmount());
        SupplierPdfLine lariago = lineContaining(invoice, "LARIAGO");
        assertEquals(1, lariago.qty());
        assertEquals(new BigDecimal("11.07"), lariago.totalAmount());
        SupplierPdfLine cyra = lineContaining(invoice, "CYRA-D");
        assertEquals(2, cyra.qty());
        assertEquals("CYRA-D CAP", cyra.itemName());
    }

    @Test
    void extractsExpectedRowsFromRenukaAndMahendraInvoices() throws IOException {
        SupplierPdfInvoice renuka = extractFixture("renuka-r204376.pdf");
        SupplierPdfInvoice mahendra = extractFixture("mahendra-ms11571.pdf");
        assertEquals(8, renuka.lines().size());
        assertEquals(3, mahendra.lines().size());
    }

    @Test
    void exposesOnlyTheEightRequestedLineFields() {
        assertArrayEquals(new String[] {
                "itemName", "qty", "batchNo", "expiryDate", "mrp", "rate", "hsnCode", "totalAmount"
        }, Arrays.stream(SupplierPdfLine.class.getRecordComponents())
                .map(component -> component.getName()).toArray(String[]::new));
    }

    @Test
    void matchesOnlyExactNormalizedHeaderSynonyms() {
        assertEquals(SupplierInvoiceColumnConfig.Column.ITEM_NAME, match("Item Description"));
        assertEquals(SupplierInvoiceColumnConfig.Column.BATCH_NO, match("B.No"));
        assertEquals(SupplierInvoiceColumnConfig.Column.TOTAL_AMOUNT, match("Net Amount"));
        assertNull(match("FQty"));
        assertNull(match("Free"));
        assertNull(match("Total Qty"));
        assertNull(match("Old MRP"));
        assertNull(match("G. Amt"));
    }

    @Test
    void mapsByHeaderPositionAndDoesNotShiftValuesAcrossBlankCells() {
        SupplierPdfInvoice invoice = service.parseRecognizedText(tsv(
                wordAt(100, 300, "Qty"),
                wordAt(300, 300, "Item"), wordAt(350, 300, "Description"),
                wordAt(600, 300, "Batch"), wordAt(800, 300, "Expiry"),
                wordAt(1000, 300, "MRP"), wordAt(1200, 300, "Rate"),
                wordAt(1400, 300, "HSN"), wordAt(1600, 300, "Total"),
                wordAt(1655, 300, "Amount"),
                wordAt(300, 360, "MEDICINE"), wordAt(600, 360, "B-1"),
                wordAt(800, 360, "09/28"), wordAt(1000, 360, "54.40"),
                wordAt(1200, 360, "15.20"), wordAt(1400, 360, "30049079"),
                wordAt(1600, 360, "30.40")));

        assertEquals(1, invoice.lines().size());
        SupplierPdfLine line = invoice.lines().get(0);
        assertNull(line.qty());
        assertEquals("B-1", line.batchNo());
        assertEquals(LocalDate.of(2028, 9, 30), line.expiryDate());
        assertEquals(new BigDecimal("54.40"), line.mrp());
        assertEquals(new BigDecimal("15.20"), line.rate());
        assertEquals("30049079", line.hsnCode());
        assertEquals(new BigDecimal("30.40"), line.totalAmount());
    }

    @Test
    void leavesLowConfidenceValuesNullAndStripsMergedOldMrpFromName() {
        SupplierPdfInvoice invoice = service.parseRecognizedText(tsv(
                wordAt(100, 300, "Qty"),
                wordAt(300, 300, "Item"), wordAt(350, 300, "Description"),
                wordAt(600, 300, "Batch"), wordAt(800, 300, "Expiry"),
                wordAt(1000, 300, "MRP"), wordAt(1200, 300, "Rate"),
                wordAt(1400, 300, "HSN"), wordAt(1600, 300, "Total"),
                wordAt(1655, 300, "Amount"),
                wordAt(300, 360, "CYRA-D"), wordAt(355, 360, "CAP"),
                wordAt(400, 360, "|"), wordAt(415, 360, "54.4"),
                wordAtConfidence(100, 360, 40, 45, "2"), wordAt(600, 360, "B-1"),
                wordAt(800, 360, "09/28"), wordAt(1000, 360, "54.40"),
                wordAt(1200, 360, "15.20"), wordAt(1400, 360, "30049079"),
                wordAt(1600, 360, "30.40")));

        assertEquals(1, invoice.lines().size());
        assertEquals("CYRA-D CAP", invoice.lines().get(0).itemName());
        assertNull(invoice.lines().get(0).qty());
    }

    @Test
    void parsesSingleAndDoubleDigitMonthExpiryToMonthEnd() {
        assertEquals(LocalDate.of(2028, 9, 30), AvenuesInvoiceOcrService.parseExpiry("9/28"));
        assertEquals(LocalDate.of(2027, 2, 28), AvenuesInvoiceOcrService.parseExpiry("02/2027"));
    }

    private SupplierPdfInvoice extractFixture(String fileName) throws IOException {
        try (InputStream input = getClass().getResourceAsStream("/invoices/" + fileName)) {
            if (input == null) throw new IOException("Missing invoice test fixture: " + fileName);
            return service.extract(new MockMultipartFile("file", fileName, "application/pdf", input.readAllBytes()));
        }
    }

    private static SupplierPdfLine lineContaining(SupplierPdfInvoice invoice, String itemName) {
        return invoice.lines().stream()
                .filter(line -> line.itemName() != null && line.itemName().contains(itemName))
                .findFirst().orElseThrow(() -> new AssertionError("Missing line item: " + itemName));
    }

    private static SupplierInvoiceColumnConfig.Column match(String header) {
        return SupplierInvoiceColumnConfig.match(SupplierInvoiceColumnConfig.normalize(header));
    }

    private static String tsv(String... rows) {
        return "level\tpage_num\tblock_num\tpar_num\tline_num\tword_num\tleft\ttop\twidth\theight\tconf\ttext\n"
                + String.join("\n", rows);
    }

    private static String wordAt(int left, int top, String text) {
        return wordAtConfidence(left, top, 40, 95, text);
    }

    private static String wordAtConfidence(int left, int top, int width, int confidence, String text) {
        return "5\t1\t1\t1\t1\t1\t" + left + "\t" + top + "\t" + width + "\t20\t"
                + confidence + "\t" + text;
    }
}
