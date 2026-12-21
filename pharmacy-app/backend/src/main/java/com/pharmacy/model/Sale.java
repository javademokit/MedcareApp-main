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
@Document("sales")
public class Sale {
    @Id private String id;
    @Indexed private String branchId;
    @Indexed(unique = true) private String invoiceNo;
    @Indexed private LocalDateTime invoiceDate;
    private String patientRegNo;
    private String customerName;
    private String customerPhone;
    private String customerAddress;
    /** Optional GSTIN of a registered buyer (clinic, hospital): such bills go in GSTR-1 B2B. */
    private String customerGstin;
    private PatientType patientType;
    private Integer patientAge;
    private String doctorName;
    private String doctorRegNo;
    private boolean interState;
    private List<Line> items;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal taxable;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal cgst;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal sgst;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal igst;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal roundOff;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal grandTotal;
    private Integer pointsEarned;
    private Integer pointsRedeemed;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal pointsDiscount;
    private String paymentMode;
    /** COMPLETED, CANCELLED */
    private String status;
    private String cancelReason;
    private String cancelledBy;
    private String createdBy;
    private String dispensedBy;
    private String pharmacistRegNo;
    private String pharmacyName;
    private String pharmacyAddress;
    private String pharmacyDrugLicenceNo;
    private String pharmacyGstin;

    /** Line comes from the registered medicine catalogue (stock is deducted from a batch). */
    public static final String SOURCE_CATALOG = "CATALOG";
    /** Line was typed in by the cashier; no catalogue medicine, no batch and no stock movement. */
    public static final String SOURCE_MANUAL = "MANUAL";

    /** True when at least one line of this bill was added manually (non-registered item). */
    public boolean hasManualItems() {
        return items != null && items.stream().anyMatch(Line::isManual);
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class Line {
        /** CATALOG or MANUAL. Bills saved before this field existed have null, which means CATALOG. */
        private String itemSource;
        /** Null for MANUAL lines: the item is not in the medicine catalogue. */
        private String medicineId;
        /** Null for MANUAL lines: no stock batch is used. */
        private String batchId;
        /** MANUAL lines only: MEDICINE or GENERAL_PRODUCT. */
        private String itemType;
        /** MANUAL lines only: Piece, Bottle, Strip, Box, ... */
        private String unit;
        /** MANUAL lines only: whether the price typed in already included GST. */
        private Boolean priceIncludesGst;
        /** MANUAL lines only: free-text note from the cashier. */
        private String remarks;
        private String supplierId;
        private String name;
        private String schedule;
        private String batchNo;
        private LocalDate expiryDate;
        private String hsn;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal gstPercent;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal mrp;        // per pack
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal unitPrice;  // per loose unit
        private int qty;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal discountPercent;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal discountAmount;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal taxable;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal cgst;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal sgst;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal igst;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal total;

        public boolean isManual() { return SOURCE_MANUAL.equals(itemSource); }
    }
}
