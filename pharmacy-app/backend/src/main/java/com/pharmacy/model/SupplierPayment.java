package com.pharmacy.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("supplierPayments")
public class SupplierPayment {
    @Id private String id;
    @Indexed private String branchId;
    @Indexed private String supplierId;
    @Indexed private String purchaseId;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    private LocalDate paymentDate;
    private String mode;
    private String referenceNo;
    private String notes;
    private String enteredBy;
    private LocalDateTime createdAt;
}
