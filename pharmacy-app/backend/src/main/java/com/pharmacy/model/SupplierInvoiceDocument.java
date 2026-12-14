package com.pharmacy.model;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("supplier_invoice_documents")
public class SupplierInvoiceDocument {
    @Id private String id;
    private String grnId;
    private String branchId;
    private String fileName;
    private byte[] content;
    private LocalDateTime createdAt;
}
