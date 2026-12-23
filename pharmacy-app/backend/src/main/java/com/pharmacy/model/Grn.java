package com.pharmacy.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("grns")
@CompoundIndex(name = "branch_supplier_invoice", def = "{'branchId':1,'supplierId':1,'supplierInvoiceNo':1}", unique = true)
public class Grn {
    @Id private String id;
    @Indexed private String branchId;
    private String supplierId;
    private String supplierName;
    private String supplierGstin;
    private String supplierDrugLicenceNo;
    private String supplierPhone;
    private String supplierEmail;
    private String supplierInvoiceNo;
    private String invoiceDocumentId;
    private String customerCode;
    private String representativeCode;
    private String representativeName;
    private String salesmanMobile;
    private String edOrderNo;
    @Indexed
    private LocalDate invoiceDate;
    private LocalDate receivedDate;
    private LocalDate dueDate;
    private List<Item> items;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal subtotal;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal discountAmount;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal cgstAmount;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal sgstAmount;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal igstAmount;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal roundOff;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal total;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amountPaid;
    private String paymentStatus;
    private String source;
    private String status;
    private Boolean stockReceived;
    private String stockReceiveWarning;
    private String voidReason;
    private String voidedBy;
    private LocalDateTime voidedAt;
    private LocalDateTime createdAt;
    private String createdBy;

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class Item {
        private String medicineId;
        private String medicineName;
        private String batchNo;
        private LocalDate mfgDate;
        private LocalDate expiryDate;
        private int packs;
        private int freePacks;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal rate;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal mrp;
        private int qty;
        private int freeQty;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal purchaseRate;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal gstPercent;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal discountPercent;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal lineTaxableAmount;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal lineTaxAmount;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal lineTotal;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal oldMrp;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal saleRate;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal effectiveUnitCost;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal schemePercent;
        private String rackCode;
        private String mfrCode;
        private String supplierItemName;
        private String hsnCode;
        /** As printed on the bill: 10, 15'S, 100ML, VIAL. */
        private String pack;
        /** Loose units in one pack, for the stock. Empty on older bills, where pack holds this number. */
        private Integer unitsPerPack;
    }
}
