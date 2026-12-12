package com.pharmacy.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("batches")
@CompoundIndex(name = "branch_med_batch", def = "{'branchId':1,'medicineId':1,'batchNo':1}", unique = true)
public class Batch {
    @Id private String id;
    @Indexed private String branchId;
    @Indexed private String medicineId;
    private String batchNo;
    private LocalDate mfgDate;
    @Indexed private LocalDate expiryDate;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal purchaseRate; // per pack
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal mrp;          // per pack
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal oldMrp;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal saleRate;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal effectiveUnitCost;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal gstPercent;
    /** Quantity in loose units */
    private int qtyAvailable;
    private String supplierId;
    /** ACTIVE, QUARANTINE, RECALLED */
    private String status;
}
