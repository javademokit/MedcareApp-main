package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.Supplier;
import com.pharmacy.model.SupplierInvoiceDocument;
import com.pharmacy.model.SupplierItemMap;
import com.pharmacy.model.StockMovement;
import com.pharmacy.model.Batch;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.SupplierItemMapRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.GrnRequest;
import com.pharmacy.web.Dto.SupplierPdfFooter;
import com.pharmacy.web.Dto.SupplierPdfImportRequest;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.springframework.mock.web.MockMultipartFile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;

@ExtendWith(MockitoExtension.class)
class SupplierPdfImportServiceTest {
    private static final String SUPPLIER_ID = "supplier-1";
    private static final String MEDICINE_ID = "medicine-1";
    @Mock private AvenuesInvoiceOcrService ocr;
    @Mock private SupplierRepository suppliers;
    @Mock private MedicineRepository medicines;
    @Mock private SupplierItemMapRepository itemMaps;
    @Mock private GrnRepository grns;
    @Mock private PurchaseService purchases;
    @Mock private MongoTemplate mongo;
    private SupplierPdfImportService service;

    @BeforeEach
    void setUp() {
        BranchContextTestSupport.setBranch("branch-1");
        service = new SupplierPdfImportService(ocr, suppliers, medicines, itemMaps, grns, purchases, mongo);
        lenient().when(suppliers.findById(SUPPLIER_ID)).thenReturn(Optional.of(Supplier.builder()
                .id(SUPPLIER_ID).name("Avenues Pharma Distributors").gstin("29BXBPR6933E1Z7").build()));
        lenient().when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase(SUPPLIER_ID, "INV-1"))
                .thenReturn(false);
        lenient().when(itemMaps.findBySupplierIdAndNormalizedSupplierItemName(eq(SUPPLIER_ID), any()))
                .thenReturn(Optional.empty());
        lenient().when(medicines.findAll()).thenReturn(List.of(Medicine.builder().id(MEDICINE_ID)
                .brandName("PAN 40MG INJ").unitsPerPack(1).active(true).build()));
        lenient().when(grns.save(any(Grn.class))).thenAnswer(call -> {
            Grn saved = call.getArgument(0);
            if (saved.getId() == null) saved.setId("pending-grn");
            return saved;
        });
        lenient().when(mongo.save(any(SupplierInvoiceDocument.class))).thenAnswer(call -> {
            SupplierInvoiceDocument saved = call.getArgument(0);
            saved.setId("invoice-document");
            return saved;
        });
    }

    @AfterEach
    void clearBranch() {
        BranchContextTestSupport.clear();
    }

    @Test
    void importsInvoiceWithoutRequiringASeparateReviewCheckbox() {
        when(purchases.createAvenuesGrn(any(GrnRequest.class), any(SupplierPdfFooter.class),
                eq("15979"), eq("29BXBPR6933E1Z7"), eq("18"), eq("RAVIKUMAR B.N"),
                eq("9008457139"), eq("17770383")))
                .thenReturn(Grn.builder().id("grn-1").branchId("branch-1").supplierInvoiceNo("INV-1").build());
        when(mongo.save(any(SupplierInvoiceDocument.class))).thenAnswer(call -> {
            SupplierInvoiceDocument document = call.getArgument(0);
            document.setId("document-1");
            return document;
        });
        when(grns.save(any(Grn.class))).thenAnswer(call -> call.getArgument(0));

        Grn imported = importReviewed(SUPPLIER_ID, invoice(line(), footer(), false));

        assertEquals("document-1", imported.getInvoiceDocumentId());
        ArgumentCaptor<GrnRequest> request = ArgumentCaptor.forClass(GrnRequest.class);
        verify(purchases).createAvenuesGrn(request.capture(), eq(footer()), eq("15979"), eq("29BXBPR6933E1Z7"),
                eq("18"), eq("RAVIKUMAR B.N"), eq("9008457139"), eq("17770383"));
        var importedLine = request.getValue().items().get(0);
        assertEquals(2, importedLine.packs());
        assertEquals(3, importedLine.freePacks());
        assertEquals(new BigDecimal("20.000000"), importedLine.effectiveUnitCost());
        assertEquals(new BigDecimal("54.24"), importedLine.mrp());
        assertEquals("VIAL", importedLine.pack());
        ArgumentCaptor<SupplierInvoiceDocument> document = ArgumentCaptor.forClass(SupplierInvoiceDocument.class);
        verify(mongo).save(document.capture());
        assertEquals("grn-1", document.getValue().getGrnId());
        assertEquals("branch-1", document.getValue().getBranchId());
        assertEquals("%PDF-1.4\n", new String(document.getValue().getContent(), StandardCharsets.UTF_8));
        ArgumentCaptor<SupplierItemMap> mapping = ArgumentCaptor.forClass(SupplierItemMap.class);
        verify(itemMaps).save(mapping.capture());
        assertEquals(MEDICINE_ID, mapping.getValue().getMedicineId());
        assertEquals("PAN40MGINJ", mapping.getValue().getNormalizedSupplierItemName());
        verify(medicines, never()).save(any(Medicine.class));
    }

    @Test
    void blocksDuplicateInvoiceBeforeStockIsCreated() {
        when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase(SUPPLIER_ID, "INV-1")).thenReturn(true);

        ApiException error = assertThrows(ApiException.class, () -> service.importReviewed(
                new SupplierPdfImportRequest(SUPPLIER_ID, invoice(line(), footer(), true)), pdf()));

        assertEquals("This supplier invoice number has already been imported.", error.getMessage());
        verifyNoInteractions(purchases);
    }

    @Test
    void blocksDuplicateBySupplierGstinForSelectedSupplier() {
        when(grns.existsBySupplierGstinAndSupplierInvoiceNoIgnoreCase("29BXBPR6933E1Z7", "INV-1"))
                .thenReturn(true);

        ApiException error = assertThrows(ApiException.class, () -> service.importReviewed(
                new SupplierPdfImportRequest(SUPPLIER_ID, invoice(line(), footer(), true)), pdf()));

        assertEquals("This supplier invoice number has already been imported.", error.getMessage());
        verifyNoInteractions(purchases);
    }

    @Test
    void savesInvoiceAsPendingWhenFooterFreeQuantityDoesNotMatchLines() {
        SupplierPdfFooter wrongFooter = new SupplierPdfFooter(bd("100.00"), bd("0"), bd("0"),
                bd("0.17"), bd("100.17"), 2, 2);

        Grn pending = service.importReviewed(
                new SupplierPdfImportRequest(SUPPLIER_ID, invoice(line(), wrongFooter, true)), pdf());

        assertEquals("ACTIVE", pending.getStatus());
        assertEquals(false, pending.getStockReceived());
        verifyNoInteractions(purchases);
    }

    @Test
    void savesInvoiceAsPendingWhenLineTotalsDoNotMatchInvoiceAmount() {
        SupplierPdfFooter wrongFooter = new SupplierPdfFooter(bd("100.00"), bd("0"), bd("0"),
                bd("0.17"), bd("100.18"), 2, 3);

        Grn pending = service.importReviewed(
                new SupplierPdfImportRequest(SUPPLIER_ID, invoice(line(), wrongFooter, true)), pdf());

        assertEquals("ACTIVE", pending.getStatus());
        assertEquals(false, pending.getStockReceived());
        verifyNoInteractions(purchases);
    }

    @Test
    void savesInvoiceAsPendingWhenPaidQuantityDoesNotMatchFooter() {
        SupplierPdfFooter wrongFooter = new SupplierPdfFooter(bd("100.00"), bd("0"), bd("0"),
                bd("0.17"), bd("100.17"), 3, 3);

        Grn pending = service.importReviewed(
                new SupplierPdfImportRequest(SUPPLIER_ID, invoice(line(), wrongFooter, true)), pdf());

        assertEquals("ACTIVE", pending.getStatus());
        assertEquals(false, pending.getStockReceived());
        verifyNoInteractions(purchases);
    }

    @Test
    void savesInvoiceAsPendingWhenMedicineIsUnmatched() {
        SupplierPdfLine unmatched = new SupplierPdfLine(1, "R-1", "M-22", 2, 3, "PAN 40MG INJ",
                bd("22"), "VIAL", "B-1", LocalDate.now().plusYears(2), bd("54.24"), "30049099",
                bd("20"), bd("0"), bd("0"), bd("0"), bd("0"), bd("100"), null, null, null);

        Grn pending = service.importReviewed(
                new SupplierPdfImportRequest(SUPPLIER_ID, invoice(unmatched, footer(), true)), pdf());

        assertEquals("ACTIVE", pending.getStatus());
        assertEquals(false, pending.getStockReceived());
        verifyNoInteractions(purchases);
    }

    @Test
    void receivingPaidAvenuesInvoiceCreatesSellableMedicineBatches() {
        Grn invoice = Grn.builder().id("grn-1").branchId("branch-1").supplierId(SUPPLIER_ID)
                .supplierInvoiceNo("F-26-855686").status("ACTIVE").stockReceived(false)
                .items(java.util.stream.IntStream.range(0, 13).mapToObj(index -> Grn.Item.builder().build()).toList())
                .build();
        when(grns.findById("grn-1")).thenReturn(Optional.of(invoice));
        when(medicines.findAll()).thenReturn(List.of());
        when(medicines.save(any(Medicine.class))).thenAnswer(call -> {
            Medicine medicine = call.getArgument(0);
            medicine.setId(java.util.UUID.randomUUID().toString());
            return medicine;
        });
        when(mongo.save(any(Batch.class))).thenAnswer(call -> {
            Batch batch = call.getArgument(0);
            batch.setId(java.util.UUID.randomUUID().toString());
            return batch;
        });
        when(grns.save(any(Grn.class))).thenAnswer(call -> call.getArgument(0));

        Grn received = service.receiveStock("grn-1");

        assertTrue(received.getStockReceived());
        assertEquals(13, received.getItems().size());
        assertEquals(20, received.getItems().get(0).getQty());
        assertEquals("DOXY L-DR FORTE CAPS", received.getItems().get(0).getMedicineName());
        assertTrue(received.getItems().stream().allMatch(item -> item.getMedicineId() != null));
        verify(medicines, times(12)).save(any(Medicine.class));
        verify(mongo, times(13)).insert(any(StockMovement.class));
    }

    @Test
    void receivesCompleteLinesAndReturnsWarningForIncompletePdfLines() {
        Grn.Item incomplete = Grn.Item.builder().supplierItemName("OCR medicine").build();
        Grn.Item complete = Grn.Item.builder().medicineName("PAN 40MG INJ")
                .supplierItemName("PAN 40MG INJ").batchNo("B-1")
                .expiryDate(LocalDate.now().plusYears(2)).qty(0).freeQty(2).rate(BigDecimal.ZERO)
                .mrp(new BigDecimal("54.24")).lineTotal(BigDecimal.ZERO)
                .pack("1").build();
        Grn invoice = Grn.builder().id("grn-mixed").branchId("branch-1").supplierId(SUPPLIER_ID)
                .supplierInvoiceNo("INV-MIXED").status("ACTIVE").stockReceived(false)
                .items(List.of(incomplete, complete)).build();
        when(grns.findById("grn-mixed")).thenReturn(Optional.of(invoice));
        when(mongo.save(any(Batch.class))).thenAnswer(call -> {
            Batch batch = call.getArgument(0);
            batch.setId("batch-1");
            return batch;
        });
        when(grns.save(any(Grn.class))).thenAnswer(call -> call.getArgument(0));

        Grn received = service.receiveStock("grn-mixed");

        assertTrue(received.getStockReceived());
        assertEquals(2, received.getItems().size());
        assertEquals("OCR medicine", received.getItems().get(0).getSupplierItemName());
        assertEquals("PAN 40MG INJ", received.getItems().get(1).getMedicineName());
        assertEquals(0, received.getItems().get(1).getQty());
        assertEquals(2, received.getItems().get(1).getFreeQty());
        assertTrue(received.getStockReceiveWarning().contains("Ignored incomplete PDF/OCR lines: 1"));
        verify(mongo).save(any(Batch.class));
        verify(mongo).insert(any(StockMovement.class));
    }

    @Test
    void previewPrefersRackAndManufacturerMappingOverNameFallback() {
        SupplierPdfLine extractedLine = new SupplierPdfLine(1, "r-1", "m-22", 2, 3, "PAN 40MG INJ",
                bd("22"), "VIAL", "B-1", LocalDate.now().plusYears(2), bd("54.24"), "30049099",
                bd("20"), bd("0"), bd("0"), bd("0"), bd("0"), bd("100"), null, null, null);
        when(ocr.extract(any())).thenReturn(invoice(extractedLine, footer(), false));
        when(itemMaps.findBySupplierIdAndRackCodeAndMfrCode(SUPPLIER_ID, "R1", "M22"))
                .thenReturn(Optional.of(SupplierItemMap.builder().medicineId(MEDICINE_ID).build()));

        var preview = service.preview(SUPPLIER_ID,
                new MockMultipartFile("file", "invoice.pdf", "application/pdf", new byte[] {1}));

        assertEquals(MEDICINE_ID, preview.invoice().lines().get(0).medicineId());
        verify(itemMaps, never()).findBySupplierIdAndNormalizedSupplierItemName(any(), any());
    }

    @Test
    void previewFallsBackToSavedNormalizedSupplierItemName() {
        SupplierPdfLine extractedLine = new SupplierPdfLine(1, "R-1", "M-22", 2, 3, "PAN 40MG INJ",
                bd("22"), "VIAL", "B-1", LocalDate.now().plusYears(2), bd("54.24"), "30049099",
                bd("20"), bd("0"), bd("0"), bd("0"), bd("0"), bd("100"), null, null, null);
        when(ocr.extract(any())).thenReturn(invoice(extractedLine, footer(), false));
        when(itemMaps.findBySupplierIdAndNormalizedSupplierItemName(SUPPLIER_ID, "PAN40MGINJ"))
                .thenReturn(Optional.of(SupplierItemMap.builder().medicineId(MEDICINE_ID).build()));

        var preview = service.preview(SUPPLIER_ID,
                new MockMultipartFile("file", "invoice.pdf", "application/pdf", new byte[] {1}));

        assertEquals(MEDICINE_ID, preview.invoice().lines().get(0).medicineId());
        verify(itemMaps).findBySupplierIdAndRackCodeAndMfrCode(SUPPLIER_ID, "R1", "M22");
    }

    @Test
    void previewUsesSupplierSelectedFromList() {
        when(ocr.extract(any())).thenReturn(invoice(line(), footer(), false));

        var preview = service.preview(SUPPLIER_ID,
                new MockMultipartFile("file", "invoice.pdf", "application/pdf", new byte[] {1}));

        assertEquals(SUPPLIER_ID, preview.supplierId());
        assertEquals("Avenues Pharma Distributors", preview.supplierName());
        assertEquals("INV-1", preview.invoice().invoiceNo());
        verify(medicines, never()).save(any(Medicine.class));
        verify(itemMaps, never()).save(any(SupplierItemMap.class));
        verify(grns, never()).save(any(Grn.class));
        verifyNoInteractions(purchases);
    }

    @Test
    void requiresSupplierSelectionForPdfPreview() {
        ApiException error = assertThrows(ApiException.class, () -> service.preview(null,
                new MockMultipartFile("file", "invoice.pdf", "application/pdf", new byte[] {1})));

        assertEquals("Select a supplier from the supplier list before uploading the PDF.", error.getMessage());
        verify(ocr, never()).extract(any());
    }

    @Test
    void requiresSupplierSelectionForPdfImport() {
        ApiException error = assertThrows(ApiException.class, () -> service.importReviewed(
                new SupplierPdfImportRequest(null, invoice(line(), footer(), true)), pdf()));

        assertEquals("Select a supplier from the supplier list before importing the PDF.", error.getMessage());
        verifyNoInteractions(purchases);
    }

    private static SupplierPdfInvoice invoice(SupplierPdfLine line, SupplierPdfFooter footer, boolean confirmed) {
        return new SupplierPdfInvoice("INV-1", LocalDate.now(), LocalDate.now().plusDays(30), "15979", "29BXBPR6933E1Z7",
                null, null, null, null, null, List.of(line), footer, List.of(), confirmed,
                "18", "RAVIKUMAR B.N", "9008457139", "17770383");
    }

    private Grn importReviewed(String supplierId, SupplierPdfInvoice invoice) {
        return service.importReviewed(new SupplierPdfImportRequest(supplierId, invoice), pdf());
    }

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("file", "invoice.pdf", "application/pdf",
                "%PDF-1.4\n".getBytes(StandardCharsets.UTF_8));
    }

    private static SupplierPdfLine line() {
        return new SupplierPdfLine(1, "R-1", "M-22", 2, 3, "PAN 40MG INJ",
                bd("22.00"), "VIAL", "B-1", LocalDate.now().plusYears(2), bd("54.24"), "30049099",
                bd("20.00"), bd("0"), bd("0"), bd("0"), bd("0"), bd("100.00"),
                MEDICINE_ID, java.util.Map.of(), List.of());
    }

    private static SupplierPdfFooter footer() {
        return new SupplierPdfFooter(bd("100.00"), bd("0"), bd("0"), bd("0.17"),
                bd("100.17"), 2, 3);
    }

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }
}
