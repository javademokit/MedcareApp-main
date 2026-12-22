package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pharmacy.bill.BillAiExtractor;
import com.pharmacy.bill.BillTextReader;
import com.pharmacy.common.ApiException;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

/** Runs the real reader against a stand-in Ollama server (fixed replies, no model needed). */
class LocalBillReaderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final List<String> requests = new ArrayList<>();
    private HttpServer ollama;
    private int status = 200;
    private String reply;
    private String amounts = "{\"rows\":[]}";
    private String quantities = "{\"rows\":[]}";
    private String column = "{\"column\":[]}";
    private String header = "{\"invoiceNo\":\"\",\"invoiceDate\":\"\"}";
    private LocalBillReader service;

    @BeforeEach
    void setUp() throws Exception {
        ollama = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ollama.createContext("/api/chat", exchange -> {
            requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String asked = requests.get(requests.size() - 1);
            String answer = asked.contains("lastCell") ? amounts : asked.contains("free quantity column") ? quantities : asked.contains("right-most column (heading") ? column : asked.contains("top part") ? header : reply;
            byte[] body = JSON.writeValueAsBytes(Map.of("message", Map.of("content", answer)));
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        ollama.start();
        BillAiExtractor ai = new BillAiExtractor();
        ReflectionTestUtils.setField(ai, "ollamaBaseUrl", "http://127.0.0.1:" + ollama.getAddress().getPort());
        ReflectionTestUtils.setField(ai, "model", "llama3.2");
        ReflectionTestUtils.setField(ai, "visionModel", "qwen2.5vl:7b");
        ReflectionTestUtils.setField(ai, "timeoutSeconds", 20);
        ReflectionTestUtils.setField(ai, "visionTimeoutSeconds", 20);
        service = new LocalBillReader(new BillTextReader(), ai);
    }

    @AfterEach
    void stop() { ollama.stop(0); }

    @Test
    void digitalPdfUsesTextModelAndFillsBatchAndHsnFromTheLine() throws Exception {
        reply = """
                {"items":[{"qty":"10","freeQty":2,"itemName":"SARIDON TAB","batchNo":"","expiryDate":"06/28","hsn":"",
                "mrp":"1,250.50","sellRate":40.1,"lineAmount":401},
                {"qty":"5+1","itemName":"DOLO 650","batchNo":"AB123","expiryDate":"JAN-29","hsn":"30049011","mrp":30,"sellRate":20,"lineAmount":null}],
                "invoiceTotal":500,"invoiceNo":"MS11571","invoiceDate":"05/12/2026"}""";
        SupplierPdfInvoice invoice = service.extract(pdf("Invoice No MS11571 Date 05/12/2026", "SARIDON TAB 3CD1350 06/28 30049011 10 1250.50 40.10 401.00",
                "DOLO 650 AB123 JAN-29 30049011 5+1 30.00 20.00 100.00"));

        assertTrue(requests.get(0).contains("llama3.2"));
        assertEquals("MS11571", invoice.invoiceNo());
        assertEquals(LocalDate.of(2026, 12, 5), invoice.invoiceDate());
        var first = invoice.lines().get(0);
        assertEquals("3CD1350", first.batchNo());
        assertEquals("30049011", first.hsnCode());
        assertEquals(10, first.qty());
        assertEquals(new BigDecimal("1250.50"), first.mrp());
        assertEquals(LocalDate.of(2028, 6, 30), first.expiryDate());
        assertEquals(5, invoice.lines().get(1).qty());
        assertEquals(LocalDate.of(2029, 1, 31), invoice.lines().get(1).expiryDate());
        assertNull(invoice.lines().get(1).totalAmount());
        assertTrue(invoice.aiAssisted());
        assertFalse(invoice.reviewConfirmed());
        String warnings = String.join("\n", invoice.ocrWarnings());
        assertTrue(warnings.contains("free unit"));
        assertTrue(warnings.contains("5+1"));
        assertTrue(warnings.contains("no Total Amount"));
    }

    @Test
    void scanUsesThePrintedRowTotalAndHeaderNotACalculatedOne() throws Exception {
        reply = """
                {"items":[{"qty":6,"itemName":"DOXYKEM LB CAPS | 126.77","batchNo":"DLB26018ES","expiryDate":"8/28","mrp":128.85,"sellRate":45.10,"amount":772.8},
                {"qty":7,"itemName":"ESPILOC DSR CAP","batchNo":"ZC163E","expiryDate":"12-12-2026","sellRate":20.16},
                {"qty":15,"itemName":"NEOMOL IV","batchNo":"38T1190","sellRate":34.86}],"invoiceTotal":3764}""";
        amounts = """
                {"rows":[{"batchNo":"DLB26018 ES","expiry":"8/28","lastCell":"270.60"},{"batchNo":"2C163E","expiry":"","lastCell":"141.12"},
                {"batchNo":"38T1190","expiry":"","lastCell":"141.12"}]}""";
        column = "{\"column\":[\"VALUE\",\"270.60\",\"141.12\",\"522.90\",\"3584.47\"]}";
        quantities = "{\"rows\":[{\"qty\":\"6\"},{\"qty\":\"1\"},{\"qty\":\"15\",\"freeQty\":\"2\"}]}";
        header = "{\"invoiceNo\":\"R204376\",\"invoiceDate\":\"11-12-2001\"}";
        byte[] scan = Files.readAllBytes(Path.of("src/test/resources/invoices/renuka-r204376.pdf"));
        SupplierPdfInvoice invoice = service.extract(new MockMultipartFile("file", "r.pdf", "application/pdf", scan));
        assertEquals("DOXYKEM LB CAPS", invoice.lines().get(0).itemName());
        assertEquals(new BigDecimal("270.60"), invoice.lines().get(0).totalAmount());
        assertEquals(LocalDate.of(2028, 8, 31), invoice.lines().get(0).expiryDate());
        assertEquals(new BigDecimal("141.12"), invoice.lines().get(1).totalAmount());
        assertNull(invoice.lines().get(1).expiryDate());
        assertNull(invoice.lines().get(2).totalAmount());
        assertEquals(6, invoice.lines().get(0).qty());
        assertNull(invoice.lines().get(1).qty());
        assertEquals("R204376", invoice.invoiceNo());
        assertNull(invoice.invoiceDate());
    }

    @Test
    void scannedPdfUsesVisionModel() throws Exception {
        reply = """
                {"items":[{"qty":3,"itemName":"PAN 40","batchNo":"X12","expiryDate":"30-06-2028","hsn":"30049011",
                "mrp":90,"sellRate":60,"lineAmount":180}],"invoiceTotal":180}""";
        byte[] scan = Files.readAllBytes(Path.of("src/test/resources/invoices/renuka-r204376.pdf"));
        SupplierPdfInvoice invoice = service.extract(
                new MockMultipartFile("file", "renuka.pdf", "application/pdf", scan));

        assertEquals(5, requests.size());
        assertTrue(requests.get(0).contains("qwen2.5vl:7b"));
        assertTrue(requests.get(0).contains("\"images\""));
        assertEquals("PAN 40", invoice.lines().get(0).itemName());
        assertNull(invoice.invoiceNo());
    }

    @Test
    void photoUsesVisionModel() throws Exception {
        reply = """
                {"items":[{"qty":3,"itemName":"PAN 40","batchNo":"X12","hsn":"30049011"}],"invoiceTotal":180}""";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(300, 400,
                java.awt.image.BufferedImage.TYPE_INT_RGB), "jpg", out);
        SupplierPdfInvoice invoice = service.extract(
                new MockMultipartFile("file", "Bill.JPG", "image/jpeg", out.toByteArray()));
        assertTrue(requests.get(0).contains("qwen2.5vl:7b"));
        assertEquals("X12", invoice.lines().get(0).batchNo());
        assertThrows(ApiException.class, () -> service.extract(
                new MockMultipartFile("file", "bill.docx", "application/pdf", new byte[] {1})));
    }

    @Test
    void stoppedOllamaGivesAClearMessage() throws Exception {
        ollama.stop(0);
        ApiException error = assertThrows(ApiException.class, () -> service.extract(
                pdf("SARIDON TAB 3CD1350 06/28 30049011 10 1250.50 40.10 401.00")));
        assertTrue(error.getMessage().contains("Ollama"));
    }

    @Test
    void missingTextModelTellsWhichModelToDownload() throws Exception {
        status = 404;
        reply = "x";
        ApiException error = assertThrows(ApiException.class, () -> service.extract(
                pdf("SARIDON TAB 3CD1350 06/28 30049011 10 1250.50 40.10 401.00")));
        assertTrue(error.getMessage().contains("ollama pull llama3.2"));
    }

    private static MockMultipartFile pdf(String... rows) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream c = new PDPageContentStream(doc, page)) {
                c.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 9);
                c.beginText();
                c.newLineAtOffset(30, 700);
                for (String row : rows) { c.showText(row); c.newLineAtOffset(0, -15); }
                c.endText();
            }
            doc.save(out);
            return new MockMultipartFile("file", "bill.pdf", "application/pdf", out.toByteArray());
        }
    }
}
