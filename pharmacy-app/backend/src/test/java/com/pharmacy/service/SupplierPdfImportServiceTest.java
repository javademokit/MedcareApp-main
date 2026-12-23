package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Batch;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.StockMovement;
import com.pharmacy.model.Supplier;
import com.pharmacy.model.SupplierInvoiceDocument;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.SupplierItemMapRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.SupplierPdfImportRequest;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.mock.web.MockMultipartFile;

@ExtendWith(MockitoExtension.class)
class SupplierPdfImportServiceTest {
    private static final String SUPPLIER_ID = "supplier-1";
    @Mock private LocalBillReader billReader;
    @Mock private SupplierRepository suppliers;
    @Mock private MedicineRepository medicines;
    @Mock private SupplierItemMapRepository itemMaps;
    @Mock private GrnRepository grns;
    @Mock private MongoTemplate mongo;
    private SupplierPdfImportService service;

    @BeforeEach
    void setUp() {
        BranchContextTestSupport.setBranch("branch-1");
        service = new SupplierPdfImportService(billReader, suppliers, medicines, itemMaps, grns, mongo);
        lenient().when(suppliers.findById(SUPPLIER_ID)).thenReturn(Optional.of(
                Supplier.builder().id(SUPPLIER_ID).name("Supplier").gstin("GSTIN").build()));
        lenient().when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase(SUPPLIER_ID, "INV-1"))
                .thenReturn(false);
        lenient().when(grns.existsBySupplierGstinAndSupplierInvoiceNoIgnoreCase("GSTIN", "INV-1"))
                .thenReturn(false);
        lenient().when(grns.save(any(Grn.class))).thenAnswer(call -> {
            Grn saved = call.getArgument(0);
            if (saved.getId() == null) saved.setId("purchase-1");
            return saved;
        });
        lenient().when(mongo.save(any(SupplierInvoiceDocument.class))).thenAnswer(call -> {
            SupplierInvoiceDocument document = call.getArgument(0);
            document.setId("document-1");
            return document;
        });
    }

    @AfterEach
    void clearBranch() {
        BranchContextTestSupport.clear();
    }

    @Test
    void savesOnlyEightLineFieldsWithoutReceivingStock() {
        Grn saved = service.importReviewed(new SupplierPdfImportRequest(SUPPLIER_ID, invoice(line())),
                pdf());

        assertEquals("ACTIVE", saved.getStatus());
        assertFalse(saved.getStockReceived());
        assertEquals("INV-1", saved.getSupplierInvoiceNo());
        assertEquals("Medicine", saved.getItems().get(0).getSupplierItemName());
        assertEquals(2, saved.getItems().get(0).getQty());
        assertEquals("B-1", saved.getItems().get(0).getBatchNo());
        assertEquals(LocalDate.of(2028, 9, 30), saved.getItems().get(0).getExpiryDate());
        assertEquals(new BigDecimal("54.40"), saved.getItems().get(0).getMrp());
        assertEquals(new BigDecimal("15.20"), saved.getItems().get(0).getRate());
        assertEquals("30049079", saved.getItems().get(0).getHsnCode());
        assertEquals(new BigDecimal("30.40"), saved.getItems().get(0).getLineTotal());
        assertNull(saved.getItems().get(0).getPack());
        assertNull(saved.getItems().get(0).getGstPercent());

        ArgumentCaptor<SupplierInvoiceDocument> document = ArgumentCaptor.forClass(SupplierInvoiceDocument.class);
        verify(mongo).save(document.capture());
        assertEquals("purchase-1", document.getValue().getGrnId());
        assertEquals("branch-1", document.getValue().getBranchId());
        assertEquals("%PDF-1.4\n", new String(document.getValue().getContent(), StandardCharsets.UTF_8));
        verify(mongo, never()).save(any(Batch.class));
        verify(mongo, never()).insert(any(StockMovement.class));
        verify(itemMaps, never()).save(any());
    }

    @Test
    void typedGrandTotalBecomesThePurchaseTotal() {
        SupplierPdfInvoice typed = new SupplierPdfInvoice("INV-1", LocalDate.of(2026, 12, 13), List.of(line()),
                List.of(), true, true, new BigDecimal("32.00"));
        Grn saved = service.importReviewed(new SupplierPdfImportRequest(SUPPLIER_ID, typed), pdf());
        assertEquals(new BigDecimal("32.00"), saved.getTotal());
        assertEquals(new BigDecimal("30.40"), saved.getSubtotal());

        SupplierPdfInvoice zero = new SupplierPdfInvoice("INV-1", LocalDate.of(2026, 12, 13), List.of(line()),
                List.of(), true, true, BigDecimal.ZERO);
        assertThrows(ApiException.class, () -> service.importReviewed(
                new SupplierPdfImportRequest(SUPPLIER_ID, zero), pdf()));
    }

    @Test
    void duplicateInvoiceIsRejectedBeforeSaving() {
        when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase(SUPPLIER_ID, "INV-1")).thenReturn(true);
        when(grns.findAll()).thenReturn(List.of(Grn.builder().supplierId(SUPPLIER_ID).supplierInvoiceNo("INV-1").status("ACTIVE").build()));

        ApiException error = assertThrows(ApiException.class, () -> service.importReviewed(
                new SupplierPdfImportRequest(SUPPLIER_ID, invoice(line())), pdf()));

        assertEquals("This supplier invoice number has already been imported.", error.getMessage());
        verify(grns, never()).save(any(Grn.class));
        verifyNoInteractions(mongo);
    }

    @Test
    void previewReturnsOnlyExtractedEightFieldLines() {
        when(billReader.extract(any())).thenReturn(invoice(line()));

        var preview = service.preview(SUPPLIER_ID,
                new MockMultipartFile("file", "invoice.pdf", "application/pdf", new byte[] {1}));

        assertEquals(SUPPLIER_ID, preview.supplierId());
        assertEquals("Supplier", preview.supplierName());
        assertEquals("INV-1", preview.invoice().invoiceNo());
        assertEquals(invoice(line()).invoiceDate(), preview.invoice().invoiceDate());
        assertEquals(List.of(line()), preview.invoice().lines());
        assertEquals(List.of(), preview.invoice().ocrWarnings());
        verify(medicines, never()).save(any(Medicine.class));
        verify(grns, never()).save(any(Grn.class));
    }

    @Test
    void previewWarnsWhenTheBillIsFromAnotherSupplier() {
        when(billReader.extract(any())).thenReturn(invoice(line()));
        when(billReader.printedSupplier(any())).thenReturn(new SupplierCheck.Printed("AVENUES PHARMA DISTRIBUTORS", null, null));
        when(suppliers.findAll()).thenReturn(List.of(com.pharmacy.model.Supplier.builder().id("avenues")
                .name("Avenues Pharma").active(true).build()));

        var preview = service.preview(SUPPLIER_ID,
                new MockMultipartFile("file", "invoice.pdf", "application/pdf", new byte[] {1}));

        assertEquals("avenues", preview.suggestedSupplierId());
        org.junit.jupiter.api.Assertions.assertTrue(preview.supplierWarning().contains("Avenues Pharma"));
    }

    @Test
    void invoicePhotoIsKeptAsAPdfDocument() throws Exception {
        for (String type : List.of("jpg", "png")) {
            var out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(600, 800,
                    java.awt.image.BufferedImage.TYPE_INT_RGB), type, out);
            var photo = new MockMultipartFile("file", "bill 1." + type, "image/" + type, out.toByteArray());
            byte[] stored = SupplierPdfImportService.originalPdfContent(photo);
            try (var doc = org.apache.pdfbox.Loader.loadPDF(stored)) {
                assertEquals(1, doc.getNumberOfPages());
            }
            assertEquals("bill_1.pdf", SupplierPdfImportService.originalPdfName(photo, null));
        }
        assertThrows(ApiException.class, () -> SupplierPdfImportService.originalPdfContent(
                new MockMultipartFile("file", "bill.jpg", "image/jpeg", "not a photo".getBytes(StandardCharsets.UTF_8))));
        assertThrows(ApiException.class, () -> SupplierPdfImportService.originalPdfContent(
                new MockMultipartFile("file", "bill.exe", "image/jpeg", new byte[] {1})));
    }

    private static SupplierPdfLine stockLine(String name, int qty, Integer free, Integer units, String batch) {
        return new SupplierPdfLine(name, qty, batch, LocalDate.now().plusYears(2), new BigDecimal("118.85"),
                new BigDecimal("90.55"), "30042049", new BigDecimal("184.45"), free, units, new BigDecimal("5"));
    }

    private Grn saveTyped(String total, SupplierPdfLine... lines) {
        lenient().when(medicines.save(any(Medicine.class))).thenAnswer(call -> {
            Medicine saved = call.getArgument(0);
            saved.setId("new-" + saved.getBrandName());
            return saved;
        });
        lenient().when(mongo.save(any(Batch.class))).thenAnswer(call -> call.getArgument(0));
        java.util.concurrent.atomic.AtomicReference<Grn> stored = new java.util.concurrent.atomic.AtomicReference<>();
        lenient().when(grns.save(any(Grn.class))).thenAnswer(call -> {
            Grn saved = call.getArgument(0);
            saved.setId("purchase-1");
            stored.set(saved);
            return saved;
        });
        lenient().when(grns.findById("purchase-1")).thenAnswer(call -> Optional.ofNullable(stored.get()));
        return service.saveManual(new SupplierPdfImportRequest(SUPPLIER_ID, new SupplierPdfInvoice("m-77", LocalDate.now().minusDays(1),
                List.of(lines), List.of(), true, false, new BigDecimal(total))));
    }

    private static SupplierPdfLine typedLine(String amount) {
        return new SupplierPdfLine("RL 500ML", 2, "B-9", null, new BigDecimal("118.85"),
                new BigDecimal("50"), "3004", new BigDecimal(amount), 1, 1, new BigDecimal("5"), "500ML");
    }

    @Test
    void aTypedBillAddsStockWithoutAFileAndKeepsItsGst() {
        Grn saved = saveTyped("105", typedLine("105"));
        assertEquals("MANUAL", saved.getSource());
        assertEquals("M-77", saved.getSupplierInvoiceNo());
        assertEquals(null, saved.getInvoiceDocumentId());
        org.junit.jupiter.api.Assertions.assertTrue(saved.getStockReceived());
        verify(mongo, never()).save(any(com.pharmacy.model.SupplierInvoiceDocument.class));
        assertEquals("500ML", saved.getItems().get(0).getPack());
        assertEquals(0, new BigDecimal("5").compareTo(saved.getItems().get(0).getLineTaxAmount()));
        assertEquals(0, new BigDecimal("100").compareTo(saved.getItems().get(0).getLineTaxableAmount()));
        assertEquals(0, new BigDecimal("5").compareTo(saved.getCgstAmount().add(saved.getSgstAmount()).add(saved.getIgstAmount())));
        assertEquals(0, new BigDecimal("105").compareTo(saved.getTotal()));
        var batch = org.mockito.ArgumentCaptor.forClass(Batch.class);
        verify(mongo).save(batch.capture());
        assertEquals(3, batch.getValue().getQtyAvailable());
    }

    @Test
    void rowTotalsPrintedWithoutGstAreRecognisedFromTheGrandTotal() {
        Grn saved = saveTyped("105", typedLine("100"));
        assertEquals(0, new BigDecimal("5").compareTo(saved.getItems().get(0).getLineTaxAmount()));
        assertEquals(0, new BigDecimal("100").compareTo(saved.getItems().get(0).getLineTaxableAmount()));
    }

    @Test
    void aTypedBillWithMissingValuesOrAUsedNumberIsNotSaved() {
        assertThrows(ApiException.class, () -> saveTyped("0", typedLine("105")));
        assertThrows(ApiException.class, () -> saveTyped("105"));
        assertThrows(ApiException.class, () -> saveTyped("105", stockLine("PAN 40", 2, 0, 10, "")));
        when(grns.findAll()).thenReturn(List.of(Grn.builder().id("g").supplierId(SUPPLIER_ID).supplierInvoiceNo("M-77").status("ACTIVE").build()));
        lenient().when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase(any(), any())).thenReturn(true);
        assertThrows(ApiException.class, () -> saveTyped("105", typedLine("105")));
        verify(grns, never()).save(any(Grn.class));
    }

    private Grn saveWithStock(SupplierPdfLine... lines) {
        lenient().when(medicines.save(any(Medicine.class))).thenAnswer(call -> {
            Medicine saved = call.getArgument(0);
            saved.setId("new-" + saved.getBrandName());
            return saved;
        });
        lenient().when(mongo.save(any(Batch.class))).thenAnswer(call -> call.getArgument(0));
        java.util.concurrent.atomic.AtomicReference<Grn> stored = new java.util.concurrent.atomic.AtomicReference<>();
        lenient().when(grns.save(any(Grn.class))).thenAnswer(call -> {
            Grn saved = call.getArgument(0);
            saved.setId("purchase-1");
            stored.set(saved);
            return saved;
        });
        lenient().when(grns.findById("purchase-1")).thenAnswer(call -> Optional.ofNullable(stored.get()));
        SupplierPdfInvoice bill = new SupplierPdfInvoice("INV-1", LocalDate.of(2026, 12, 13), List.of(lines), List.of(), false, false);
        return service.importReviewed(new SupplierPdfImportRequest(SUPPLIER_ID, bill), pdf(), true);
    }

    @Test
    void savingWithStockAddsLooseUnitsAtAPerUnitCost() {
        Grn saved = saveWithStock(stockLine("DOXY 1 L-DR FORTE CAPS", 2, 1, 10, "dxlf26078"));

        org.junit.jupiter.api.Assertions.assertTrue(saved.getStockReceived());
        var medicine = org.mockito.ArgumentCaptor.forClass(Medicine.class);
        verify(medicines).save(medicine.capture());
        assertEquals(10, medicine.getValue().getUnitsPerPack());
        assertEquals("OTC", medicine.getValue().getSchedule());
        assertEquals(new BigDecimal("5"), medicine.getValue().getGstPercent());
        var batch = org.mockito.ArgumentCaptor.forClass(Batch.class);
        verify(mongo).save(batch.capture());
        assertEquals(30, batch.getValue().getQtyAvailable(), "(2 + 1 free) packs of 10");
        assertEquals("DXLF26078", batch.getValue().getBatchNo());
        assertEquals(new BigDecimal("118.85"), batch.getValue().getMrp(), "MRP stays per pack");
        assertEquals(new BigDecimal("9.0550"), batch.getValue().getEffectiveUnitCost(), "cost is per tablet");
        assertEquals(new BigDecimal("5"), batch.getValue().getGstPercent());
    }

    @Test
    void knownMedicineIsUsedAndNotCreatedAgain() {
        when(medicines.findAll()).thenReturn(List.of(Medicine.builder().id("m-1").brandName("Doxy 1 L-DR Forte Caps")
                .unitsPerPack(10).gstPercent(new BigDecimal("5")).active(true).build()));
        saveWithStock(stockLine("DOXY 1 L-DR FORTE CAPS", 2, null, 10, "B-1"));
        verify(medicines, never()).save(any(Medicine.class));
        var batch = org.mockito.ArgumentCaptor.forClass(Batch.class);
        verify(mongo).save(batch.capture());
        assertEquals("m-1", batch.getValue().getMedicineId());
        assertEquals(20, batch.getValue().getQtyAvailable());
    }

    @Test
    void theBillKeepsThePrintedPackAndTheStockUsesItsUnits() {
        LocalDate expiry = LocalDate.now().plusYears(2);
        BigDecimal five = new BigDecimal("5");
        Grn saved = saveWithStock(
                new SupplierPdfLine("BETADINE SOL 10%", 2, "ML01426", expiry, new BigDecimal("103.95"), new BigDecimal("83.16"), "30049087", new BigDecimal("171.13"), 0, 1, five, "100ML"),
                new SupplierPdfLine("CALPOL 650+ TABS", 20, "EC26287", expiry, new BigDecimal("32.24"), new BigDecimal("24.57"), "30049039", new BigDecimal("500.50"), 5, 15, five, "15*S"),
                new SupplierPdfLine("DISPOVAN SYRINGE", 100, "S1", expiry, new BigDecimal("9.45"), new BigDecimal("2.58"), "90183100", new BigDecimal("258"), 0, 1, five, "100'S"));
        assertEquals(List.of("100ML", "15*S", "100'S"), saved.getItems().stream().map(Grn.Item::getPack).toList());
        assertEquals(List.of(2, 300, 100), saved.getItems().stream().map(Grn.Item::getQty).toList());
        assertEquals(75, saved.getItems().get(1).getFreeQty());
        assertEquals(null, saved.getStockReceiveWarning());
    }

    @Test
    void anExpiryThatIsNotOnTheBillStaysEmptyAndTheStockIsStillAdded() {
        SupplierPdfLine balm = new SupplierPdfLine("BALM", 24, "C1", null, new BigDecimal("46"), new BigDecimal("39.42"),
                "30049011", new BigDecimal("946.08"), 0, 1, new BigDecimal("5"));
        Grn saved = saveWithStock(balm);
        org.junit.jupiter.api.Assertions.assertTrue(saved.getStockReceived());
        assertEquals(null, saved.getStockReceiveWarning());
        assertEquals(null, saved.getItems().get(0).getExpiryDate());
        var batch = org.mockito.ArgumentCaptor.forClass(Batch.class);
        verify(mongo).save(batch.capture());
        assertEquals(24, batch.getValue().getQtyAvailable());
        assertEquals(null, batch.getValue().getExpiryDate());
    }

    @Test
    void nothingIsSavedWhenAnyLineIsNotReadyForStock() {
        lenient().when(medicines.findAll()).thenReturn(List.of(Medicine.builder().id("m-1").brandName("PAN 40").unitsPerPack(15)
                .gstPercent(new BigDecimal("5")).active(true).build()));
        SupplierPdfLine expired = new SupplierPdfLine("BALM", 24, "C1", LocalDate.now().minusDays(1), new BigDecimal("46"), new BigDecimal("39.42"),
                "30049011", new BigDecimal("946.08"), 0, 1, new BigDecimal("5"));
        ApiException error = assertThrows(ApiException.class, () -> saveWithStock(
                stockLine("DOXY", 2, 0, 10, "B-1"), expired, stockLine("PAN 40", 1, 0, 10, "B-2"), stockLine("SYRINGE", 100, 0, null, "B-3")));
        for (String part : List.of("Row 2 (BALM): the batch is already expired", "Row 3 (PAN 40): units per pack is 10, but the medicine catalogue has 15",
                "Row 4 (SYRINGE): check units per pack"))
            org.junit.jupiter.api.Assertions.assertTrue(error.getMessage().contains(part), error.getMessage());
        verify(grns, never()).save(any(Grn.class));
        verify(medicines, never()).save(any(Medicine.class));
        verify(mongo, never()).save(any(Batch.class));
    }

    @Test
    void aVoidedBillCanBeImportedAgain() {
        // found on the real database: its unique index also counts voided bills
        Grn first = Grn.builder().id("old-1").branchId("branch-1").supplierId(SUPPLIER_ID).supplierInvoiceNo("INV-1-VOID").status("VOIDED").build();
        Grn second = Grn.builder().id("old-2").branchId("branch-1").supplierId(SUPPLIER_ID).supplierInvoiceNo("INV-1").status("VOIDED").build();
        when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase(SUPPLIER_ID, "INV-1")).thenReturn(true);
        when(grns.findAll()).thenReturn(List.of(first, second));
        lenient().when(grns.findById("purchase-1")).thenReturn(Optional.empty());
        saveBill();
        assertEquals("INV-1-VOID", first.getSupplierInvoiceNo());
        assertEquals("INV-1-VOID2", second.getSupplierInvoiceNo());
        verify(grns).save(second);
    }

    private void saveBill() {
        when(grns.save(any(Grn.class))).thenAnswer(call -> {
            Grn saved = call.getArgument(0);
            if (saved.getId() == null) saved.setId("purchase-1");
            return saved;
        });
        service.importReviewed(new SupplierPdfImportRequest(SUPPLIER_ID, invoice(line())), pdf());
    }

    @Test
    void theCatalogueDecidesThePackSizeInThePreview() {
        when(billReader.extract(any())).thenReturn(invoice(stockLine("PAN 40", 2, 0, 10, "B-1")));
        when(medicines.findAll()).thenReturn(List.of(Medicine.builder().id("m-1").brandName("Pan 40").unitsPerPack(15)
                .gstPercent(new BigDecimal("5")).active(true).build()));
        var preview = service.preview(SUPPLIER_ID, new MockMultipartFile("file", "invoice.pdf", "application/pdf", new byte[] {1}));
        assertEquals(15, preview.invoice().lines().get(0).unitsPerPack());
        org.junit.jupiter.api.Assertions.assertTrue(preview.invoice().ocrWarnings().get(0).contains("catalogue has 15"));
    }

    @Test
    void requiresSupplierSelectionForPdfPreview() {
        ApiException error = assertThrows(ApiException.class, () -> service.preview(null,
                new MockMultipartFile("file", "invoice.pdf", "application/pdf", new byte[] {1})));

        assertEquals("Select a supplier from the supplier list before uploading the invoice.", error.getMessage());
        verify(billReader, never()).extract(any());
    }

    @Test
    void doesNotInferPackOrOtherStockFieldsWhenExplicitReceiptIsRequested() {
        Grn.Item incomplete = Grn.Item.builder().supplierItemName("Medicine").medicineName("Medicine")
                .batchNo("B-1").expiryDate(LocalDate.now().plusYears(2)).qty(2)
                .rate(new BigDecimal("15.20")).mrp(new BigDecimal("54.40")).build();
        Grn purchase = Grn.builder().id("purchase-1").branchId("branch-1").supplierId(SUPPLIER_ID)
                .supplierInvoiceNo("INV-1").status("ACTIVE").stockReceived(false)
                .items(List.of(incomplete)).build();
        when(grns.findById("purchase-1")).thenReturn(Optional.of(purchase));

        Grn received = service.receiveStock("purchase-1");

        assertFalse(received.getStockReceived());
        assertEquals("Medicine", received.getItems().get(0).getSupplierItemName());
        assertEquals(2, received.getItems().get(0).getQty());
        assertEquals("No stock was received because all invoice lines are incomplete. "
                + "Ignored incomplete PDF/OCR lines: 1. The original lines remain listed for review.",
                received.getStockReceiveWarning());
        verify(medicines, never()).save(any(Medicine.class));
        verify(mongo, never()).save(any(Batch.class));
        verify(mongo, never()).insert(any(StockMovement.class));
    }

    private static SupplierPdfInvoice invoice(SupplierPdfLine line) {
        return new SupplierPdfInvoice("INV-1", LocalDate.of(2026, 12, 13),
                List.of(line), List.of(), false, false);
    }

    private static SupplierPdfLine line() {
        return new SupplierPdfLine("Medicine", 2, "B-1", LocalDate.of(2028, 9, 30),
                new BigDecimal("54.40"), new BigDecimal("15.20"), "30049079", new BigDecimal("30.40"));
    }

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("file", "invoice.pdf", "application/pdf",
                "%PDF-1.4\n".getBytes(StandardCharsets.UTF_8));
    }
}
