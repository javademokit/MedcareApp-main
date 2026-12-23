package com.pharmacy.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Getter
@Setter
@NoArgsConstructor
@Document("supplier_pdf_import_drafts")
public class SupplierPdfImportDraft {
    @Id private String id;
    @Indexed private String branchId;
    @Indexed private String createdBy;
    private String supplierId;
    private String supplierName;
    private String fileName;
    private byte[] pdfContent;
    private Invoice invoice;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public record Invoice(
            String invoiceNo, LocalDate invoiceDate, LocalDate dueDate, String customerCode, String supplierGstin,
            String supplierName, String supplierDrugLicenceNo, String supplierPhone,
            String supplierEmail, String supplierAddress, List<Line> lines, Footer footer,
            List<String> ocrWarnings, boolean reviewConfirmed, boolean aiAssisted, String representativeCode,
            String representativeName, String salesmanMobile, String edOrderNo) {
        public Invoice(String invoiceNo, LocalDate invoiceDate, LocalDate dueDate, String customerCode,
                       String supplierGstin, String supplierName, String supplierDrugLicenceNo, String supplierPhone,
                       String supplierEmail, String supplierAddress, List<Line> lines, Footer footer,
                       List<String> ocrWarnings, boolean reviewConfirmed, String representativeCode,
                       String representativeName, String salesmanMobile, String edOrderNo) {
            this(invoiceNo, invoiceDate, dueDate, customerCode, supplierGstin, supplierName, supplierDrugLicenceNo,
                    supplierPhone, supplierEmail, supplierAddress, lines, footer, ocrWarnings, reviewConfirmed,
                    false, representativeCode, representativeName, salesmanMobile, edOrderNo);
        }
    }

    public record Line(
            Integer lineNumber, String rackCode, String mfrCode, Integer qty, Integer freeQty,
            String supplierItemName, BigDecimal oldMrp, String pack, String batchNo, LocalDate expiryDate,
            BigDecimal mrp, String hsnCode, BigDecimal saleRate, BigDecimal schemePercent,
            BigDecimal discountPercent, BigDecimal gstPercent, BigDecimal gstAmount, BigDecimal lineTotal,
            String medicineId, Map<String, Double> fieldConfidence, List<String> lowConfidenceFields,
            Integer unitsPerPack) {}

    public record Footer(
            BigDecimal goodsValue, BigDecimal discountValue, BigDecimal gstValue, BigDecimal rounding,
            BigDecimal invoiceAmount, Integer totalQty, Integer totalFreeQty,
            BigDecimal schemeValue, BigDecimal tcsAmount, BigDecimal adjustmentValue, BigDecimal debitNoteValue) {}
}
