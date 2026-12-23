package com.pharmacy.web;

import com.pharmacy.model.DoseType;
import com.pharmacy.model.AuditLog;
import com.pharmacy.model.Grn;
import com.pharmacy.model.PatientGroup;
import com.pharmacy.model.PatientType;
import com.pharmacy.model.Sale;
import com.pharmacy.model.SaleDraft;
import com.pharmacy.model.SupplierPayment;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public final class Dto {
    private Dto() {}

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}
    public record LoginResponse(String token, String username, String fullName, List<String> roles,
                                String branchId, String branchName, String profilePhoto) {}
    public record UserCreateRequest(
            @NotBlank @Size(min = 3, max = 50) @Pattern(regexp = "[A-Za-z0-9._-]+") String username,
            @NotBlank @Size(min = 8, max = 100) String password,
            @NotBlank @Size(max = 120) String fullName,
            @NotBlank @Pattern(regexp = "ADMIN|PHARMACIST") String role,
            @Size(max = 100) String pharmacistRegNo,
            @NotBlank String branchId,
            @Size(max = 250000) String profilePhoto) {
        public UserCreateRequest(String username, String password, String fullName, String role,
                                 String pharmacistRegNo, String branchId) {
            this(username, password, fullName, role, pharmacistRegNo, branchId, null);
        }
    }
    public record UserRoleRequest(
            @NotBlank @Pattern(regexp = "ADMIN|PHARMACIST") String role,
            @Size(max = 100) String pharmacistRegNo) {}
    public record UserActiveRequest(@NotNull Boolean active) {}
    public record UserResponse(String id, String username, String fullName, List<String> roles,
                               String pharmacistRegNo, boolean active, String branchId, String branchName,
                               String profilePhoto) {}

    public record MedicineRequest(
            @NotBlank String brandName, String genericName, String manufacturer, String dosageForm,
            @Min(1) int unitsPerPack, String hsnCode, @NotNull BigDecimal gstPercent,
            @NotBlank String schedule, String storage, @Min(0) int reorderLevel, String barcode,
            PatientGroup patientGroup, @Valid List<DosingRuleRequest> dosingRules) {}
    public record StockImportPreview(int totalRows, String quantityUnit,
                                     List<UnmatchedStockMedicine> unmatchedMedicines,
                                     String supplierId, String supplierName, String supplierInvoiceNo,
                                     LocalDate invoiceDate, boolean duplicateInvoice) {
        public StockImportPreview(int totalRows, String quantityUnit,
                                  List<UnmatchedStockMedicine> unmatchedMedicines) {
            this(totalRows, quantityUnit, unmatchedMedicines, null, null, null, null, false);
        }
    }
    public record UnmatchedStockMedicine(String name, List<Integer> rowNumbers,
                                         BigDecimal suggestedGstPercent, Integer suggestedUnitsPerPack,
                                         String suggestedGenericName) {}
    public record StockImportMedicineResolution(String sourceName, String medicineId,
                                                MedicineRequest createMedicine) {}
    public record SalesAuditReport(LocalDate date, long invoiceCount, long completedCount, long cancelledCount,
                                   BigDecimal totalSales, List<SalesAuditInvoice> invoices) {}
    public record SalesAuditInvoice(Sale invoice, List<AuditLog> auditLogs) {}
    public record SaleDraftItemRequest(
            @NotBlank @Size(max = 100) String medicineId,
            @Min(1) @Max(100000) int qty,
            @NotBlank @Pattern(regexp = "PACK|UNIT") String saleUnit,
            @NotNull @DecimalMin("0.0") BigDecimal discountAmountPerPack,
            @Size(max = 20) String discountDraft,
            @DecimalMin("0.0") @DecimalMax("100.0") BigDecimal appliedDiscountPercent,
            @NotBlank @Size(max = 150) String brandName,
            @Size(max = 150) String genericName,
            @Size(max = 100) String dosageForm,
            @NotBlank @Size(max = 20) String schedule,
            @NotNull @DecimalMin("0.0") BigDecimal gstPercent,
            @Min(1) @Max(10000) int unitsPerPack,
            @Min(0) @Max(1000000) int stock,
            @DecimalMin("0.0") BigDecimal mrp,
            LocalDate nearestExpiry,
            PatientGroup patientGroup) {}
    public record SaleDraftRequest(
            @Size(max = 120) String customerName,
            @Size(max = 20) String customerPhone,
            @Size(max = 500) String customerAddress,
            PatientType patientType,
            @Size(max = 10) String patientAge,
            @Size(max = 120) String doctorName,
            @Size(max = 100) String doctorRegNo,
            @Size(max = 50) String dispensingPharmacistUsername,
            boolean interState,
            @Size(max = 30) String paymentMode,
            @NotEmpty @Size(max = 100) List<@Valid SaleDraftItemRequest> items) {}
    public record SaleDraftResponse(
            String id, LocalDateTime createdAt, LocalDateTime updatedAt,
            String customerName, String customerPhone, String customerAddress,
            PatientType patientType, String patientAge, String doctorName, String doctorRegNo,
            String dispensingPharmacistUsername, boolean interState, String paymentMode,
            List<SaleDraftItemRequest> items) {}
    public record SaleDraftSummary(String id, LocalDateTime updatedAt, String customerName,
                                   String customerPhone, int itemCount) {}
    public record DosingRuleRequest(PatientGroup group, Integer minAgeMonths, Integer maxAgeMonths,
                                    Double minWeightKg, Double maxWeightKg, DoseType doseType,
                                    Double doseMgPerKg, Double fixedDoseMg, Double maxDailyDoseMg,
                                    Integer timesPerDay) {}
    public record MedicineImportResponse(int imported, int rejected, List<String> errors) {}

    public record SupplierRequest(@NotBlank String name, String gstin, String drugLicenceNo,
                                 @Email @Size(max = 254) String email, String phone, String address,
                                 boolean allowDuplicate, @Size(max = 10) String panCardNo) {
        public SupplierRequest(String name, String gstin, String drugLicenceNo, String email,
                               String phone, String address, boolean allowDuplicate) {
            this(name, gstin, drugLicenceNo, email, phone, address, allowDuplicate, null);
        }
    }

    public record GrnItemReq(@NotBlank String medicineId, @NotBlank String batchNo, LocalDate mfgDate,
                             @NotNull LocalDate expiryDate, @Min(0) Integer packs, @Min(0) Integer freePacks,
                             @NotNull @DecimalMin("0.0") BigDecimal rate, @NotNull @DecimalMin("0.0") BigDecimal mrp,
                             @DecimalMin("0.0") @DecimalMax("100.0") BigDecimal discountPercent,
                             @Min(1) Integer qty, @Min(0) Integer freeQty,
                             @DecimalMin("0.0") @DecimalMax("100.0") BigDecimal gstPercent,
                             BigDecimal invoiceGstAmount, BigDecimal invoiceLineTotal, BigDecimal oldMrp,
                             BigDecimal effectiveUnitCost, BigDecimal schemePercent, String rackCode,
                             String mfrCode, String supplierItemName, String hsnCode, String pack) {
        public GrnItemReq(String medicineId, String batchNo, LocalDate mfgDate, LocalDate expiryDate,
                          Integer packs, Integer freePacks, BigDecimal rate, BigDecimal mrp,
                          BigDecimal discountPercent, Integer qty, Integer freeQty, BigDecimal gstPercent) {
            this(medicineId, batchNo, mfgDate, expiryDate, packs, freePacks, rate, mrp, discountPercent,
                    qty, freeQty, gstPercent, null, null, null, null, null, null, null, null, null, null);
        }
        public GrnItemReq(String medicineId, String batchNo, LocalDate mfgDate, LocalDate expiryDate,
                          int packs, int freePacks, BigDecimal rate, BigDecimal mrp) {
            this(medicineId, batchNo, mfgDate, expiryDate, packs, freePacks, rate, mrp, null, null, null, null);
        }
        public GrnItemReq(String medicineId, String batchNo, LocalDate mfgDate, LocalDate expiryDate,
                          int packs, int freePacks, BigDecimal rate, BigDecimal mrp, BigDecimal discountPercent) {
            this(medicineId, batchNo, mfgDate, expiryDate, packs, freePacks, rate, mrp, discountPercent, null, null, null);
        }
    }
    public record GrnRequest(@NotBlank String supplierId, @NotBlank String supplierInvoiceNo,
                             @NotNull LocalDate invoiceDate, @NotEmpty @Valid List<GrnItemReq> items,
                             LocalDate dueDate) {
        public GrnRequest(String supplierId, String supplierInvoiceNo, LocalDate invoiceDate, List<GrnItemReq> items) {
            this(supplierId, supplierInvoiceNo, invoiceDate, items, null);
        }
    }
    public record SupplierPdfLine(
            String itemName, Integer qty, String batchNo, LocalDate expiryDate, BigDecimal mrp,
            BigDecimal rate, String hsnCode, BigDecimal totalAmount,
            Integer freeQty, Integer unitsPerPack, BigDecimal gstPercent, // needed to put the bill into stock
            @Size(max = 40) String pack) { // exactly as printed: 10, 15'S, 100ML, VIAL
        public SupplierPdfLine(String itemName, Integer qty, String batchNo, LocalDate expiryDate, BigDecimal mrp,
                               BigDecimal rate, String hsnCode, BigDecimal totalAmount,
                               Integer freeQty, Integer unitsPerPack, BigDecimal gstPercent) {
            this(itemName, qty, batchNo, expiryDate, mrp, rate, hsnCode, totalAmount, freeQty, unitsPerPack, gstPercent,
                    unitsPerPack == null ? null : String.valueOf(unitsPerPack));
        }
        public SupplierPdfLine(String itemName, Integer qty, String batchNo, LocalDate expiryDate, BigDecimal mrp,
                               BigDecimal rate, String hsnCode, BigDecimal totalAmount) {
            this(itemName, qty, batchNo, expiryDate, mrp, rate, hsnCode, totalAmount, null, null, null, null);
        }
    }
    public record SupplierPdfFooter(
            BigDecimal goodsValue, BigDecimal discountValue, BigDecimal gstValue, BigDecimal rounding,
            BigDecimal invoiceAmount, Integer totalQty, Integer totalFreeQty,
            BigDecimal schemeValue, BigDecimal tcsAmount, BigDecimal adjustmentValue, BigDecimal debitNoteValue) {
        public SupplierPdfFooter(BigDecimal goodsValue, BigDecimal discountValue, BigDecimal gstValue,
                                 BigDecimal rounding, BigDecimal invoiceAmount, Integer totalQty,
                                 Integer totalFreeQty) {
            this(goodsValue, discountValue, gstValue, rounding, invoiceAmount, totalQty, totalFreeQty,
                    null, null, null, null);
        }
    }
    public record SupplierPdfInvoice(
            String invoiceNo, LocalDate invoiceDate, List<SupplierPdfLine> lines, List<String> ocrWarnings,
            boolean reviewConfirmed, boolean aiAssisted,
            BigDecimal grandTotal) { // read from the bill for review; the user can correct it
        public SupplierPdfInvoice(String invoiceNo, LocalDate invoiceDate, List<SupplierPdfLine> lines,
                                  List<String> ocrWarnings, boolean reviewConfirmed, boolean aiAssisted) {
            this(invoiceNo, invoiceDate, lines, ocrWarnings, reviewConfirmed, aiAssisted, null);
        }
    }
    public record SupplierPdfPreview(
            String supplierId, String supplierName, SupplierPdfInvoice invoice, boolean duplicateInvoice,
            String supplierWarning, String suggestedSupplierId) {
        public SupplierPdfPreview(String supplierId, String supplierName, SupplierPdfInvoice invoice, boolean duplicateInvoice) {
            this(supplierId, supplierName, invoice, duplicateInvoice, null, null);
        }
    }
    public record SupplierPdfImportRequest(@NotBlank String supplierId,
                                          @NotNull @Valid SupplierPdfInvoice invoice) {}
    public record SupplierPdfDraftSummary(String id, String supplierId, String supplierName,
                                          String invoiceNo, LocalDate invoiceDate,
                                          LocalDateTime updatedAt, int lineCount) {}
    public record SupplierPdfDraftResponse(String id, String supplierId, String fileName,
                                           SupplierPdfPreview preview,
                                           LocalDateTime createdAt, LocalDateTime updatedAt) {}
    public record SupplierPdfDraftFile(String fileName, byte[] content) {}
    public record PurchaseDetail(Grn purchase, List<SupplierPayment> payments) {}
    public record PurchaseFilters(LocalDate from, LocalDate to, String supplierId, String paymentStatus,
                                  String source, String q, int page, int pageSize, String sort, String direction) {}
    public record PurchasePage(List<Grn> purchases, int page, int pageSize, long total,
                               BigDecimal netTotal, BigDecimal paidTotal, BigDecimal balanceTotal) {}
    public record SupplierPaymentRequest(@NotNull @DecimalMin(value = "0.01") BigDecimal amount,
                                         @NotNull LocalDate paymentDate,
                                         @NotBlank @Pattern(regexp = "CASH|UPI|BANK_TRANSFER|CHEQUE|OTHER") String mode,
                                         @Size(max = 100) String referenceNo, @Size(max = 500) String notes) {}
    public record PurchaseCorrectionLine(String batchNo, LocalDate expiryDate, BigDecimal mrp, BigDecimal rate,
                                         Integer qty, Integer freeQty, BigDecimal totalAmount) {}
    public record PurchaseCorrection(@NotBlank String supplierId, @NotBlank @Size(max = 50) String invoiceNo,
                                     @NotNull LocalDate invoiceDate, BigDecimal total, List<PurchaseCorrectionLine> lines) {}
    public record PurchaseVoidRequest(@NotBlank @Size(min = 3, max = 500) String reason) {}
    public record PurchaseDailyReport(LocalDate date, long invoices, long items, BigDecimal taxable,
                                      BigDecimal gst, BigDecimal net) {}
    public record PurchaseMonthlyReport(String month, long invoices, BigDecimal net) {}
    public record PurchaseVendorReport(String supplierId, String supplierName, String gstin, long invoices,
                                       BigDecimal purchased, BigDecimal paid, BigDecimal outstanding,
                                       BigDecimal overdue, LocalDate lastPurchaseDate, BigDecimal sharePercent) {}
    public record SupplierRevenueReport(String period, String supplierId, String supplierName,
                                       long purchaseInvoices, BigDecimal purchased, BigDecimal paid,
                                       BigDecimal purchaseOutstanding, long salesBills, long unitsSold,
                                       BigDecimal salesRevenue, BigDecimal salesLessPurchases) {}
    public record SupplierOrderOption(String id, String name, String gstin) {}
    public record SupplierOrderRow(String invoiceId, String supplierId, String supplierName, String supplierGstin,
                                   String invoiceNo, LocalDate invoiceDate, String medicineId, String medicineName,
                                   String medicineCode, String batchNo, LocalDate mfgDate, LocalDate expiryDate,
                                   String quantityUnit, int qty, int freeQty, int unitsPerPack,
                                   BigDecimal purchaseRate, BigDecimal mrp, BigDecimal gstPercent,
                                   BigDecimal discountPercent, BigDecimal lineTaxableAmount,
                                   BigDecimal lineTaxAmount, BigDecimal lineTotal, String source) {}
    public record SupplierOrderDailyReport(LocalDate date, long invoices, long medicineLines,
                                           long units, BigDecimal value) {}
    public record SupplierOrderMonthlyReport(String month, long invoices, long medicineLines,
                                             long units, BigDecimal value) {}
    public record SupplierOrderReport(List<SupplierOrderOption> suppliers, List<SupplierOrderRow> items,
                                      int page, int pageSize, long total, long totalInvoices,
                                      long totalLines, long totalMedicines, long totalUnits,
                                      BigDecimal totalValue, List<SupplierOrderDailyReport> daily,
                                      List<SupplierOrderMonthlyReport> monthly) {}
    public record PurchaseReportTotals(BigDecimal today, BigDecimal month, BigDecimal outstanding,
                                       long overdueInvoices) {}

    public record SaleItemReq(@NotBlank String medicineId, @Min(1) int qty,
                              @DecimalMin("0.0") BigDecimal discountAmountPerPack) {}
    /**
     * An item that is not in the medicine/product catalogue, typed in by the cashier at billing time.
     * It is saved only on the invoice (Sale.Line with itemSource=MANUAL) and never added to the catalogue
     * or to stock.
     */
    public record ManualSaleItemReq(
            @NotBlank(message = "Item name is required") @Size(max = 150) String name,
            @NotBlank(message = "Item type is required")
            @Pattern(regexp = "MEDICINE|GENERAL_PRODUCT", message = "Item type must be MEDICINE or GENERAL_PRODUCT") String itemType,
            @Min(value = 1, message = "Quantity must be at least 1") @Max(value = 100000, message = "Quantity is too large") int qty,
            @NotBlank(message = "Unit is required") @Size(max = 20) String unit,
            @NotNull(message = "Price per unit is required") @DecimalMin(value = "0.01", message = "Price per unit must be more than zero")
            @DecimalMax(value = "1000000", message = "Price per unit is too large") @Digits(integer = 7, fraction = 2) BigDecimal unitPrice,
            @DecimalMin(value = "0", message = "Discount cannot be negative")
            @DecimalMax(value = "100", message = "Discount cannot be more than 100%") BigDecimal discountPercent,
            @NotNull(message = "GST % is required") BigDecimal gstPercent,
            Boolean priceIncludesGst,
            @Size(max = 40) String batchNo,
            LocalDate expiryDate,
            @Size(max = 8) @Pattern(regexp = "^$|^[0-9]{4,8}$", message = "HSN code must be 4 to 8 digits") String hsn,
            @Size(max = 300) String remarks) {}
    /** At least one of items (catalogue) or manualItems must be given; checked in SalesService. */
    public record SaleRequest(@Size(max = 120) String customerName, @NotBlank @Size(max = 20) String customerPhone,
                              @Size(max = 500) String customerAddress, PatientType patientType,
                              @Min(0) @Max(120) Integer patientAge, @Size(max = 120) String doctorName,
                              @Size(max = 100) String doctorRegNo, @Size(max = 50) String dispensingPharmacistUsername,
                              boolean interState, @NotBlank String paymentMode,
                              @Valid List<SaleItemReq> items, Boolean sendSms, Integer redeemPoints,
                              @Size(max = 15) String customerGstin,
                              @Valid @Size(max = 100, message = "A bill can have at most 100 manual items") List<ManualSaleItemReq> manualItems) {}
    public record DiscountSettingsUpdateRequest(@Min(0) @Max(100) int pharmacistDiscountPercent) {}
    public record DiscountSettingsResponse(int pharmacistDiscountPercent, int staffDiscountPercent,
                                           int adminDiscountPercent, String updatedBy,
                                           LocalDateTime updatedAt) {}
    public record PharmacyProfileUpdateRequest(
            @NotBlank @Size(max = 150) String pharmacyName,
            @NotBlank @Size(max = 500) String pharmacyAddress,
            @NotBlank @Size(max = 30) String drugLicenceNo,
            @NotBlank @Size(max = 15) String gstin) {}
    public record PharmacyProfileResponse(String pharmacyName, String pharmacyAddress, String drugLicenceNo,
                                          String gstin, String updatedBy, LocalDateTime updatedAt) {}
    public record BranchRequest(@NotBlank @Size(max = 100) String branchName,
                                @NotBlank @Size(max = 150) String pharmacyName,
                                @NotBlank @Size(max = 500) String pharmacyAddress,
                                @NotBlank @Size(max = 30) String drugLicenceNo,
                                @NotBlank @Size(max = 15) String gstin,
                                @Email @Size(max = 254) String email,
                                @Size(max = 100) String pharmacistRegNo,
                                @Size(max = 10) String panCardNo) {
        public BranchRequest(String branchName, String pharmacyName, String pharmacyAddress,
                             String drugLicenceNo, String gstin, String email, String pharmacistRegNo) {
            this(branchName, pharmacyName, pharmacyAddress, drugLicenceNo, gstin, email,
                    pharmacistRegNo, null);
        }
    }
    public record BranchResponse(String id, String branchName, String pharmacyName, String pharmacyAddress,
                                 String drugLicenceNo, String gstin, boolean active,
                                 String updatedBy, LocalDateTime updatedAt, String email,
                                 String pharmacistRegNo, String panCardNo) {
        public BranchResponse(String id, String branchName, String pharmacyName, String pharmacyAddress,
                              String drugLicenceNo, String gstin, boolean active, String updatedBy,
                              LocalDateTime updatedAt, String email, String pharmacistRegNo) {
            this(id, branchName, pharmacyName, pharmacyAddress, drugLicenceNo, gstin, active,
                    updatedBy, updatedAt, email, pharmacistRegNo, null);
        }
    }
    public record PatientLookupResponse(boolean registered, String patientRegNo, String name, String phone,
                                        String address,
                                        PatientType patientType, Integer patientAge) {}
    public record CancelRequest(@NotBlank String reason) {}

    public record AdjustRequest(@NotBlank String batchId, int qtyDelta, @NotBlank String reason) {}
    public record StatusRequest(@NotBlank String status) {}
    public record StockRequestCreate(String medicineId, @NotBlank @Size(max = 150) String medicineName,
                                     @NotBlank @Size(max = 24) @Pattern(regexp = "[+0-9() .-]{8,24}") String mobileNo,
                                     @Min(1) @Max(100000) int requestedUnits, @Size(max = 500) String notes,
                                     PatientGroup patientGroup, @Min(0) @Max(120) Integer minAgeYears,
                                     @Min(0) @Max(120) Integer maxAgeYears) {}
    public record StockRequestUpdate(@NotBlank @Pattern(regexp = "ORDERED|FULFILLED|REJECTED") String status,
                                     @Size(max = 500) String adminNote,
                                     @Size(max = 100) String medicineId) {}
    public record MedicineOrderRequest(
            @NotBlank @Size(max = 150) String medicineName,
            @Size(max = 120) String strength,
            @NotNull @Min(1) @Max(100000) Integer quantity,
            @NotBlank @Pattern(regexp = "strips|boxes|bottles|vials|tubes|pieces") String unit,
            @NotBlank @Pattern(regexp = "NORMAL|URGENT") String priority,
            @Size(max = 500) String note) {}
    public record MedicineOrderReviewRequest(boolean reviewed) {}
    public record MedicineOrderEmailRequest(@NotBlank String supplierId, @Size(max = 1000) String message, String format) {}

    // ---- responses ----
    public record LookupRow(String medicineId, String brandName, String genericName, String dosageForm, String schedule,
                            BigDecimal gstPercent, int unitsPerPack, int stock, BigDecimal mrp,
                            LocalDate nearestExpiry, PatientGroup patientGroup, List<NoExpiryBatch> noExpiry) {}
    /** Stock whose expiry was not on the supplier bill: listed, but not sold until the expiry is entered. */
    public record NoExpiryBatch(String batchId, String batchNo, int qty) {}
    public record BatchExpiryRequest(@NotNull LocalDate expiryDate) {}
    public record BatchView(String id, String medicineId, String medicineName, String batchNo, LocalDate mfgDate,
                            LocalDate expiryDate, BigDecimal mrp, BigDecimal purchaseRate, int qtyAvailable,
                            int unitsPerPack, String status) {}
    /** received = units bought for the batches that still hold sellable stock (0 when unknown). */
    public record LowStockRow(String medicineId, String name, int stock, int reorderLevel, int received) {}
    public record DailySalesReport(LocalDate date, BigDecimal sales, int bills) {}
    public record PaymentModeReport(String paymentMode, BigDecimal sales, int bills) {}
    public record DashboardResponse(BigDecimal todaySales, int todayBills, long expiringSoon, long expired,
                                    List<LowStockRow> lowStock, List<DailySalesReport> salesTrend,
                                    List<PaymentModeReport> paymentBreakdown,
                                    PurchaseReportTotals purchaseTotals,
                                    BigDecimal costOfGoodsSold, BigDecimal totalProfit,
                                    BigDecimal purchaseRangeTotal, Long purchaseRangeCount, BigDecimal salesExGst) {}
}
