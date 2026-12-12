package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.pharmacy.web.Dto.SupplierPdfInvoice;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class AvenuesInvoiceOcrServiceTest {
    @Test
    void parsesScannedLineFieldsAndMonthExpiryFromTesseractTsv() {
        String tsv = """
                level\\tpage_num\\tblock_num\\tpar_num\\tline_num\\tword_num\\tleft\\ttop\\twidth\\theight\\tconf\\ttext
                %s
                """.formatted(String.join("\n",
                word(300, "R-1"), word(470, "M-22"), word(600, "20"), word(700, "30"),
                word(800, "PAN"), word(865, "40MG"), word(960, "INJ"), word(1200, "22.00"),
                word(1400, "VIAL"), word(1550, "BATCH1"), word(1800, "09/28"),
                word(1950, "54.24"), word(2070, "30049099"), word(2200, "41.33"),
                word(2320, "0"), word(2450, "5"), word(2600, "12"), word(2720, "3.20"),
                word(2900, "100.00")));

        SupplierPdfInvoice invoice = new AvenuesInvoiceOcrService("tesseract").parseRecognizedText(tsv);

        assertEquals(1, invoice.lines().size());
        assertEquals("PAN 40MG INJ", invoice.lines().get(0).supplierItemName());
        assertEquals(20, invoice.lines().get(0).qty());
        assertEquals(30, invoice.lines().get(0).freeQty());
        assertEquals(LocalDate.of(2028, 9, 30), invoice.lines().get(0).expiryDate());
        assertEquals("BATCH1", invoice.lines().get(0).batchNo());
        assertEquals(12.0, invoice.lines().get(0).gstPercent().doubleValue());
        assertEquals(95.0, invoice.lines().get(0).fieldConfidence().get("gstPercent"));
        assertNotNull(invoice.lines().get(0).lowConfidenceFields());
    }

    @Test
    void parsesMonthYearExpiryToLastCalendarDay() {
        assertEquals(LocalDate.of(2028, 9, 30), AvenuesInvoiceOcrService.parseExpiry("09/28"));
        assertEquals(LocalDate.of(2027, 2, 28), AvenuesInvoiceOcrService.parseExpiry("02/2027"));
    }

    @Test
    void extractsAvenuesSupplierProfileAndReconstructsGstinChecksum() {
        String tsv = """
                level\\tpage_num\\tblock_num\\tpar_num\\tline_num\\tword_num\\tleft\\ttop\\twidth\\theight\\tconf\\ttext
                %s
                """.formatted(String.join("\n",
                wordAt(400, 300, "AVENUES"), wordAt(500, 400, "BENGALURU,"),
                wordAt(650, 400, "KARNATAKA-29"), wordAt(500, 520, "20B-KA-B22-188273"),
                wordAt(1650, 420, "7795339335"), wordAt(1650, 530, "BXBPR6933E"),
                wordAt(1650, 580, "1Z7")));

        SupplierPdfInvoice invoice = new AvenuesInvoiceOcrService("tesseract").parseRecognizedText(tsv);

        assertEquals("Avenues Pharma Distributors Private Limited", invoice.supplierName());
        assertEquals("29BXBPR6933E1Z7", invoice.supplierGstin());
        assertEquals("20B-KA-B22-188273", invoice.supplierDrugLicenceNo());
        assertEquals("7795339335", invoice.supplierPhone());
        assertEquals("BENGALURU, KARNATAKA-29", invoice.supplierAddress());
    }

    @Test
    void extractsInvoiceNumberFromPdfFileNameWhenHeaderOcrMissesIt() {
        String tsv = """
                level\\tpage_num\\tblock_num\\tpar_num\\tline_num\\tword_num\\tleft\\ttop\\twidth\\theight\\tconf\\ttext
                """;

        SupplierPdfInvoice invoice = new AvenuesInvoiceOcrService("tesseract")
                .parseRecognizedText(tsv, "Avenues_Pharma_Invoice_F-26-855686.pdf");

        assertEquals("F-26-855686", invoice.invoiceNo());
    }

    private static String word(int left, String text) {
        return wordAt(left, 700, text);
    }

    private static String wordAt(int left, int top, String text) {
        return "5\t1\t1\t1\t1\t1\t" + left + "\t" + top + "\t40\t20\t95\t" + text;
    }
}
