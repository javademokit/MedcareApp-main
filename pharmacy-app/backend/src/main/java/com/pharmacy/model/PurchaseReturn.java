package com.pharmacy.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

/** Goods sent back to a supplier. Reduces batch stock and the supplier balance. */
@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("purchase_returns")
public class PurchaseReturn {
    @Id private String id;
    @Indexed private String branchId;
    private String returnNo;
    @Indexed private String supplierId;
    private String supplierName;
    private String purchaseId;
    private String supplierInvoiceNo;
    @Indexed private LocalDate returnDate;
    /** Credit note number issued by the supplier; empty until received. */
    private String creditNoteNo;
    private String reason;
    private List<Item> items;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal total;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal gstAmount;
    private String createdBy;
    private LocalDateTime createdAt;

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class Item {
        private String medicineId;
        private String medicineName;
        private String batchId;
        private String batchNo;
        /** Loose units */
        private int qty;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal unitCost;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal gstPercent;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    }
}
