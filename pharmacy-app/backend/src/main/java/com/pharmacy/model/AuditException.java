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

/** One finding of an audit run. */
@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("audit_exceptions")
public class AuditException {
    @Id private String id;
    @Indexed private String runId;
    private String branchId;
    /** HIGH, MEDIUM or LOW */
    private String severity;
    private int severityRank;
    private String category;
    private String message;
    private String supplierId;
    private String supplierName;
    /** GRN, SALE, BATCH, SUPPLIER, DAY, RETURN */
    private String refType;
    private String refId;
    private String refNo;
    private LocalDate date;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
}
