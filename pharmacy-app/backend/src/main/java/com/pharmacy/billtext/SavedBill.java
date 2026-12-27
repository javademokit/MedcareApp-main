package com.pharmacy.billtext;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One supplier bill as it was printed: its own headings and rows, whatever they are. It is a copy only and never changes stock. */
@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("supplier_bill_copies")
public class SavedBill {
    @Id private String id;
    private String branchId;
    private String supplierId;
    /** The supplier's name when the bill was saved. */
    private String supplierName;
    private String supplierKey;
    private String invoiceNo;
    private String invoiceKey;
    private LocalDate invoiceDate;
    private String billTotal;
    private String fileName;
    private String fileType;
    private int medicines;
    private List<BillView.Table> tables;
    private String text;
    /** Everything that can be searched for, in small letters. */
    private String search;
    /** The purchase that put its medicines into stock; empty until then. */
    private String stockPurchaseId;
    private String createdBy;
    private LocalDateTime createdAt;

    /** The uploaded PDF or photo, kept apart so that lists stay quick. It has the id of its bill. */
    @Data @NoArgsConstructor @AllArgsConstructor
    @Document("supplier_bill_files")
    public static class Original {
        @Id private String id;
        private byte[] content;
    }
}
