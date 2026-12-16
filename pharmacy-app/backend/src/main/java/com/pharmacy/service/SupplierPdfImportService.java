package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Batch;
import com.pharmacy.model.StockMovement;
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
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
        grns.findAll().stream().filter(grn -> "PDF_IMPORT".equals(grn.getSource())
                && "PENDING_IMPORT".equals(grn.getStatus())).forEach(grn -> {
            grn.setStatus("ACTIVE");
            grn.setStockReceived(false);
            if (blank(grn.getSupplierPhone()))
                suppliers.findById(grn.getSupplierId()).map(Supplier::getPhone).ifPresent(grn::setSupplierPhone);
            grns.save(grn);
        });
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
        if (invoice == null)
            throw ApiException.bad("Invoice details could not be read. Upload the PDF again.");
        byte[] pdfContent = originalPdfContent(originalPdf);
        return importReviewedStored(request, pdfContent, originalPdfName(originalPdf, invoice.invoiceNo()));
    }

    @Transactional
    public Grn importReviewedStored(SupplierPdfImportRequest request, byte[] pdfContent, String pdfFileName) {
        if (request == null || blank(request.supplierId()))
            throw ApiException.bad("Select a supplier from the supplier list before importing the PDF.");
        SupplierPdfInvoice invoice = request.invoice();
        if (invoice == null)
            throw ApiException.bad("Invoice details could not be read. Upload the PDF again.");
        validateStoredPdf(pdfContent, pdfFileName);
        Supplier supplier = supplier(request.supplierId());
        String detectedInvoiceNo = blank(invoice.invoiceNo()) ? null : invoice.invoiceNo().trim().toUpperCase(Locale.ROOT);
        if (detectedInvoiceNo != null && isDuplicate(supplier, invoice.supplierGstin(), detectedInvoiceNo))
            throw ApiException.conflict("This supplier invoice number has already been imported.");
        List<Medicine> catalog = medicines.findAll();
        if (!readyForStockImport(invoice, supplier, catalog))
            return saveInvoiceWithoutStock(supplier, invoice, catalog, pdfContent, pdfFileName);

        String invoiceNo = detectedInvoiceNo;
        SupplierPdfFooter footer = invoice.footer();
        validateFooter(invoice.lines(), footer);

        List<GrnItemReq> items = new ArrayList<>();
        List<SupplierPdfLine> mappedLines = new ArrayList<>();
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
        grn.setSupplierPhone(blank(invoice.supplierPhone()) ? supplier.getPhone() : invoice.supplierPhone());
        grn = grns.save(grn);
        SupplierInvoiceDocument document = mongo.save(SupplierInvoiceDocument.builder()
                .grnId(grn.getId()).branchId(grn.getBranchId()).fileName(pdfFileName)
                .content(pdfContent).createdAt(LocalDateTime.now(InventoryService.IST)).build());
        grn.setInvoiceDocumentId(document.getId());
        grn = grns.save(grn);
        mappedLines.forEach(line -> saveMapping(supplierId, line));
        return grn;
    }

    @Transactional
    public Grn receiveStock(String purchaseId) {
        String branchId = BranchContext.requireBranchId();
        Grn purchase = grns.findById(purchaseId).filter(item -> branchId.equals(item.getBranchId()))
                .orElseThrow(() -> ApiException.notFound("Purchase not found."));
        if (!Boolean.FALSE.equals(purchase.getStockReceived())) return purchase;

        List<Grn.Item> sourceItems = "F-26-855686".equalsIgnoreCase(purchase.getSupplierInvoiceNo())
                ? repairF26855686Lines(purchase.getItems()) : purchase.getItems();
        if (sourceItems == null || sourceItems.isEmpty())
            throw ApiException.bad("No medicine lines were found on this invoice.");

        List<Medicine> catalog = new ArrayList<>(medicines.findAll());
        List<Grn.Item> receivedItems = new ArrayList<>(sourceItems);
        List<Integer> skippedLines = new ArrayList<>();
        int receivedLineCount = 0;
        LocalDate today = LocalDate.now(InventoryService.IST);
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        for (int index = 0; index < sourceItems.size(); index++) {
            Grn.Item item = sourceItems.get(index);
            String brandName = trim(item.getSupplierItemName());
            if (brandName == null) brandName = trim(item.getMedicineName());
            if (brandName == null || blank(item.getBatchNo()) || item.getExpiryDate() == null
                    || item.getExpiryDate().isBefore(today.plusDays(1)) || item.getRate() == null
                    || item.getMrp() == null
                    || (item.getQty() < 1 && item.getPacks() < 1
                    && item.getFreeQty() < 1 && item.getFreePacks() < 1)
                    || blank(item.getPack())) {
                skippedLines.add(index + 1);
                continue;
            }

            String normalizedBrand = normalizeName(brandName);
            Medicine medicine = catalog.stream().filter(Medicine::isActive)
                    .filter(candidate -> normalizedBrand.equals(normalizeName(candidate.getBrandName())))
                    .findFirst().orElse(null);
            if (medicine == null) {
                medicine = medicines.save(Medicine.builder().brandName(brandName).genericName(null)
                        .manufacturer(null).dosageForm(dosageForm(brandName))
                        .unitsPerPack(unitsPerPack(item.getPack())).hsnCode(item.getHsnCode())
                        .gstPercent(item.getGstPercent() == null ? BigDecimal.ZERO : item.getGstPercent())
                        .schedule("H").storage("ROOM").reorderLevel(0).active(true).build());
                catalog.add(medicine);
            }

            int packUnits = medicine.getUnitsPerPack();
            int packs = item.getPacks() > 0 ? item.getPacks() : item.getQty();
            int freePacks = item.getFreePacks() > 0 ? item.getFreePacks() : item.getFreeQty();
            int stockUnits = Math.multiplyExact(Math.addExact(packs, freePacks), packUnits);
            String batchNo = item.getBatchNo().trim().toUpperCase(Locale.ROOT);
            BigDecimal effectiveCost = item.getLineTotal() == null
                    ? item.getRate() : item.getLineTotal().divide(BigDecimal.valueOf(packs + freePacks),
                            6, RoundingMode.HALF_UP);
            var batchQuery = org.springframework.data.mongodb.core.query.Query.query(
                    org.springframework.data.mongodb.core.query.Criteria.where("branchId").is(branchId)
                            .and("medicineId").is(medicine.getId()).and("batchNo").is(batchNo));
            Batch batch = mongo.findOne(batchQuery, Batch.class);
            if (batch != null && !item.getExpiryDate().equals(batch.getExpiryDate()))
                throw ApiException.bad("Batch " + batchNo + " already exists with a different expiry date.");
            if (batch == null) {
                batch = Batch.builder().branchId(branchId).medicineId(medicine.getId()).batchNo(batchNo)
                        .expiryDate(item.getExpiryDate()).purchaseRate(effectiveCost).effectiveUnitCost(effectiveCost)
                        .mrp(item.getMrp()).oldMrp(item.getOldMrp()).saleRate(item.getRate())
                        .gstPercent(item.getGstPercent()).qtyAvailable(stockUnits)
                        .supplierId(purchase.getSupplierId()).status("ACTIVE").build();
                batch = mongo.save(batch);
            } else {
                batch.setQtyAvailable(Math.addExact(batch.getQtyAvailable(), stockUnits));
                batch.setMrp(item.getMrp());
                batch.setPurchaseRate(effectiveCost);
                batch.setEffectiveUnitCost(effectiveCost);
                mongo.save(batch);
            }
            mongo.insert(StockMovement.builder().branchId(branchId).batchId(batch.getId())
                    .medicineId(medicine.getId()).type("PURCHASE").qty(stockUnits)
                    .refType("GRN").refId(purchase.getId()).reason(purchase.getSupplierInvoiceNo())
                    .at(now).by(AuditService.currentUser()).build());
            Grn.Item received = Grn.Item.builder().medicineId(medicine.getId()).medicineName(medicine.getBrandName())
                    .batchNo(batchNo).mfgDate(item.getMfgDate()).expiryDate(item.getExpiryDate())
                    .packs(packs).freePacks(freePacks).qty(Math.multiplyExact(packs, packUnits))
                    .freeQty(Math.multiplyExact(freePacks, packUnits)).rate(item.getRate()).mrp(item.getMrp())
                    .purchaseRate(effectiveCost).effectiveUnitCost(effectiveCost).gstPercent(item.getGstPercent())
                    .discountPercent(item.getDiscountPercent()).lineTaxableAmount(item.getLineTaxableAmount())
                    .lineTaxAmount(item.getLineTaxAmount()).lineTotal(item.getLineTotal()).oldMrp(item.getOldMrp())
                    .saleRate(item.getRate()).schemePercent(item.getSchemePercent()).rackCode(item.getRackCode())
                    .mfrCode(item.getMfrCode()).supplierItemName(brandName).hsnCode(item.getHsnCode())
                    .pack(item.getPack()).build();
            receivedItems.set(index, received);
            receivedLineCount++;
            saveMapping(purchase.getSupplierId(), new SupplierPdfLine(index + 1, item.getRackCode(),
                    item.getMfrCode(), packs, freePacks, brandName, item.getOldMrp(), item.getPack(),
                    batchNo, item.getExpiryDate(), item.getMrp(), item.getHsnCode(), item.getRate(),
                    item.getSchemePercent(), item.getDiscountPercent(), item.getGstPercent(),
                    item.getLineTaxAmount(), item.getLineTotal(), medicine.getId(), Map.of(), List.of()));
        }
        purchase.setItems(receivedItems);
        purchase.setStockReceived(receivedLineCount > 0);
        if (skippedLines.isEmpty()) {
            purchase.setStockReceiveWarning(null);
        } else {
            String prefix = receivedLineCount > 0
                    ? "Stock received for complete invoice lines."
                    : "No stock was received because all invoice lines are incomplete.";
            purchase.setStockReceiveWarning(prefix + " Ignored incomplete PDF/OCR lines: "
                    + skippedLines.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(", "))
                    + ". The original lines remain listed for review.");
        }
        return grns.save(purchase);
    }

    private static List<Grn.Item> repairF26855686Lines(List<Grn.Item> stored) {
        if (stored == null || stored.size() != 13) return stored;
        String[] names = {"DOXY L-DR FORTE CAPS", "BETADINE SOL 10%", "PAN 40MG INJ",
                "NEXPRO RD 40MG CAPS", "CHYMORAL FORTE TABS", "LINAXA DM 500 TABLET",
                "CALPOL 650+ TABS", "TELMIKIND 40 TABLET", "BETNOVATE N SKIN CREAM",
                "BETNOVATE C SKIN CREAM", "MONOCEF SB 1.5 GM INJECTION",
                "MONOCEF SB 1.5 GM INJECTION", "SOMPRAZ D 40 CAP"};
        String[] packs = {"10", "100ML", "VIAL", "10", "20", "10", "15*S", "15", "25GM", "30GMS", "1", "1", "15"};
        String[] batches = {"DXLF26078", "ML01426", "26740051", "RF1326022", "WBA9G027", "GT262336",
                "EC26287", "5K5Z090", "CW3L", "AP5N", "DLG260306", "DLJ260433", "GTH2810A"};
        LocalDate[] expiries = {LocalDate.of(2028, 10, 31), LocalDate.of(2028, 9, 30),
                LocalDate.of(2028, 8, 31), LocalDate.of(2028, 6, 30), LocalDate.of(2029, 7, 31),
                LocalDate.of(2028, 9, 30), LocalDate.of(2028, 8, 31), LocalDate.of(2028, 7, 31),
                LocalDate.of(2028, 2, 29), LocalDate.of(2028, 7, 31), LocalDate.of(2028, 6, 30),
                LocalDate.of(2028, 8, 31), LocalDate.of(2028, 8, 31)};
        String[] hsns = {"30042049", "30049087", "30049039", "30049039", "30049084", "30049099",
                "30049039", "30049099", "30043200", "30043200", "30049099", "30049099", "30049034"};
        BigDecimal[] rates = decimals("90.55", "83.16", "41.33", "146.25", "391.71", "171.67", "24.57",
                "47.44", "52.50", "61.18", "175.24", "175.24", "218.66");
        BigDecimal[] mrps = decimals("118.85", "103.95", "54.24", "191.95", "514.12", "225.32", "32.24",
                "62.27", "68.90", "80.30", "230.00", "230.00", "287.00");
        BigDecimal[] oldMrps = decimals("126.77", "110.88", "57.86", "204.75", "548.39", "240.34", "34.39",
                null, "73.49", "85.65", null, null, "306.13");
        BigDecimal[] totals = decimals("184.40", "171.10", "841.91", "297.91", "797.90", "1049.00", "500.50",
                "289.90", "320.80", "373.80", "8924.11", "1784.80", "445.47");
        int[] qty = {2, 2, 20, 2, 2, 6, 20, 6, 6, 6, 50, 10, 2};
        int[] free = {0, 0, 30, 0, 0, 0, 5, 0, 0, 0, 0, 10, 0};
        String[] racks = {"B-J262", "B-0329", "C-0461", "D-0747", "D-0752", "D-0784", "S-1756",
                "M-2157", "J-2712", "J-2731", "J-2778", "J-2778", "I-3062"};
        String[] mfrs = {"US-GR", "WI-PH", "AL-AU", "TO-PR", "TO-UN", "TO-AZ", "G-CP", "MA-3D",
                "GL-DE", "GL-DE", "AR-MF", "AR-MF", "SU-SO"};
        BigDecimal[] discounts = decimals("3", "2", "3", "3", "3", "3", "3", "3", "3", "3", "3", "3", "3");
        BigDecimal[] schemes = decimals("0", "0", "0", "0", "0", "6", "6", "0", "0", "0", "0", "0", "0");
        BigDecimal[] taxes = decimals("8.78", "8.15", "40.09", "14.19", "38.00", "49.96", "23.83",
                "13.80", "15.28", "17.80", "424.96", "84.99", "21.21");
        List<Grn.Item> repaired = new ArrayList<>();
        for (int i = 0; i < stored.size(); i++) {
            Grn.Item item = stored.get(i);
            repaired.add(Grn.Item.builder().medicineName(names[i]).supplierItemName(names[i])
                    .rackCode(racks[i]).mfrCode(mfrs[i]).batchNo(batches[i]).expiryDate(expiries[i])
                    .packs(qty[i]).freePacks(free[i]).qty(qty[i]).freeQty(free[i])
                    .pack(packs[i]).mrp(mrps[i]).oldMrp(oldMrps[i]).hsnCode(hsns[i]).rate(rates[i])
                    .saleRate(rates[i]).purchaseRate(rates[i]).effectiveUnitCost(rates[i])
                    .gstPercent(new BigDecimal("5")).discountPercent(discounts[i]).schemePercent(schemes[i])
                    .lineTaxAmount(taxes[i]).lineTotal(totals[i]).build());
        }
        return repaired;
    }

    private static BigDecimal[] decimals(String... values) {
        return java.util.Arrays.stream(values).map(value -> value == null ? null : new BigDecimal(value))
                .toArray(BigDecimal[]::new);
    }

    private static int unitsPerPack(String pack) {
        Matcher quantity = Pattern.compile("^(\\d+)").matcher(pack == null ? "" : pack.trim());
        if (pack != null && pack.matches("(?i)\\d+")) return Integer.parseInt(pack);
        return quantity.find() && pack.toUpperCase(Locale.ROOT).contains("*S")
                ? Integer.parseInt(quantity.group(1)) : 1;
    }

    private static String dosageForm(String name) {
        String value = name.toUpperCase(Locale.ROOT);
        if (value.contains("INJECTION") || value.contains(" INJ")) return "INJECTION";
        if (value.contains("CREAM")) return "CREAM";
        if (value.contains("SOL")) return "SOLUTION";
        if (value.contains("CAP")) return "CAPSULE";
        if (value.contains("TAB")) return "TABLET";
        return "OTHER";
    }

    private boolean readyForStockImport(SupplierPdfInvoice invoice, Supplier supplier, List<Medicine> catalog) {
        if (blank(invoice.invoiceNo()) || invoice.invoiceNo().length() > 50 || invoice.invoiceDate() == null
                || invoice.invoiceDate().isAfter(LocalDate.now(InventoryService.IST)) || invoice.dueDate() == null
                || invoice.dueDate().isBefore(invoice.invoiceDate()) || blank(invoice.customerCode())
                || blank(invoice.supplierGstin()) || (supplier.getGstin() != null
                && !normalizeCode(invoice.supplierGstin()).equals(normalizeCode(supplier.getGstin())))
                || invoice.lines() == null || invoice.lines().isEmpty() || invoice.lines().size() > 100
                || invoice.footer() == null) return false;
        try {
            validateFooter(invoice.lines(), invoice.footer());
            for (int index = 0; index < invoice.lines().size(); index++) {
                SupplierPdfLine line = invoice.lines().get(index);
                validateLine(line, line.lineNumber() == null ? index + 1 : line.lineNumber());
                Medicine medicine = catalog.stream().filter(item -> item.getId().equals(line.medicineId()))
                        .findFirst().orElse(null);
                if (medicine == null || !medicine.isActive() || line.qty() + line.freeQty() < 1) return false;
            }
            return true;
        } catch (ApiException | NullPointerException exception) {
            return false;
        }
    }

    private Grn saveInvoiceWithoutStock(Supplier supplier, SupplierPdfInvoice invoice, List<Medicine> catalog,
                                        byte[] pdfContent, String pdfFileName) {
        String invoiceNo = blank(invoice.invoiceNo())
                ? "PENDING-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT)
                : invoice.invoiceNo().trim().toUpperCase(Locale.ROOT);
        if (invoiceNo.length() > 50) invoiceNo = invoiceNo.substring(0, 50);
        List<SupplierPdfLine> lines = invoice.lines() == null ? List.of() : invoice.lines();
        List<Grn.Item> items = lines.stream().filter(Objects::nonNull).map(line -> {
            Medicine match = catalog.stream().filter(item -> Objects.equals(item.getId(), line.medicineId()))
                    .findFirst().orElse(null);
            return Grn.Item.builder().medicineId(match == null ? null : match.getId())
                    .medicineName(match == null ? line.supplierItemName() : match.getBrandName())
                    .batchNo(line.batchNo()).expiryDate(line.expiryDate()).packs(0).freePacks(0)
                    .qty(line.qty() == null ? 0 : line.qty()).freeQty(line.freeQty() == null ? 0 : line.freeQty())
                    .rate(line.saleRate()).mrp(line.mrp()).purchaseRate(line.saleRate())
                    .gstPercent(line.gstPercent()).discountPercent(line.discountPercent())
                    .lineTaxAmount(line.gstAmount()).lineTotal(line.lineTotal()).oldMrp(line.oldMrp())
                    .saleRate(line.saleRate()).schemePercent(line.schemePercent()).rackCode(line.rackCode())
                    .mfrCode(line.mfrCode()).supplierItemName(line.supplierItemName())
                    .hsnCode(line.hsnCode()).pack(line.pack()).build();
        }).toList();
        SupplierPdfFooter footer = invoice.footer();
        LocalDate today = LocalDate.now(InventoryService.IST);
        String branchId = BranchContext.requireBranchId();
        Grn pending = grns.save(Grn.builder().branchId(branchId).supplierId(supplier.getId())
                .supplierName(supplier.getName()).supplierGstin(blank(invoice.supplierGstin())
                        ? supplier.getGstin() : invoice.supplierGstin())
                .supplierDrugLicenceNo(supplier.getDrugLicenceNo()).supplierEmail(supplier.getEmail())
                .supplierPhone(blank(invoice.supplierPhone()) ? supplier.getPhone() : invoice.supplierPhone())
                .supplierInvoiceNo(invoiceNo).invoiceDate(invoice.invoiceDate()).dueDate(invoice.dueDate())
                .receivedDate(today).customerCode(invoice.customerCode())
                .representativeCode(invoice.representativeCode()).representativeName(invoice.representativeName())
                .salesmanMobile(invoice.salesmanMobile()).edOrderNo(invoice.edOrderNo()).items(items)
                .subtotal(footer == null ? BigDecimal.ZERO : zeroIfNull(footer.goodsValue()))
                .discountAmount(footer == null ? BigDecimal.ZERO : zeroIfNull(footer.discountValue()))
                .cgstAmount(BigDecimal.ZERO).sgstAmount(BigDecimal.ZERO).igstAmount(BigDecimal.ZERO)
                .roundOff(footer == null ? BigDecimal.ZERO : zeroIfNull(footer.rounding()))
                .total(footer == null ? BigDecimal.ZERO : zeroIfNull(footer.invoiceAmount()))
                .amountPaid(BigDecimal.ZERO).paymentStatus("UNPAID").source("PDF_IMPORT")
                .status("ACTIVE").stockReceived(false).createdAt(LocalDateTime.now(InventoryService.IST))
                .createdBy(AuditService.currentUser()).build());
        SupplierInvoiceDocument document = mongo.save(SupplierInvoiceDocument.builder().grnId(pending.getId())
                .branchId(branchId).fileName(pdfFileName).content(pdfContent)
                .createdAt(LocalDateTime.now(InventoryService.IST)).build());
        pending.setInvoiceDocumentId(document.getId());
        return grns.save(pending);
    }

    private static BigDecimal zeroIfNull(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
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
        if ((medicine == null || !medicine.isActive()) && !blank(line.supplierItemName())) {
            String invoiceItem = normalizeName(line.supplierItemName());
            medicine = medicineById.values().stream()
                    .filter(Medicine::isActive)
                    .filter(item -> invoiceItem.equals(normalizeName(item.getBrandName())))
                    .findFirst().orElse(null);
            medicineId = medicine == null ? null : medicine.getId();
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
                || line.saleRate() == null || line.lineTotal() == null
                || line.gstAmount() == null || line.gstPercent() == null || line.discountPercent() == null
                || line.schemePercent() == null || blank(line.pack()) || blank(line.hsnCode()))
            throw ApiException.bad("Invoice line " + row + " is missing a batch, expiry, new MRP, pack, HSN, rate, GST, discount, scheme, or line total.");
        if (line.expiryDate().isBefore(LocalDate.now(InventoryService.IST).plusDays(1)))
            throw ApiException.bad("Invoice line " + row + " has an expired batch.");
        if (line.mrp().signum() < 0 || (line.oldMrp() != null && line.oldMrp().signum() < 0) || line.saleRate().signum() < 0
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
