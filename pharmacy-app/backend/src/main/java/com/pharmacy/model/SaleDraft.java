package com.pharmacy.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("sale_drafts")
public class SaleDraft {
    @Id private String id;
    @Indexed private String branchId;
    @Indexed private String createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private String customerName;
    private String customerPhone;
    private String customerAddress;
    private PatientType patientType;
    private String patientAge;
    private String doctorName;
    private String doctorRegNo;
    private String dispensingPharmacistUsername;
    private boolean interState;
    private String paymentMode;
    private List<Item> items;

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class Item {
        private String medicineId;
        private int qty;
        private String saleUnit;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal discountAmountPerPack;
        private String discountDraft;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal appliedDiscountPercent;
        private String brandName;
        private String genericName;
        private String dosageForm;
        private String schedule;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal gstPercent;
        private int unitsPerPack;
        private int stock;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal mrp;
        private LocalDate nearestExpiry;
        private PatientGroup patientGroup;
    }
}
