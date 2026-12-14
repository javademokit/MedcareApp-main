package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.model.Grn;
import com.pharmacy.model.SupplierPdfImportDraft;
import com.pharmacy.web.Dto.SupplierPdfFooter;
import com.pharmacy.web.Dto.SupplierPdfImportRequest;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfPreview;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class SupplierPdfImportDraftServiceTest {
    private MongoTemplate mongo;
    private SupplierPdfImportService imports;
    private SupplierPdfImportDraftService drafts;

    @BeforeEach
    void setUp() {
        mongo = org.mockito.Mockito.mock(MongoTemplate.class);
        imports = org.mockito.Mockito.mock(SupplierPdfImportService.class);
        drafts = new SupplierPdfImportDraftService(mongo, imports);
        var authentication = new UsernamePasswordAuthenticationToken("manager", "n/a", List.of());
        authentication.setDetails(new BranchContext.Details("branch-1"));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void savesIncompleteInvoiceAsDraftWithoutImportingStock() {
        SupplierPdfInvoice invoice = new SupplierPdfInvoice(
                null, null, null, null, null, null, null, null, null, null,
                List.of(), new SupplierPdfFooter(null, null, null, null, null, null, null),
                List.of(), false);
        SupplierPdfPreview preview = new SupplierPdfPreview(
                "supplier-1", "Avenues Pharma", invoice, false, false, false, false, null, null, null);
        when(imports.reviewDraft("supplier-1", invoice)).thenReturn(preview);
        AtomicReference<SupplierPdfImportDraft> stored = new AtomicReference<>();
        when(mongo.insert(any(SupplierPdfImportDraft.class))).thenAnswer(invocation -> {
            SupplierPdfImportDraft draft = invocation.getArgument(0);
            draft.setId("draft-1");
            stored.set(draft);
            return draft;
        });

        var response = drafts.save("supplier-1", invoice,
                new MockMultipartFile("file", "invoice.pdf", "application/pdf",
                        "%PDF-1.4 test".getBytes()), "manager");

        assertEquals("draft-1", response.id());
        assertEquals("invoice.pdf", stored.get().getFileName());
        assertEquals("branch-1", stored.get().getBranchId());
        assertEquals("manager", stored.get().getCreatedBy());
        verify(imports, never()).importReviewedStored(
                any(SupplierPdfImportRequest.class), any(byte[].class), any(String.class));
    }

    @Test
    void importsAndRemovesDraftOnlyWhenExplicitlyRequested() {
        SupplierPdfInvoice invoice = new SupplierPdfInvoice(
                "INV-1", LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 20),
                "CUST-1", "GST-1", "Avenues Pharma", null, null, null, null,
                List.of(), new SupplierPdfFooter(null, null, null, null, null, null, null),
                List.of(), true);
        SupplierPdfImportDraft stored = new SupplierPdfImportDraft();
        stored.setId("draft-1");
        stored.setBranchId("branch-1");
        stored.setCreatedBy("manager");
        stored.setSupplierId("supplier-1");
        stored.setFileName("invoice.pdf");
        stored.setPdfContent("%PDF-1.4 test".getBytes());
        stored.setInvoice(new SupplierPdfImportDraft.Invoice(
                invoice.invoiceNo(), invoice.invoiceDate(), invoice.dueDate(), invoice.customerCode(),
                invoice.supplierGstin(), invoice.supplierName(), invoice.supplierDrugLicenceNo(),
                invoice.supplierPhone(), invoice.supplierEmail(), invoice.supplierAddress(), List.of(),
                new SupplierPdfImportDraft.Footer(null, null, null, null, null, null, null,
                        null, null, null, null), invoice.ocrWarnings(), invoice.reviewConfirmed(),
                invoice.representativeCode(), invoice.representativeName(), invoice.salesmanMobile(),
                invoice.edOrderNo()));
        Grn imported = Grn.builder().id("purchase-1").build();
        when(mongo.findOne(any(), org.mockito.ArgumentMatchers.eq(SupplierPdfImportDraft.class)))
                .thenReturn(stored);
        when(imports.importReviewedStored(any(SupplierPdfImportRequest.class),
                any(byte[].class), any(String.class))).thenReturn(imported);

        assertEquals(imported, drafts.importDraft("draft-1", "manager"));

        verify(imports).importReviewedStored(any(SupplierPdfImportRequest.class),
                any(byte[].class), org.mockito.ArgumentMatchers.eq("invoice.pdf"));
        verify(mongo).remove(stored);
    }
}
