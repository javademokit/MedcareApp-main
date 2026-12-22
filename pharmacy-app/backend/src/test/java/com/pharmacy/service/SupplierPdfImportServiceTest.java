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
