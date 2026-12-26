package com.pharmacy.billtext;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.pharmacy.bill.BillExtractionException;
import com.pharmacy.bill.BillTextReader;
import com.pharmacy.common.ApiException;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

class BillTextFileServiceTest {
    @TempDir Path temp;
    private final BillTextReader texts = mock(BillTextReader.class);
    private final BillOcr ocr = mock(BillOcr.class);
    private BillTextFileService service;

    @BeforeEach
    void setUp() {
        service = new BillTextFileService(texts, ocr, temp.resolve("bill-text").toString());
    }

    private static MockMultipartFile file(String name) {
        return new MockMultipartFile("file", name, null, new byte[]{1});
    }

    private static BillOcr.Read read(String text) {
        return new BillOcr.Read(text, null);
    }

    /** An invoice as a billing program prints it: ruled columns, or only headings above the values. */
    private static byte[] invoice(boolean ruled) throws Exception {
        String[] head = {"MFR", "QTY", "DESCRIPTION", "BATCH", "EXP", "HSN", "MRP", "RATE", "GST", "VALUE"};
        int[] at = {40, 80, 115, 260, 325, 365, 420, 465, 505, 540};
        String[][] rows = {{"AMRU", "24", "GREEN BALM 8ML", "C0926031", "5/29", "30049011", "46.00", "39.42", "5", "946.08"},
                {"PIRA", "42", "SARIDON TAB", "MH0726", "11/28", "30049099", "55.00", "41.90", "5", "1759.80"},
                {"CIPL", "3", "DYTOR 40 TABS", "6SB0815", "8/29", "30049099", "98.38", "10.00", "5", "31.00"}};
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream out = new PDPageContentStream(doc, page)) {
                out.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 8);
                for (int r = -1; r < rows.length; r++) for (int c = 0; c < head.length; c++) {
                    out.beginText();
                    out.newLineAtOffset(at[c], 640 - 14 * (r + 1));
                    out.showText(r < 0 ? head[c] : rows[r][c]);
                    out.endText();
                }
                for (int c = 0; ruled && c <= at.length; c++) {
                    float x = c < at.length ? at[c] - 4 : 585;
                    out.moveTo(x, 655);
                    out.lineTo(x, 590);
                    out.stroke();
                }
            }
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            doc.save(bytes);
            return bytes.toByteArray();
        }
    }

    @Test
    void aDigitalInvoiceBecomesATableAndItsSumsAreChecked() throws Exception {
        for (boolean ruled : new boolean[]{true, false}) {
            BillTable table = BillPdfText.read(ocr, invoice(ruled), "text").get(0).table();

            assertEquals(List.of("MFR", "Qty", "Item", "Batch", "Exp", "HSN", "MRP", "Rate", "GST%", "Amount"), table.headings());
            assertEquals(List.of("AMRU", "24", "GREEN BALM 8ML", "C0926031", "5/29", "30049011", "46.00", "39.42", "5", "946.08"), table.rows().get(0).cells());
            assertEquals(List.of(true, true, false), table.rows().stream().map(BillTable.Row::correct).toList(), "3 x 10.00 is not 31.00");
            String text = BillTextFormatter.format("a.pdf", java.time.LocalDateTime.now(), true, List.of(new BillOcr.Read("x", table)));
            assertTrue(text.contains("| SARIDON TAB    | MH0726   | 11/28 |") && text.contains("CHECK"), text);
        }
    }

    @Test
    void aRowWithoutItsAmountIsNeverCalledCorrect() {
        List<BillTable.Kind> kinds = List.of(BillTable.Kind.ITEM, BillTable.Kind.QTY, BillTable.Kind.RATE, BillTable.Kind.GST, BillTable.Kind.GST_AMOUNT, BillTable.Kind.TOTAL);
        String[] row = {"PAN", "20", "41.33", "5", "41.33"};
        List<BillCells.Seen> seen = java.util.stream.IntStream.range(0, row.length).mapToObj(c -> new BillCells.Seen(0, c, 50, new BillOcr.Word(row[c], 0, 40, 10, 60, 95, 0))).toList();

        BillTable.Row read = BillCells.choose(kinds.stream().map(k -> k.label).toList(), kinds, List.of(50.0), seen, 0, 100).rows().get(0);

        assertEquals(false, read.correct());
        assertEquals(List.of(5), read.doubtful());
    }

    @Test
    void valuesAreCleanedButNeverInvented() {
        assertEquals("1049.08", BillCells.clean(BillTable.Kind.TOTAL, "| 1,049.08 |"));
        assertEquals("08/28", BillCells.clean(BillTable.Kind.EXP, "|08/28"));
        assertEquals("100'S", BillCells.clean(BillTable.Kind.PACK, "100\u00b0S"));
        assertEquals("2.5 2.5", BillCells.clean(BillTable.Kind.GST, "2-5 2.5"));
        assertEquals("", BillCells.clean(BillTable.Kind.RATE, "|"));
    }

    @Test
    void digitalPdfKeepsItsOwnTextAndNeedsNoOcr() throws Exception {
        when(texts.pdfTextLayer(any())).thenReturn("MAHENDRA SALES\n\nGRAND TOTAL 3835.00");

        Path saved = service.extractToTextFile(new MockMultipartFile("file", "invoice MS11571.pdf", null, invoice(true)));

        assertTrue(saved.getFileName().toString().matches("invoice-MS11571_\\d{8}-\\d{6}\\.txt"));
        String text = Files.readString(saved);
        assertTrue(text.contains("Method  : text stored in the PDF (exact)"));
        assertTrue(text.contains("MAHENDRA SALES\r\nGRAND TOTAL 3835.00"));
        verifyNoInteractions(ocr);
    }

    @Test
    void scannedPdfAndPhotoAreReadWithOcr() throws Exception {
        when(ocr.read(any(), eq(true))).thenReturn(List.of(read("first"), read("second")));
        when(ocr.read(any(), eq(false))).thenReturn(List.of(read("SARIDON TAB 41.90")));

        String scan = Files.readString(service.extractToTextFile(file("scan.pdf")));
        String photo = Files.readString(service.extractToTextFile(file("photo.jpg")));

        assertTrue(scan.contains("PAGE 1") && scan.contains("PAGE 2") && scan.contains("can be misread"));
        assertTrue(photo.contains("SARIDON TAB 41.90") && !photo.contains("PAGE 1"));
    }

    @Test
    void aBillWithoutTextLeavesNoFile() {
        when(ocr.read(any(), anyBoolean())).thenReturn(List.of(read(" ")));
        assertThrows(BillExtractionException.class, () -> service.extractToTextFile(file("blank.jpg")));
        assertFalse(Files.exists(temp.resolve("bill-text")));
    }

    @Test
    void neverOverwritesAndNeverLeavesTheFolder() {
        when(ocr.read(any(), anyBoolean())).thenReturn(List.of(read("text")));
        Path first = service.extractToTextFile(file("../../VE/26:51136.jpg")), second = service.extractToTextFile(file("../../VE/26:51136.jpg"));

        assertNotEquals(first, second);
        for (Path saved : List.of(first, second)) {
            assertEquals(temp.resolve("bill-text"), saved.getParent());
            assertTrue(saved.getFileName().toString().startsWith("VE-26-51136_"));
        }
    }

    @Test
    void refusesAnEmptyUpload() {
        assertThrows(ApiException.class, () -> service.extractToTextFile(new MockMultipartFile("file", new byte[0])));
    }

    @Test
    void aMissingTesseractGivesAClearMessage() {
        BufferedImage page = new BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        assertDoesNotThrow(() -> javax.imageio.ImageIO.write(page, "png", png));
        BillExtractionException e = assertThrows(BillExtractionException.class,
                () -> new BillOcr("/no/such/tesseract").read(png.toByteArray(), false));
        assertTrue(e.getMessage().contains("brew install tesseract"));
    }

    @Test
    void shadowsAreRemovedAndTheSlopeIsFound() {
        BufferedImage page = new BufferedImage(1600, 1200, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < 1200; y++)
            for (int x = 0; x < 1600; x++) page.getRaster().setSample(x, y, 0, 110 + x * 130 / 1600); // dark on the left
        Graphics2D g = page.createGraphics();
        g.rotate(Math.toRadians(2), 800, 600);
        g.setColor(new Color(30, 30, 30));
        for (int y = 200; y < 900; y += 40) for (int x = 200; x < 1400; x += 14) g.fillRect(x, y, 8, 12);
        g.dispose();

        BufferedImage clean = BillOcr.withoutShadows(page);

        assertTrue(clean.getRaster().getSample(100, 60, 0) > 235, "the dark side of the paper must become white");
        assertEquals(2.0, BillOcr.tilt(clean), 0.2);
    }

    @Test
    void theClothAroundTheBillIsIgnoredButThePrintStays() {
        BufferedImage page = new BufferedImage(1000, 800, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = page.createGraphics();
        g.setColor(new Color(200, 60, 50));
        g.fillRect(0, 0, 1000, 800);
        g.setColor(new Color(215, 212, 205));
        g.fillRect(200, 100, 600, 600);
        g.setColor(Color.BLACK);
        g.fillRect(400, 300, 6, 20);
        g.dispose();
        BufferedImage clean = new BufferedImage(1000, 800, BufferedImage.TYPE_BYTE_GRAY); // all black

        BillOcr.onlyPaper(page, clean);

        assertEquals(255, clean.getRaster().getSample(50, 400, 0));
        assertEquals(0, clean.getRaster().getSample(402, 310, 0));
    }
}
