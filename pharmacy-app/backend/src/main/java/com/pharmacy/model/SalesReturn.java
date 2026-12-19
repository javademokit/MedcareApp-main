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

/** Medicines a customer brought back. Puts stock back on the same batch. */
@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("sales_returns")
public class SalesReturn {
    @Id private String id;
    @Indexed private String branchId;
    private String returnNo;
    private String saleId;
    private String invoiceNo;
    @Indexed private LocalDate returnDate;
    private String reason;
    private String refundMode;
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
        private int qty;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal unitPrice;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal gstPercent;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    }
}
