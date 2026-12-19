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

/** Stock reconciliation line of an audit run: one per medicine batch. */
@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("audit_stock_lines")
public class AuditStockLine {
    @Id private String id;
    @Indexed private String runId;
    private String branchId;
    private String batchId;
    private String medicineId;
    private String medicineName;
    private String batchNo;
    private String supplierId;
    private LocalDate expiryDate;
    private long opening;
    private long purchases;
    private long purchaseReturns;
    private long sales;
    private long salesReturns;
    private long adjustments;
    private long expected;
    private long system;
    /** system - expected */
    private long variance;
    private Long physical;
    /** physical - system as at the count date */
    private Long physicalVariance;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal unitCost;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal varianceValue;
}
