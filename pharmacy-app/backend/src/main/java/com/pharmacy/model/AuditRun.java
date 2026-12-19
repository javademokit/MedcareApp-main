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

/** An audit of a period. Results are stored on the run; exceptions and stock lines live in their own collections. */
@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("audit_runs")
public class AuditRun {
    @Id private String id;
    @Indexed private String branchId;
    private String runNo;
    /** MONTHLY or CUSTOM */
    private String type;
    private LocalDate fromDate;
    private LocalDate toDate;
    /** Empty means all suppliers. */
    private List<String> supplierIds;
    /** RUNNING, FAILED, DRAFT, REVIEWED, APPROVED, LOCKED */
    private String status;
    private String progress;
    private String error;
    private int rerunCount;
    private String createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime completedAt;
    private String reviewedBy;
    private LocalDateTime reviewedAt;
    private String approvedBy;
    private LocalDateTime approvedAt;
    private String lockedBy;
    private LocalDateTime lockedAt;
    private String unlockedBy;
    private LocalDateTime unlockedAt;
    private String unlockReason;
    private List<String> warnings;
    private Summary summary;
    private List<SupplierRow> suppliers;
    private List<DayRow> days;
    private TaxSummary tax;
    private List<String> seenBy;
    private List<Trail> trail;

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class Summary {
        private BigDecimal totalPurchase;
        private BigDecimal purchaseReturns;
        private BigDecimal totalSales;
        private BigDecimal salesExGst;
        private BigDecimal salesReturns;
        private BigDecimal costOfGoodsSold;
        private BigDecimal grossProfit;
        private double grossMarginPercent;
        private int purchaseInvoices;
        private int salesBills;
        private int cancelledBills;
        private long stockVarianceQty;
        private BigDecimal stockVarianceValue;
        private BigDecimal openingStockValue;
        private BigDecimal closingStockValue;
        private int high;
        private int medium;
        private int low;
        private int exceptions;
        private boolean physicalCountUsed;
        private LocalDate physicalCountDate;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class SupplierRow {
        private String supplierId;
        private String name;
        private BigDecimal openingBalance;
        private BigDecimal purchases;
        private BigDecimal returns;
        private BigDecimal payments;
        private BigDecimal closingBalance;
        private BigDecimal overdue;
        private int invoices;
        private int exceptions;
        private BigDecimal expiredStockValue;
        private BigDecimal nearExpiryStockValue;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class DayRow {
        private LocalDate date;
        private int bills;
        private int cancelled;
        private BigDecimal sales;
        private BigDecimal cash;
        private BigDecimal upi;
        private BigDecimal card;
        private BigDecimal credit;
        private BigDecimal other;
        private BigDecimal salesReturns;
        private int exceptions;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class TaxSummary {
        private BigDecimal inputCgst;
        private BigDecimal inputSgst;
        private BigDecimal inputIgst;
        private BigDecimal inputTotal;
        private BigDecimal purchaseReturnGst;
        private BigDecimal outputCgst;
        private BigDecimal outputSgst;
        private BigDecimal outputIgst;
        private BigDecimal outputTotal;
        private BigDecimal salesReturnGst;
        private BigDecimal netPayable;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class Trail {
        private LocalDateTime at;
        private String user;
        private String action;
        private String note;
    }
}
