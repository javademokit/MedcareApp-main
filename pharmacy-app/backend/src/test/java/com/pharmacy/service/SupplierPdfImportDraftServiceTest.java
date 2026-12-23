package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.model.Grn;
import com.pharmacy.model.SupplierPdfImportDraft;
import com.pharmacy.web.Dto.SupplierPdfImportRequest;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import com.pharmacy.web.Dto.SupplierPdfPreview;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
    void savesOnlyEightLineValuesAsDraftWithoutImportingStock() {
        SupplierPdfInvoice invoice = invoice();
        SupplierPdfPreview preview = new SupplierPdfPreview("supplier-1", "Supplier", invoice, false);
        when(imports.reviewDraft("supplier-1", invoice)).thenReturn(preview);
        AtomicReference<SupplierPdfImportDraft> stored = new AtomicReference<>();
        when(mongo.insert(any(SupplierPdfImportDraft.class))).thenAnswer(invocation -> {
            SupplierPdfImportDraft draft = invocation.getArgument(0);
            draft.setId("draft-1");
            stored.set(draft);
            return draft;
        });

        var response = drafts.save("supplier-1", invoice, pdf(), "manager");

        assertEquals("draft-1", response.id());
        assertEquals("invoice.pdf", stored.get().getFileName());
        assertEquals("branch-1", stored.get().getBranchId());
        assertEquals("manager", stored.get().getCreatedBy());
        SupplierPdfImportDraft.Line storedLine = stored.get().getInvoice().lines().get(0);
        assertEquals(2, storedLine.qty());
        assertEquals(new BigDecimal("3764.00"), stored.get().getInvoice().footer().invoiceAmount());
        assertEquals("Medicine", storedLine.supplierItemName());
        assertEquals("B-1", storedLine.batchNo());
        assertNull(storedLine.freeQty());
        assertNull(storedLine.pack());
        assertNull(storedLine.gstPercent());
        verify(imports, never()).importReviewedStored(
                any(SupplierPdfImportRequest.class), any(byte[].class), any(String.class), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void importsAndRemovesDraftOnlyWhenExplicitlyRequested() {
        SupplierPdfInvoice invoice = invoice();
        SupplierPdfImportDraft stored = savedDraft(invoice);
        Grn imported = Grn.builder().id("purchase-1").build();
        when(mongo.findOne(any(), org.mockito.ArgumentMatchers.eq(SupplierPdfImportDraft.class)))
                .thenReturn(stored);
        when(imports.importReviewedStored(any(SupplierPdfImportRequest.class),
                any(byte[].class), any(String.class), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(imported);

        assertEquals(imported, drafts.importDraft("draft-1", "manager", true));

        ArgumentCaptor<SupplierPdfImportRequest> request = ArgumentCaptor.forClass(SupplierPdfImportRequest.class);
        verify(imports).importReviewedStored(request.capture(), any(byte[].class),
                org.mockito.ArgumentMatchers.eq("invoice.pdf"), org.mockito.ArgumentMatchers.eq(true));
        assertEquals(List.of(invoice.lines().get(0)), request.getValue().invoice().lines());
        assertEquals(new BigDecimal("3764.00"), request.getValue().invoice().grandTotal());
        assertFalse(request.getValue().invoice().reviewConfirmed());
        verify(mongo).remove(stored);
    }

    private SupplierPdfImportDraft savedDraft(SupplierPdfInvoice invoice) {
        SupplierPdfImportDraft draft = new SupplierPdfImportDraft();
        draft.setId("draft-1");
        draft.setBranchId("branch-1");
        draft.setCreatedBy("manager");
        draft.setSupplierId("supplier-1");
        draft.setSupplierName("Supplier");
        draft.setFileName("invoice.pdf");
        draft.setPdfContent("%PDF-1.4 test".getBytes());
        draft.setInvoice(new SupplierPdfImportDraft.Invoice(
                invoice.invoiceNo(), invoice.invoiceDate(), null, null, null, "Supplier",
                null, null, null, null, List.of(new SupplierPdfImportDraft.Line(
                        null, null, null, 2, null, "Medicine", null, null, "B-1",
                        LocalDate.of(2028, 9, 30), new BigDecimal("54.40"), "30049079",
                        new BigDecimal("15.20"), null, null, null, null,
                        new BigDecimal("30.40"), null, null, null, null)),
                new SupplierPdfImportDraft.Footer(null, null, null, null, new BigDecimal("3764.00"),
                        null, null, null, null, null, null),
                List.of(), false, false, null, null, null, null));
        return draft;
    }

    private static SupplierPdfInvoice invoice() {
        SupplierPdfLine line = new SupplierPdfLine("Medicine", 2, "B-1",
                LocalDate.of(2028, 9, 30), new BigDecimal("54.40"),
                new BigDecimal("15.20"), "30049079", new BigDecimal("30.40"));
        return new SupplierPdfInvoice("INV-1", LocalDate.of(2026, 12, 13),
                List.of(line), List.of(), false, false, new BigDecimal("3764.00"));
    }

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("file", "invoice.pdf", "application/pdf",
                "%PDF-1.4 test".getBytes());
    }
}
