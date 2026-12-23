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
    private String headerAgain = "{}";
    private String billTotal = "{}";
    private String middle = "{}";
    private String gst = "{}";
    private String gstRates = "{}";
    private LocalBillReader service;

    @BeforeEach
    void setUp() throws Exception {
        ollama = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ollama.createContext("/api/chat", exchange -> {
            requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String asked = requests.get(requests.size() - 1);
            String answer = asked.contains("lineTotal") ? amounts : asked.contains("free quantity column") ? quantities : asked.contains("only the row total column") ? column : asked.contains("gstRates") ? gstRates : asked.contains("\\\"gst\\\":[") ? gst : asked.contains("\\\"middle\\\"") ? middle : asked.contains("billTotal") ? billTotal : asked.contains("customer code") ? headerAgain : asked.contains("top part") ? header : reply;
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
        assertEquals(2, first.freeQty());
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
                {"rows":[{"batchNo":"DLB26018 ES","expiry":"8/28","lineTotal":"270.60"},{"batchNo":"2C163E","expiry":"","lineTotal":"141.12"},
                {"batchNo":"38T1190","expiry":"","lineTotal":"141.12"}]}""";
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
        assertEquals(new BigDecimal("522.90"), invoice.lines().get(2).totalAmount(),
                "141.12 belongs to the row above; the column reading fits this row");
        assertTrue(String.join("\n", invoice.ocrWarnings()).contains("could not be double-checked, row(s) 3"));
        assertEquals(6, invoice.lines().get(0).qty());
        assertEquals(7, invoice.lines().get(1).qty());
        assertTrue(String.join("\n", invoice.ocrWarnings()).contains("quantity was read as 7 and as 1"));
        assertEquals("R204376", invoice.invoiceNo());
        assertNull(invoice.invoiceDate());
    }

    /** The Avenues bill: pack read together with the batch, and the second reading missed a row. All totals used to be blank. */
    @Test
    void packBesideTheBatchAndAMissedRowDoNotBlankTheTotals() throws Exception {
        reply = """
                {"items":[{"qty":2,"itemName":"DOXY 1 L-DR FORTE CAPS","batchNo":"10 DXLF26078","expiryDate":"10/28","hsn":"30042049","mrp":118.85,"sellRate":90.55,"lineAmount":184.45},
                {"qty":2,"itemName":"BETADINE SOL 10%","batchNo":"100ML ML01426","expiryDate":"09/28","hsn":"30049087","mrp":103.95,"sellRate":83.16,"Total Amt":"171.13"},
                {"qty":20,"itemName":"PAN 40MG INJ","batchNo":"VIAL 26740051","expiryDate":"08/28","hsn":"30049039","mrp":54.24,"sellRate":41.33},
                {"qty":50,"itemName":"MONOCEF SB 1.5 GM INJECTION","batchNo":"1 DLG260306","expiryDate":"06/28","hsn":"30049099","mrp":230,"sellRate":175.24}],
                "invoiceTotal":15982}""";
        amounts = """
                {"rows":[{"batchNo":"DXLF26078","expiry":"10/28","hsn":"30042049","lineTotal":"184.45"},
                {"batchNo":"26740051","expiry":"08/28","hsn":"30049039","lineTotal":"841.90"},
                {"batchNo":"DLG260306","expiry":"06/28","hsn":"30049099","lineTotal":"8,924.10"}]}""";
        column = "{\"column\":[\"184.45\",\"171.13\",\"841.90\",\"8,924.10\",\"15,689.80\"]}";
        SupplierPdfInvoice invoice = service.extract(scan());
        assertEquals(List.of("184.45", "171.13", "841.90", "8924.10"),
                invoice.lines().stream().map(l -> l.totalAmount().toPlainString()).toList());
        assertNull(invoice.grandTotal(), "only 4 of the 13 rows are in this reply, so 15982 does not fit them");
        assertEquals(List.of("DXLF26078", "ML01426", "26740051", "DLG260306"),
                invoice.lines().stream().map(l -> l.batchNo()).toList());
    }

    /** The Vardhman bill prints HSN after Net Value, so an HSN code must never be shown as the total. */
    @Test
    void hsnInTheLastColumnIsNotTheTotal() throws Exception {
        reply = """
                {"items":[{"qty":10,"itemName":"GLYCOMET GP/0.5MG TAB","batchNo":"60002633","expiryDate":"12/27","hsn":"30049099","sellRate":67.72,"netValue":689.72},
                {"qty":2,"itemName":"SKINLITE CREAM","batchNo":"IB00079A","expiryDate":"12/27","hsn":"30049099","sellRate":223.93}]}""";
        amounts = """
                {"rows":[{"batchNo":"60002633","expiry":"12/27","hsn":"30049099","lineTotal":"30049099"},
                {"batchNo":"IB00079A","expiry":"12/27","hsn":"30049099","lineTotal":"30049099"}]}""";
        column = "{\"column\":[\"30049099\",\"30049099\"]}";
        SupplierPdfInvoice invoice = service.extract(scan());
        assertEquals(new BigDecimal("689.72"), invoice.lines().get(0).totalAmount());
        assertNull(invoice.lines().get(1).totalAmount());
    }

    @Test
    void grandTotalIsReadButOldDuesAreNot() throws Exception {
        String rows = """
                {"items":[{"qty":24,"itemName":"BALM GREEN","batchNo":"C0926031","hsn":"30049011","sellRate":39.42,"lineAmount":946.08},
                {"qty":24,"itemName":"BALM YELLOW","batchNo":"C6326063","hsn":"30049011","sellRate":39.43,"lineAmount":946.32},
                {"qty":42,"itemName":"SARIDON TAB","batchNo":"MH0726","hsn":"3004","sellRate":41.90,"lineAmount":1759.80}],"invoiceTotal":%s}""";
        reply = rows.formatted("3835.00");
        assertEquals(0, new BigDecimal("3835").compareTo(service.extract(scan()).grandTotal()));
        reply = rows.formatted("20734.00");
        SupplierPdfInvoice dues = service.extract(scan());
        assertNull(dues.grandTotal());
        assertTrue(String.join("\n", dues.ocrWarnings()).contains("20734"));
    }

    /** From a live run on the Avenues bill F-26-858903: the free quantity 1 was read as the quantity 5. */
    @Test
    void theRowTotalDecidesBetweenQuantityAndFreeQuantity() throws Exception {
        reply = """
                {"items":[{"qty":1,"itemName":"EMESET 4 TABS","batchNo":"6SN0242","expiryDate":"12/28","hsn":"30049035","sellRate":41.83}]}""";
        amounts = "{\"rows\":[{\"batchNo\":\"6SN0242\",\"expiry\":\"12/28\",\"hsn\":\"30049035\",\"lineTotal\":\"213.02\"}]}";
        quantities = "{\"rows\":[{\"qty\":\"5\",\"freeQty\":\"1\"}]}";
        SupplierPdfInvoice invoice = service.extract(scan());
        assertEquals(5, invoice.lines().get(0).qty());
        assertEquals(new BigDecimal("213.02"), invoice.lines().get(0).totalAmount());
    }

    /** From live runs: a customer code as invoice number, a bill date as expiry, and a common HSN given to the wrong row. */
    @Test
    void slipsSeenOnRealBillsAreCorrected() throws Exception {
        reply = """
                {"items":[{"qty":1,"itemName":"A TO Z","batchNo":"26490855","expiryDate":"12-12-2026","hsn":"30049099","sellRate":144.76},
                {"qty":1,"itemName":"B","batchNo":"EMV261991","expiryDate":"06/28","hsn":"30049099","sellRate":228.17},
                {"qty":1,"itemName":"C","batchNo":"CTE426003B","expiryDate":"08/28","hsn":"30049099","sellRate":207.21}]}""";
        amounts = """
                {"rows":[{"batchNo":"26490855","expiry":"5/29","hsn":"21069099","lineTotal":"147.44"},
                {"batchNo":"EMV261991","expiry":"06/28","hsn":"30049099","lineTotal":"232.38"},
                {"batchNo":"CTE426003B","expiry":"07/28","hsn":"30049099","lineTotal":"211.03"}]}""";
        header = "{\"invoiceNo\":\"15979\",\"invoiceDate\":\"\"}";
        headerAgain = "{\"invoiceNo\":\"F-26-855686\",\"invoiceDate\":\"\"}";
        SupplierPdfInvoice invoice = service.extract(scan());
        assertEquals("F-26-855686", invoice.invoiceNo());
        assertEquals("21069099", invoice.lines().get(0).hsnCode());
        assertNull(invoice.lines().get(0).expiryDate());
        assertEquals(LocalDate.of(2028, 7, 31), invoice.lines().get(2).expiryDate());
    }

    /** Live run on the tilted Avenues photo: values slipped one row, a row was repeated, old dues were taken as the total. */
    @Test
    void theEnlargedLookRepairsASlippedReading() throws Exception {
        reply = """
                {"items":[{"qty":6,"itemName":"BETNOVATE C","batchNo":"AP5N","expiryDate":"07/28","hsn":"30043200","mrp":230,"sellRate":175.24},
                {"qty":10,"itemName":"MONOCEF","batchNo":"DLJ260433","expiryDate":"08/28","hsn":"30049099","mrp":230,"sellRate":175.24},
                {"qty":10,"itemName":"MONOCEF","batchNo":"DLJ260433","expiryDate":"08/28","hsn":"30049099","mrp":287,"sellRate":218.66}],
                "invoiceTotal":132737.90}""";
        amounts = """
                {"rows":[{"batchNo":"AP5N","expiry":"07/28","hsn":"30043200","mrp":"80.3","rate":"61.18","lineTotal":"373.87"},
                {"batchNo":"DLJ260433","expiry":"08/28","hsn":"30049099","mrp":"230.0","rate":"175.24","lineTotal":"1,784.83"}]}""";
        column = "{\"column\":[\"373.87\",\"1,784.83\"]}";
        billTotal = "{\"billTotal\":\"2,159.00\"}";
        SupplierPdfInvoice invoice = service.extract(scan());
        assertEquals(2, invoice.lines().size());
        assertEquals(0, new BigDecimal("61.18").compareTo(invoice.lines().get(0).rate()));
        assertEquals(0, new BigDecimal("80.3").compareTo(invoice.lines().get(0).mrp()));
        assertEquals(0, new BigDecimal("2159").compareTo(invoice.grandTotal()));
    }

    /** Live runs: Ketorol's batch got the name Glycomet and a row was repeated; 08/28 was read as 03/28, 68.9 as 58.9. */
    @Test
    void namesFollowTheirBatchAndAThirdLookDecides() throws Exception {
        reply = """
                {"items":[{"qty":2,"itemName":"GLYCOMET GP 2 TABS","batchNo":"60003219","expiryDate":"08/28","hsn":"30049099","mrp":189,"sellRate":144},
                {"qty":2,"itemName":"GLYCOMET GP 2 TABS","batchNo":"E2602278","expiryDate":"09/29","hsn":"30049067","mrp":201.05,"sellRate":153.18},
                {"qty":2,"itemName":"KETOROL DT TABS","batchNo":"60003269","expiryDate":"09/28","hsn":"30049099","mrp":131.9,"sellRate":100.5},
                {"qty":2,"itemName":"GLYCOMET GP 1 TABS","batchNo":"60003269","expiryDate":"09/28","hsn":"30049099","mrp":131.9,"sellRate":100.5}]}""";
        amounts = """
                {"rows":[{"batchNo":"60003219","expiry":"03/28","hsn":"30049099","mrp":"139.0","rate":"144.0","lineTotal":"293.32"},
                {"batchNo":"E2502278","expiry":"09/29","hsn":"30049067","mrp":"201.05","rate":"153.18","lineTotal":"312.03"},
                {"batchNo":"60003269","expiry":"09/28","hsn":"30049099","mrp":"181.9","rate":"100.5","lineTotal":"204.71"}]}""";
        quantities = """
                {"rows":[{"qty":"2","itemName":"GLYCOMET GP 2 TABS | 201.6"},{"qty":"2","itemName":"KETOROL DT TABS | 214.45"},{"qty":"2","itemName":"GLYCOMET GP 1 TABS"}]}""";
        middle = """
                {"middle":[{"batchNo":"60003219","expiry":"08/28","mrp":"189.0"},{"batchNo":"E2602278","expiry":"09/29","mrp":"201.05"},
                {"batchNo":"60003269","expiry":"","mrp":"131.9"}]}""";
        var lines = service.extract(scan()).lines();
        assertEquals(List.of("GLYCOMET GP 2 TABS", "KETOROL DT TABS", "GLYCOMET GP 1 TABS"), lines.stream().map(l -> l.itemName()).toList());
        assertEquals(List.of("60003219", "E2602278", "60003269"), lines.stream().map(l -> l.batchNo()).toList());
        assertEquals(LocalDate.of(2028, 8, 31), lines.get(0).expiryDate());
        assertNull(lines.get(2).expiryDate(), "the cell is empty on the closer look");
        assertEquals(0, new BigDecimal("131.9").compareTo(lines.get(2).mrp()));
    }

    @Test
    void differentReadingsAreFilledInWithAWarning() throws Exception {
        reply = """
                {"items":[{"qty":2,"itemName":"BETADINE","batchNo":"ML01426","expiryDate":"09/28","hsn":"30049087","sellRate":83.16,"lineAmount":171.13}]}""";
        amounts = "{\"rows\":[{\"batchNo\":\"ML01426\",\"expiry\":\"08/28\",\"hsn\":\"30045087\",\"lineTotal\":\"171.13\"}]}";
        SupplierPdfInvoice invoice = service.extract(scan());
        assertEquals("30045087", invoice.lines().get(0).hsnCode(), "the enlarged look wins, with a warning");
        assertTrue(String.join("\n", invoice.ocrWarnings()).contains("HSN was read as 30049087 and as 30045087"));
        assertEquals(LocalDate.of(2028, 8, 31), invoice.lines().get(0).expiryDate());
        assertEquals(new BigDecimal("171.13"), invoice.lines().get(0).totalAmount());
    }

    @Test
    void aFailedCheckKeepsTheTotalsAlreadyRead() throws Exception {
        reply = """
                {"items":[{"qty":24,"itemName":"AMRUTANJAN GREEN STRONG BALM","batchNo":"C0926031","hsn":"30049011","sellRate":39.42,"lineAmount":"946.08"}]}""";
        amounts = "not json";
        column = "not json";
        quantities = "not json";
        SupplierPdfInvoice invoice = service.extract(scan());
        assertEquals(new BigDecimal("946.08"), invoice.lines().get(0).totalAmount());
        assertTrue(String.join("\n", invoice.ocrWarnings()).contains("could not be double-checked"));
    }

    @Test
    void packFreeQuantityAndGstAreRead() throws Exception {
        reply = """
                {"items":[{"qty":20,"itemName":"PAN 40MG INJ","batchNo":"26740051","expiryDate":"08/28","hsn":"30049039","mrp":54.24,"sellRate":41.33},
                {"qty":2,"itemName":"DOXY","batchNo":"DXLF26078","expiryDate":"10/28","hsn":"30042049","mrp":118.85,"sellRate":90.55,"freeQty":10}]}""";
        amounts = """
                {"rows":[{"batchNo":"26740051","expiry":"08/28","hsn":"30049039","lineTotal":"841.90"},
                {"batchNo":"DXLF26078","expiry":"10/28","hsn":"30042049","lineTotal":"184.45"}]}""";
        quantities = """
                {"rows":[{"qty":"20","freeQty":"30","itemName":"PAN 40MG INJ","pack":"VIAL"},{"qty":"2","freeQty":"","itemName":"DOXY","pack":"10"}]}""";
        gstRates = "{\"gstRates\":[\"5\",\"12\"]}";
        gst = "{\"gst\":[\"5\",\"6 6\"]}";
        var lines = service.extract(scan()).lines();
        assertEquals(30, lines.get(0).freeQty());
        assertEquals(1, lines.get(0).unitsPerPack());
        assertEquals(0, lines.get(1).freeQty());
        assertEquals(10, lines.get(1).unitsPerPack());
        assertEquals(List.of("VIAL", "10"), lines.stream().map(l -> l.pack()).toList());
        assertEquals(List.of("5", "12"), lines.stream().map(l -> l.gstPercent().toPlainString()).toList());
    }

    @Test
    void oneGstRateIsUsedForEveryRow() throws Exception {
        reply = """
                {"items":[{"qty":2,"itemName":"A","batchNo":"DXLF26078","hsn":"30042049","sellRate":90.55},
                {"qty":2,"itemName":"B","batchNo":"ML01426","hsn":"30049087","sellRate":83.16}]}""";
        gstRates = "{\"gstRates\":[\"5\",\"8.78\"]}";
        assertEquals(List.of("5", "5"), service.extract(scan()).lines().stream().map(l -> l.gstPercent().toPlainString()).toList());
        gstRates = "{\"gstRates\":[]}";
        gst = "{\"gst\":[\"5\"]}";
        assertEquals(List.of("5", "5"), service.extract(scan()).lines().stream().map(l -> l.gstPercent().toPlainString()).toList());
    }

    @Test
    void packSizesFromRealBills() {
        String[][] packs = {{"10", "10"}, {"15*S", "15"}, {"15'S", "15"}, {"15`S", "15"}, {"10S", "10"}, {"10X20", "20"}, {"20X10", "10"},
                {"30", "30"}, {"1", "1"}, {"100ML", "1"}, {"21.8 GM", "1"}, {"1.5GM", "1"}, {"30GMS", "1"}, {"VIAL", "1"}, {"8ML", "1"}};
        for (String[] pack : packs) assertEquals(Integer.valueOf(pack[1]), LocalBillReader.unitsPerPack(pack[0]), pack[0]);
        for (String unclear : new String[]{"100'S", "", null, "ABC"}) assertNull(LocalBillReader.unitsPerPack(unclear));
        String[][] rates = {{"5", "5"}, {"5%", "5"}, {"2.5 2.5", "5"}, {"2.5", "5"}, {"9", "18"}, {"6 6", "12"}, {"12", "12"}, {"0", "0"}};
        for (String[] rate : rates) assertEquals(new BigDecimal(rate[1]), LocalBillReader.gstRate(rate[0]), rate[0]);
        assertNull(LocalBillReader.gstRate("8.78"));
        assertNull(LocalBillReader.gstRate(""));
    }

    @Test
    void onlyThePackIsRemovedFromABatch() {
        assertEquals("EC26287", LocalBillReader.withoutPack("15*S EC26287"));
        assertEquals("CW3L", LocalBillReader.withoutPack("25GM CW3L"));
        for (String batch : new String[]{"26490855", "DLB26018 ES", "UCD-26462B", "6382.56SB1", "38T1190"})
            assertEquals(batch, LocalBillReader.withoutPack(batch));
    }

    private static MockMultipartFile scan() throws Exception {
        return new MockMultipartFile("file", "scan.pdf", "application/pdf",
                Files.readAllBytes(Path.of("src/test/resources/invoices/renuka-r204376.pdf")));
    }

    @Test
    void scannedPdfUsesVisionModel() throws Exception {
        reply = """
                {"items":[{"qty":3,"itemName":"PAN 40","batchNo":"X12","expiryDate":"30-06-2028","hsn":"30049011",
                "mrp":90,"sellRate":60,"lineAmount":180}],"invoiceTotal":180}""";
        byte[] scan = Files.readAllBytes(Path.of("src/test/resources/invoices/renuka-r204376.pdf"));
        SupplierPdfInvoice invoice = service.extract(
                new MockMultipartFile("file", "renuka.pdf", "application/pdf", scan));

        assertEquals(8, requests.size());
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
