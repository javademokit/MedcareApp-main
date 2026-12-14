package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.pharmacy.web.Dto.SupplierPdfInvoice;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class AvenuesInvoiceOcrServiceTest {
    @Test
    void extractsFooterAmountsAndDistinguishesTotalQuantityFromItemCount() {
        String tsv = """
                level\\tpage_num\\tblock_num\\tpar_num\\tline_num\\tword_num\\tleft\\ttop\\twidth\\theight\\tconf\\ttext
                %s
                """.formatted(String.join("\n",
                wordAt(2707, 1922, "Goods"), wordAt(2792, 1921, "Value"), wordAt(3117, 1911, "15689.80"),
                wordAt(2707, 1971, "Disc."), wordAt(2773, 1970, "Value"), wordAt(3155, 1959, "469.03"),
                wordAt(2707, 2021, "Sch."), wordAt(2792, 2020, "Value"), wordAt(3155, 2009, ".00"),
                wordAt(2707, 2071, "TCS"), wordAt(2792, 2070, "Amount"), wordAt(3155, 2059, ".00"),
                wordAt(2709, 2127, "GST"), wordAt(2767, 2126, "Value"), wordAt(3155, 2113, "761.06"),
                wordAt(2707, 2171, "Adj."), wordAt(2792, 2170, "Value"), wordAt(3155, 2159, ".00"),
                wordAt(2707, 2221, "DN."), wordAt(2792, 2220, "Value"), wordAt(3155, 2209, ".00"),
                wordAt(2712, 2274, "Rounding"), wordAt(3199, 2257, "AT"), wordAt(3207, 2257, ".17"),
                wordAt(2711, 2320, "Invoice"), wordAt(2804, 2336, "Amt"),
                wordAtSized(3083, 2322, 10, "1"), wordAtSized(3101, 2314, 60, "5982.00"),
                wordAt(1317, 1979, "Total"), wordAt(1398, 1979, "41"),
                wordAt(423, 2356, "Total"), wordAt(517, 2356, "Items"), wordAt(618, 2356, "13"),
                wordAt(739, 2354, "Total"), wordAt(824, 2354, "Qty"), wordAt(892, 2351, ":134"),
                wordAt(1066, 2345, "F.Qty"), wordAt(1157, 2346, ":45.0")));

        SupplierPdfInvoice invoice = new AvenuesInvoiceOcrService("tesseract").parseRecognizedText(tsv);

        assertEquals(new BigDecimal("15689.80"), invoice.footer().goodsValue());
        assertEquals(new BigDecimal("469.03"), invoice.footer().discountValue());
        assertEquals(new BigDecimal("0.00"), invoice.footer().schemeValue());
        assertEquals(new BigDecimal("0.00"), invoice.footer().tcsAmount());
        assertEquals(new BigDecimal("761.06"), invoice.footer().gstValue());
        assertEquals(new BigDecimal("0.00"), invoice.footer().adjustmentValue());
        assertEquals(new BigDecimal("0.00"), invoice.footer().debitNoteValue());
        assertEquals(new BigDecimal("0.17"), invoice.footer().rounding());
        assertEquals(new BigDecimal("15982.00"), invoice.footer().invoiceAmount());
        assertEquals(134, invoice.footer().totalQty());
        assertEquals(45, invoice.footer().totalFreeQty());
    }

    @Test
    void doesNotReadLetterOInFooterLabelsAsMoney() {
        String tsv = """
                level\\tpage_num\\tblock_num\\tpar_num\\tline_num\\tword_num\\tleft\\ttop\\twidth\\theight\\tconf\\ttext
                %s
                """.formatted(String.join("\n",
                wordAt(2712, 2274, "Rounding"), wordAt(2800, 2274, "Amount"),
                wordAt(3207, 2257, "O.17"), wordAt(2711, 2320, "Invoice"),
                wordAt(2804, 2336, "Amount")));

        SupplierPdfInvoice invoice = new AvenuesInvoiceOcrService("tesseract").parseRecognizedText(tsv);

        assertEquals(new BigDecimal("0.17"), invoice.footer().rounding());
        assertNull(invoice.footer().invoiceAmount());
    }

    @Test
    void infersMissingRoundingWhenAllFooterTotalsReconcile() {
        String tsv = """
                level\\tpage_num\\tblock_num\\tpar_num\\tline_num\\tword_num\\tleft\\ttop\\twidth\\theight\\tconf\\ttext
                %s
                """.formatted(String.join("\n",
                wordAt(2707, 1922, "Goods"), wordAt(2792, 1921, "Value"), wordAt(3117, 1911, "15689.80"),
                wordAt(2707, 1971, "Disc."), wordAt(2792, 1970, "Value"), wordAt(3155, 1959, "469.03"),
                wordAt(2707, 2021, "Sch."), wordAt(2792, 2020, "Value"), wordAt(3155, 2009, ".00"),
                wordAt(2707, 2071, "TCS"), wordAt(2792, 2070, "Amount"), wordAt(3155, 2059, ".00"),
                wordAt(2709, 2127, "GST"), wordAt(2792, 2126, "Value"), wordAt(3155, 2113, "761.06"),
                wordAt(2707, 2171, "Adj."), wordAt(2792, 2170, "Value"), wordAt(3155, 2159, ".00"),
                wordAt(2707, 2221, "DN."), wordAt(2792, 2220, "Value"), wordAt(3155, 2209, ".00"),
                wordAt(2712, 2274, "Rounding"), wordAt(2711, 2320, "Invoice"),
                wordAt(2804, 2336, "Amt"), wordAt(3083, 2316, "15982.00")));

        SupplierPdfInvoice invoice = new AvenuesInvoiceOcrService("tesseract").parseRecognizedText(tsv);

        assertEquals(new BigDecimal("0.17"), invoice.footer().rounding());
    }

    @Test
    void prefersHigherConfidenceFreeQuantityWhenOcrPassesDisagree() {
        String tsv = """
                level\\tpage_num\\tblock_num\\tpar_num\\tline_num\\tword_num\\tleft\\ttop\\twidth\\theight\\tconf\\ttext
                %s
                """.formatted(String.join("\n",
                wordAtConfidence(1066, 2349, 64, 78, "F.Qty"),
                wordAtConfidence(1157, 2347, 40, 71, ":450"),
                wordAtConfidence(1168, 2356, 40, 89, ":45.0")));

        SupplierPdfInvoice invoice = new AvenuesInvoiceOcrService("tesseract").parseRecognizedText(tsv);

        assertEquals(45, invoice.footer().totalFreeQty());
    }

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
        return wordAtSized(left, top, 40, text);
    }

    private static String wordAtSized(int left, int top, int width, String text) {
        return wordAtConfidence(left, top, width, 95, text);
    }

    private static String wordAtConfidence(int left, int top, int width, int confidence, String text) {
        return "5\t1\t1\t1\t1\t1\t" + left + "\t" + top + "\t" + width + "\t20\t"
                + confidence + "\t" + text;
    }
}
