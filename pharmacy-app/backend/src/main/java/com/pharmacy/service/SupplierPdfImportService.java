package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Supplier;
import com.pharmacy.model.SupplierInvoiceDocument;
import com.pharmacy.model.SupplierItemMap;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.SupplierItemMapRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.GrnItemReq;
import com.pharmacy.web.Dto.GrnRequest;
import com.pharmacy.web.Dto.SupplierPdfFooter;
import com.pharmacy.web.Dto.SupplierPdfImportRequest;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import com.pharmacy.web.Dto.SupplierPdfPreview;
import jakarta.annotation.PostConstruct;
import org.bson.Document;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.io.IOException;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.CompoundIndexDefinition;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class SupplierPdfImportService {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final long MAX_PDF_BYTES = 15L * 1024 * 1024;
    private final AvenuesInvoiceOcrService ocr;
    private final SupplierRepository suppliers;
    private final MedicineRepository medicines;
    private final SupplierItemMapRepository itemMaps;
    private final GrnRepository grns;
    private final PurchaseService purchases;
    private final MongoTemplate mongo;

    @PostConstruct
    void ensureIndexes() {
        ensureIndex("supplier_item_normalized_name",
                new Document("supplierId", 1).append("normalizedSupplierItemName", 1), true);
        ensureIndex("supplier_item_codes",
                new Document("supplierId", 1).append("rackCode", 1).append("mfrCode", 1), false);
    }

    private void ensureIndex(String name, Document keys, boolean unique) {
        boolean exists = mongo.indexOps(SupplierItemMap.class).getIndexInfo().stream()
                .anyMatch(index -> name.equals(index.getName()));
        if (exists) return;
        if (unique) {
            mongo.indexOps(SupplierItemMap.class).ensureIndex(
                    new CompoundIndexDefinition(keys).unique().named(name));
        } else {
            mongo.indexOps(SupplierItemMap.class).ensureIndex(
                    new CompoundIndexDefinition(keys).named(name));
        }
    }

    public SupplierPdfPreview preview(String supplierId, MultipartFile file) {
        if (blank(supplierId))
            throw ApiException.bad("Select a supplier from the supplier list before uploading the PDF.");
        SupplierPdfInvoice extracted = ocr.extract(file);
        Supplier supplier = supplier(supplierId);
        var medicineById = medicines.findAll().stream()
                .collect(Collectors.toMap(Medicine::getId, Function.identity(), (first, ignored) -> first));
        List<SupplierPdfLine> lines = extracted.lines().stream()
                .map(line -> withSavedMapping(supplier.getId(), line, medicineById)).toList();
        List<String> ocrWarnings = new ArrayList<>(extracted.ocrWarnings());
        if (!blank(extracted.supplierGstin()) && !blank(supplier.getGstin())
                && !normalizeCode(extracted.supplierGstin()).equals(normalizeCode(supplier.getGstin())))
            ocrWarnings.add("Supplier GSTIN read from the invoice does not match the selected supplier; verify it before importing.");
        SupplierPdfInvoice invoice = new SupplierPdfInvoice(extracted.invoiceNo(), extracted.invoiceDate(),
                extracted.dueDate(), extracted.customerCode(),
                extracted.supplierGstin() == null ? supplier.getGstin() : extracted.supplierGstin(),
                extracted.supplierName() == null ? supplier.getName() : extracted.supplierName(),
                extracted.supplierDrugLicenceNo() == null ? supplier.getDrugLicenceNo() : extracted.supplierDrugLicenceNo(),
                extracted.supplierPhone() == null ? supplier.getPhone() : extracted.supplierPhone(),
                extracted.supplierEmail() == null ? supplier.getEmail() : extracted.supplierEmail(),
                extracted.supplierAddress() == null ? supplier.getAddress() : extracted.supplierAddress(),
                lines, extracted.footer(), ocrWarnings, false,
                extracted.representativeCode(), extracted.representativeName(),
                extracted.salesmanMobile(), extracted.edOrderNo());
        return checks(supplier, invoice);
    }

    public SupplierPdfPreview reviewDraft(String supplierId, SupplierPdfInvoice invoice) {
        if (blank(supplierId))
            throw ApiException.bad("Select a supplier from the supplier list before saving this draft.");
        if (invoice == null)
            throw ApiException.bad("Invoice values are required to save this draft.");
        return checks(supplier(supplierId), invoice);
    }

    @Transactional
    public Grn importReviewed(SupplierPdfImportRequest request, MultipartFile originalPdf) {
        if (request == null || blank(request.supplierId()))
            throw ApiException.bad("Select a supplier from the supplier list before importing the PDF.");
        SupplierPdfInvoice invoice = request.invoice();
        if (invoice == null || !invoice.reviewConfirmed())
            throw ApiException.bad("Review the OCR values and confirm them before importing stock.");
        byte[] pdfContent = originalPdfContent(originalPdf);
        return importReviewedStored(request, pdfContent, originalPdfName(originalPdf, invoice.invoiceNo()));
    }

    @Transactional
    public Grn importReviewedStored(SupplierPdfImportRequest request, byte[] pdfContent, String pdfFileName) {
        if (request == null || blank(request.supplierId()))
            throw ApiException.bad("Select a supplier from the supplier list before importing the PDF.");
        SupplierPdfInvoice invoice = request.invoice();
        if (invoice == null || !invoice.reviewConfirmed())
            throw ApiException.bad("Review the OCR values and confirm them before importing stock.");
        validateStoredPdf(pdfContent, pdfFileName);
        if (invoice.invoiceNo() == null || invoice.invoiceNo().isBlank() || invoice.invoiceNo().length() > 50)
            throw ApiException.bad("A valid supplier invoice number is required.");
        if (invoice.invoiceDate() == null) throw ApiException.bad("Invoice date is required.");
        if (invoice.dueDate() == null) throw ApiException.bad("Due date is required for this supplier invoice.");
        if (blank(invoice.customerCode())) throw ApiException.bad("Customer code is required from the supplier invoice.");
        if (blank(invoice.supplierGstin())) throw ApiException.bad("Supplier GSTIN is required from the supplier invoice.");
        Supplier supplier = supplier(request.supplierId());
        if (invoice.dueDate().isBefore(invoice.invoiceDate()))
            throw ApiException.bad("Due date cannot be before invoice date.");
        if (supplier != null && !blank(supplier.getGstin())
                && !normalizeCode(invoice.supplierGstin()).equals(normalizeCode(supplier.getGstin())))
            throw ApiException.bad("Supplier GSTIN on the invoice does not match the selected supplier.");
        String invoiceNo = invoice.invoiceNo().trim().toUpperCase(Locale.ROOT);
        if (isDuplicate(supplier, invoice.supplierGstin(), invoiceNo))
            throw ApiException.conflict("This supplier invoice number has already been imported.");
        SupplierPdfFooter footer = invoice.footer();
        if (footer == null) throw ApiException.bad("Enter and verify the invoice footer totals.");
        if (invoice.lines() == null || invoice.lines().isEmpty())
            throw ApiException.bad("The invoice has no medicine lines to import.");
        if (invoice.lines().size() > 100)
            throw ApiException.bad("This invoice contains too many lines to review safely.");
        validateFooter(invoice.lines(), footer);

        List<GrnItemReq> items = new ArrayList<>();
        List<SupplierPdfLine> mappedLines = new ArrayList<>();
        List<Medicine> catalog = medicines.findAll();
        for (int index = 0; index < invoice.lines().size(); index++) {
            SupplierPdfLine line = invoice.lines().get(index);
            int row = line.lineNumber() == null ? index + 1 : line.lineNumber();
            validateLine(line, row);
            Medicine medicine = catalog.stream().filter(item -> item.getId().equals(line.medicineId()))
                    .findFirst().orElseThrow(() -> ApiException.bad(
                            "Invoice line " + row + " must be matched to an active catalogue medicine."));
            if (!medicine.isActive())
                throw ApiException.bad("Invoice line " + row + " matches an inactive medicine.");
            int includedQuantity = Math.addExact(line.qty(), line.freeQty());
            if (includedQuantity < 1)
                throw ApiException.bad("Invoice line " + row + " must have a positive paid or free quantity.");
            BigDecimal effectiveCost = line.lineTotal().divide(BigDecimal.valueOf(includedQuantity),
                    6, RoundingMode.HALF_UP);
            items.add(new GrnItemReq(medicine.getId(), line.batchNo(), null, line.expiryDate(),
                    line.qty(), line.freeQty(), line.saleRate(), line.mrp(), line.discountPercent(),
                    null, null, line.gstPercent(), line.gstAmount(), line.lineTotal(), line.oldMrp(),
                    effectiveCost, line.schemePercent(), line.rackCode(), line.mfrCode(),
                    line.supplierItemName(), line.hsnCode(), line.pack()));
            mappedLines.add(line);
        }

        String supplierId = supplier.getId();
        GrnRequest grnRequest = new GrnRequest(supplier.getId(), invoiceNo,
                invoice.invoiceDate(), items, invoice.dueDate());
        Grn grn = purchases.createAvenuesGrn(grnRequest, footer, invoice.customerCode(), invoice.supplierGstin(),
                invoice.representativeCode(), invoice.representativeName(),
                invoice.salesmanMobile(), invoice.edOrderNo());
        SupplierInvoiceDocument document = mongo.save(SupplierInvoiceDocument.builder()
                .grnId(grn.getId()).branchId(grn.getBranchId()).fileName(pdfFileName)
                .content(pdfContent).createdAt(LocalDateTime.now(InventoryService.IST)).build());
        grn.setInvoiceDocumentId(document.getId());
        grn = grns.save(grn);
        mappedLines.forEach(line -> saveMapping(supplierId, line));
        return grn;
    }

    static byte[] originalPdfContent(MultipartFile file) {
        if (file == null || file.isEmpty())
            throw ApiException.bad("Attach the original supplier invoice PDF before importing.");
        if (file.getSize() > MAX_PDF_BYTES)
            throw ApiException.bad("PDF must be 15 MB or smaller.");
        String name = file.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".pdf"))
            throw ApiException.bad("Only PDF invoices can be attached to a purchase.");
        try {
            byte[] content = file.getBytes();
            if (content.length < 5 || content[0] != '%' || content[1] != 'P'
                    || content[2] != 'D' || content[3] != 'F' || content[4] != '-')
                throw ApiException.bad("The attached invoice is not a valid PDF file.");
            return content;
        } catch (IOException exception) {
            throw ApiException.bad("Could not read the original invoice PDF.");
        }
    }

    private static void validateStoredPdf(byte[] content, String fileName) {
        if (content == null || content.length < 5)
            throw ApiException.bad("Attach the original supplier invoice PDF before importing.");
        if (content.length > MAX_PDF_BYTES)
            throw ApiException.bad("PDF must be 15 MB or smaller.");
        if (fileName == null || !fileName.toLowerCase(Locale.ROOT).endsWith(".pdf"))
            throw ApiException.bad("Only PDF invoices can be attached to a purchase.");
        if (content[0] != '%' || content[1] != 'P' || content[2] != 'D'
                || content[3] != 'F' || content[4] != '-')
            throw ApiException.bad("The attached invoice is not a valid PDF file.");
    }

    static String originalPdfName(MultipartFile file, String invoiceNo) {
        String name = file.getOriginalFilename();
        String baseName = name == null ? "" : name.replace('\\', '/');
        baseName = baseName.substring(baseName.lastIndexOf('/') + 1)
                .replaceAll("[^A-Za-z0-9._ -]", "_").replaceAll("\\s+", "_");
        String fallback = blank(invoiceNo) ? "supplier-invoice" : invoiceNo;
        return baseName.isBlank() ? "invoice-" + fallback.replaceAll("[^A-Za-z0-9._-]", "_") + ".pdf"
                : baseName;
    }

    private SupplierPdfPreview checks(Supplier supplier, SupplierPdfInvoice invoice) {
        SupplierPdfFooter footer = invoice.footer();
        BigDecimal lineTotals = sumLines(invoice.lines(), SupplierPdfLine::lineTotal);
        BigDecimal amountDifference = lineTotals == null || footer == null || footer.rounding() == null
                || footer.invoiceAmount() == null ? null
                : footer.invoiceAmount().subtract(lineTotals.add(footer.rounding())).setScale(2, RoundingMode.HALF_UP);
        Integer qtySum = sumCounts(invoice.lines(), SupplierPdfLine::qty);
        Integer freeQtySum = sumCounts(invoice.lines(), SupplierPdfLine::freeQty);
        Integer qtyDifference = qtySum == null || footer == null || footer.totalQty() == null
                ? null : footer.totalQty() - qtySum;
        Integer freeQtyDifference = freeQtySum == null || footer == null || footer.totalFreeQty() == null
                ? null : footer.totalFreeQty() - freeQtySum;
        boolean duplicate = invoice.invoiceNo() != null && !invoice.invoiceNo().isBlank()
                && isDuplicate(supplier, invoice.supplierGstin(), invoice.invoiceNo().trim());
        return new SupplierPdfPreview(supplier.getId(), supplier.getName(), invoice, duplicate, amountDifference != null
                && amountDifference.compareTo(BigDecimal.ZERO) == 0,
                Integer.valueOf(0).equals(qtyDifference), Integer.valueOf(0).equals(freeQtyDifference),
                amountDifference, qtyDifference, freeQtyDifference);
    }

    private SupplierPdfLine withSavedMapping(
            String supplierId, SupplierPdfLine line, java.util.Map<String, Medicine> medicineById) {
        Optional<SupplierItemMap> match = Optional.empty();
        if (!blank(supplierId) && !blank(line.rackCode()) && !blank(line.mfrCode()))
            match = itemMaps.findBySupplierIdAndRackCodeAndMfrCode(
                    supplierId, normalizeCode(line.rackCode()), normalizeCode(line.mfrCode()));
        String medicineId = match.map(SupplierItemMap::getMedicineId).orElse(line.medicineId());
        Medicine medicine = medicineId == null ? null : medicineById.get(medicineId);
        if ((medicine == null || !medicine.isActive()) && !blank(supplierId) && !blank(line.supplierItemName())) {
            match = itemMaps.findBySupplierIdAndNormalizedSupplierItemName(
                    supplierId, normalizeName(line.supplierItemName()));
            medicineId = match.map(SupplierItemMap::getMedicineId).orElse(null);
            medicine = medicineId == null ? null : medicineById.get(medicineId);
        }
        if (medicine == null || !medicine.isActive()) medicineId = null;
        return new SupplierPdfLine(line.lineNumber(), line.rackCode(), line.mfrCode(), line.qty(), line.freeQty(),
                line.supplierItemName(), line.oldMrp(), line.pack(), line.batchNo(), line.expiryDate(), line.mrp(),
                line.hsnCode(), line.saleRate(), line.schemePercent(), line.discountPercent(), line.gstPercent(),
                line.gstAmount(), line.lineTotal(), medicineId, line.fieldConfidence(), line.lowConfidenceFields());
    }

    private void saveMapping(String supplierId, SupplierPdfLine line) {
        String normalizedName = normalizeName(line.supplierItemName());
        if (normalizedName.isBlank()) return;
        SupplierItemMap map = itemMaps.findBySupplierIdAndNormalizedSupplierItemName(supplierId, normalizedName)
                .orElseGet(SupplierItemMap::new);
        map.setSupplierId(supplierId);
        map.setSupplierItemName(line.supplierItemName().trim());
        map.setNormalizedSupplierItemName(normalizedName);
        map.setRackCode(normalizeCode(line.rackCode()));
        map.setMfrCode(normalizeCode(line.mfrCode()));
        map.setMedicineId(line.medicineId());
        itemMaps.save(map);
    }

    private static void validateFooter(List<SupplierPdfLine> lines, SupplierPdfFooter footer) {
        if (footer.goodsValue() == null || footer.discountValue() == null || footer.gstValue() == null
                || footer.rounding() == null || footer.invoiceAmount() == null
                || footer.totalQty() == null || footer.totalFreeQty() == null)
            throw ApiException.bad("Complete all invoice footer values before importing.");
        if (footer.goodsValue().signum() < 0 || footer.discountValue().signum() < 0
                || footer.gstValue().signum() < 0 || footer.invoiceAmount().signum() < 0
                || footer.totalQty() < 0 || footer.totalFreeQty() < 0)
            throw ApiException.bad("Invoice footer totals and quantities cannot be negative.");
        BigDecimal lineTotal = sumLines(lines, SupplierPdfLine::lineTotal);
        if (lineTotal == null || footer.invoiceAmount().compareTo(
                lineTotal.add(footer.rounding()).setScale(2, RoundingMode.HALF_UP)) != 0)
            throw ApiException.bad("Invoice amount check failed: sum of line totals plus rounding must equal invoice amount.");
        Integer qty = sumCounts(lines, SupplierPdfLine::qty);
        Integer freeQty = sumCounts(lines, SupplierPdfLine::freeQty);
        if (qty == null || !qty.equals(footer.totalQty()))
            throw ApiException.bad("Quantity check failed: medicine Qty values must equal footer Total Qty.");
        if (freeQty == null || !freeQty.equals(footer.totalFreeQty()))
            throw ApiException.bad("Free quantity check failed: medicine FQty values must equal footer Total F.Qty.");
    }

    private static void validateLine(SupplierPdfLine line, int row) {
        if (line == null || blank(line.supplierItemName()) || blank(line.medicineId()))
            throw ApiException.bad("Invoice line " + row + " must be matched to a medicine.");
        if (line.qty() == null || line.qty() < 0 || line.freeQty() == null || line.freeQty() < 0)
            throw ApiException.bad("Enter non-negative Qty and FQty for invoice line " + row + ".");
        if (line.qty() > 100000 || line.freeQty() > 100000)
            throw ApiException.bad("Qty and FQty cannot exceed 100,000 on invoice line " + row + ".");
        if (blank(line.batchNo()) || line.expiryDate() == null || line.mrp() == null
                || line.oldMrp() == null || line.saleRate() == null || line.lineTotal() == null
                || line.gstAmount() == null || line.gstPercent() == null || line.discountPercent() == null
                || line.schemePercent() == null || blank(line.pack()) || blank(line.hsnCode()))
            throw ApiException.bad("Complete batch, expiry, old/new MRP, pack, HSN, rates, GST, discount, scheme, and line total for invoice line " + row + ".");
        if (line.expiryDate().isBefore(LocalDate.now(InventoryService.IST).plusDays(1)))
            throw ApiException.bad("Invoice line " + row + " has an expired batch.");
        if (line.mrp().signum() < 0 || line.oldMrp().signum() < 0 || line.saleRate().signum() < 0
                || line.lineTotal().signum() < 0 || line.gstAmount().signum() < 0)
            throw ApiException.bad("Prices and amounts on invoice line " + row + " cannot be negative.");
        for (BigDecimal percentage : List.of(line.gstPercent(), line.discountPercent(), line.schemePercent())) {
            if (percentage.signum() < 0 || percentage.compareTo(HUNDRED) > 0)
                throw ApiException.bad("GST, discount, and scheme percentages must be between 0 and 100 on invoice line " + row + ".");
        }
        if (!List.of("0", "5", "12", "18", "28").contains(
                line.gstPercent().stripTrailingZeros().toPlainString()))
            throw ApiException.bad("GST on invoice line " + row + " must be 0, 5, 12, 18, or 28.");
    }

    private Supplier supplier(String supplierId) {
        Supplier supplier = suppliers.findById(supplierId)
                .filter(record -> !Boolean.FALSE.equals(record.getActive()))
                .orElseThrow(() -> ApiException.notFound("Active supplier not found."));
        if (!normalizeName(supplier.getName()).contains("AVENUES"))
            throw ApiException.bad("This PDF importer only supports Avenues Pharma distributor invoices.");
        return supplier;
    }

    private boolean isDuplicate(Supplier supplier, String supplierGstin, String invoiceNo) {
        return (supplier != null
                && grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase(supplier.getId(), invoiceNo))
                || (!blank(supplierGstin)
                && grns.existsBySupplierGstinAndSupplierInvoiceNoIgnoreCase(
                        normalizeCode(supplierGstin), invoiceNo));
    }

    private static <T> BigDecimal sumLines(List<SupplierPdfLine> lines, Function<SupplierPdfLine, BigDecimal> value) {
        if (lines == null || lines.isEmpty() || lines.stream().anyMatch(line -> line == null || value.apply(line) == null))
            return null;
        return lines.stream().map(value).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }

    private static Integer sumCounts(List<SupplierPdfLine> lines, Function<SupplierPdfLine, Integer> value) {
        if (lines == null || lines.isEmpty() || lines.stream().anyMatch(line -> line == null || value.apply(line) == null))
            return null;
        return lines.stream().map(value).mapToInt(Integer::intValue).sum();
    }

    private static String normalizeName(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private static String normalizeCode(String value) {
        return value == null ? "" : value.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
    }

    private static String trim(String value) {
        return blank(value) ? null : value.trim();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
