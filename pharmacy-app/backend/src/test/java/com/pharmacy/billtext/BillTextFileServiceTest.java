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

    @Test
    void digitalPdfKeepsItsOwnTextAndNeedsNoOcr() throws Exception {
        when(texts.pdfTextLayer(any())).thenReturn("MAHENDRA SALES\n\nGRAND TOTAL 3835.00");

        Path saved = service.extractToTextFile(file("invoice MS11571.pdf"));

        assertTrue(saved.getFileName().toString().matches("invoice-MS11571_\\d{8}-\\d{6}\\.txt"));
        String text = Files.readString(saved);
        assertTrue(text.contains("Method  : text stored in the PDF (exact)"));
        assertTrue(text.contains("MAHENDRA SALES\r\nGRAND TOTAL 3835.00"));
        verifyNoInteractions(ocr);
    }

    @Test
    void scannedPdfAndPhotoAreReadWithOcr() throws Exception {
        when(ocr.read(any(), eq(true))).thenReturn(List.of("first", "second"));
        when(ocr.read(any(), eq(false))).thenReturn(List.of("SARIDON TAB 41.90"));

        String scan = Files.readString(service.extractToTextFile(file("scan.pdf")));
        String photo = Files.readString(service.extractToTextFile(file("photo.jpg")));

        assertTrue(scan.contains("PAGE 1") && scan.contains("PAGE 2") && scan.contains("can be misread"));
        assertTrue(photo.contains("SARIDON TAB 41.90") && !photo.contains("PAGE 1"));
    }

    @Test
    void aBillWithoutTextLeavesNoFile() {
        when(ocr.read(any(), anyBoolean())).thenReturn(List.of(" "));
        assertThrows(BillExtractionException.class, () -> service.extractToTextFile(file("blank.jpg")));
        assertFalse(Files.exists(temp.resolve("bill-text")));
    }

    @Test
    void neverOverwritesAndNeverLeavesTheFolder() {
        when(ocr.read(any(), anyBoolean())).thenReturn(List.of("text"));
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
