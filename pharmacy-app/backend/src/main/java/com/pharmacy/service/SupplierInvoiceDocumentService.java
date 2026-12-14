package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Grn;
import com.pharmacy.model.SupplierInvoiceDocument;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SupplierInvoiceDocumentService {
    private final MongoTemplate mongo;

    public InvoicePdf forPurchase(Grn purchase) {
        if (purchase == null || purchase.getInvoiceDocumentId() == null)
            throw ApiException.notFound("No original invoice PDF is available for this purchase.");
        SupplierInvoiceDocument document = mongo.findById(
                purchase.getInvoiceDocumentId(), SupplierInvoiceDocument.class);
        if (document == null || !Objects.equals(purchase.getId(), document.getGrnId())
                || !Objects.equals(purchase.getBranchId(), document.getBranchId())
                || document.getContent() == null)
            throw ApiException.notFound("No original invoice PDF is available for this purchase.");
        return new InvoicePdf(document.getFileName(), document.getContent());
    }

    public record InvoicePdf(String fileName, byte[] content) {}
}
