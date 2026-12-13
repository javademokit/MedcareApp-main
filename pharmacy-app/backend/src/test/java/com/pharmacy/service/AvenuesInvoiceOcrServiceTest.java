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

    @Test
    void parsesSpacedInvoiceNumberAndDateCharactersFromHeader() {
        String tsv = """
                level\\tpage_num\\tblock_num\\tpar_num\\tline_num\\tword_num\\tleft\\ttop\\twidth\\theight\\tconf\\ttext
                %s
                """.formatted(String.join("\n",
                wordAt(1950, 360, "Inv"), wordAt(2020, 360, "No."),
                wordAt(2100, 360, "F"), wordAt(2130, 360, "-"),
                wordAt(2160, 360, "2"), wordAt(2190, 360, "6"),
                wordAt(2220, 360, "-"), wordAt(2250, 360, "8"),
                wordAt(2280, 360, "5"), wordAt(2310, 360, "5"),
                wordAt(2340, 360, "6"), wordAt(2370, 360, "8"),
                wordAt(2400, 360, "6"), wordAt(1950, 420, "Inv"),
                wordAt(2020, 420, "Date"), wordAt(2120, 420, "1"),
                wordAt(2150, 420, "1"), wordAt(2180, 420, "-"),
                wordAt(2210, 420, "1"), wordAt(2240, 420, "2"),
                wordAt(2270, 420, "-"), wordAt(2300, 420, "2"),
                wordAt(2330, 420, "0"), wordAt(2360, 420, "2"),
                wordAt(2390, 420, "6"), wordAt(1950, 470, "Rep"),
                wordAt(2000, 470, ":"), wordAt(2030, 470, "18"),
                wordAt(2060, 470, "-"), wordAt(2090, 470, "RAVIKUMAR"),
                wordAt(2250, 470, "B.N"), wordAt(1950, 510, "Sman"),
                wordAt(2020, 510, "Mob."), wordAt(2080, 510, ":"),
                wordAt(2110, 510, "9008457139"), wordAt(1950, 550, "ED"),
                wordAt(2000, 550, "Order"), wordAt(2070, 550, ":"),
                wordAt(2100, 550, "17770383")));

        SupplierPdfInvoice invoice = new AvenuesInvoiceOcrService("tesseract").parseRecognizedText(tsv);

        assertEquals("F-26-855686", invoice.invoiceNo());
        assertEquals(LocalDate.of(2026, 12, 11), invoice.invoiceDate());
        assertEquals("18", invoice.representativeCode());
        assertEquals("RAVIKUMAR B.N", invoice.representativeName());
        assertEquals("9008457139", invoice.salesmanMobile());
        assertEquals("17770383", invoice.edOrderNo());
    }

    private static String word(int left, String text) {
        return wordAt(left, 700, text);
    }

    private static String wordAt(int left, int top, String text) {
        return "5\t1\t1\t1\t1\t1\t" + left + "\t" + top + "\t40\t20\t95\t" + text;
    }
}
