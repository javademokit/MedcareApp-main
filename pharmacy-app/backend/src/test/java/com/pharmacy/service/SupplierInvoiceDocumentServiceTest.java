package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Grn;
import com.pharmacy.model.SupplierInvoiceDocument;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

class SupplierInvoiceDocumentServiceTest {
    @Test
    void returnsOnlyDocumentAttachedToThatBranchPurchase() {
        MongoTemplate mongo = org.mockito.Mockito.mock(MongoTemplate.class);
        SupplierInvoiceDocumentService service = new SupplierInvoiceDocumentService(mongo);
        Grn purchase = Grn.builder().id("purchase-1").branchId("branch-1")
                .invoiceDocumentId("document-1").build();
        byte[] content = "%PDF-1.4".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        SupplierInvoiceDocument document = SupplierInvoiceDocument.builder().id("document-1")
                .grnId("purchase-1").branchId("branch-1").fileName("invoice.pdf").content(content).build();
        when(mongo.findById("document-1", SupplierInvoiceDocument.class)).thenReturn(document);

        var pdf = service.forPurchase(purchase);

        assertEquals("invoice.pdf", pdf.fileName());
        assertArrayEquals(content, pdf.content());
    }

    @Test
    void rejectsDocumentFromAnotherBranch() {
        MongoTemplate mongo = org.mockito.Mockito.mock(MongoTemplate.class);
        SupplierInvoiceDocumentService service = new SupplierInvoiceDocumentService(mongo);
        Grn purchase = Grn.builder().id("purchase-1").branchId("branch-1")
                .invoiceDocumentId("document-1").build();
        when(mongo.findById("document-1", SupplierInvoiceDocument.class)).thenReturn(
                SupplierInvoiceDocument.builder().id("document-1").grnId("purchase-1")
                        .branchId("branch-2").content(new byte[] {1}).build());

        assertThrows(ApiException.class, () -> service.forPurchase(purchase));
    }
}
