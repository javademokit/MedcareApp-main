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
import com.pharmacy.web.Dto.SupplierPdfImportRequest;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import com.pharmacy.web.Dto.SupplierPdfPreview;
import jakarta.annotation.PostConstruct;
import org.bson.Document;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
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
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.CompoundIndexDefinition;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class SupplierPdfImportService {
    private static final long MAX_PDF_BYTES = 15L * 1024 * 1024;
    private final LocalBillReader billReader;
    private final SupplierRepository suppliers;
    private final MedicineRepository medicines;
    private final SupplierItemMapRepository itemMaps;
    private final GrnRepository grns;
    private final MongoTemplate mongo;
    @org.springframework.beans.factory.annotation.Value("${pharmacy.state-code:29}") private String pharmacyStateCode = "29";
    @org.springframework.beans.factory.annotation.Autowired(required = false) private AuditLockService locks;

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
            throw ApiException.bad("Select a supplier from the supplier list before uploading the invoice.");
        Supplier supplier = supplier(supplierId);
        SupplierPdfInvoice invoice = withCatalogue(billReader.extract(file), medicines.findAll());
        SupplierCheck.Printed printed = billReader.printedSupplier(file);
        SupplierCheck.Mismatch mismatch = printed == null ? null : SupplierCheck.check(printed, supplier, suppliers.findAll());
        return new SupplierPdfPreview(supplier.getId(), supplier.getName(), invoice, false,
                mismatch == null ? null : mismatch.warning(), mismatch == null ? null : mismatch.suggestedSupplierId());
    }

    public SupplierPdfPreview reviewDraft(String supplierId, SupplierPdfInvoice invoice) {
        if (blank(supplierId))
            throw ApiException.bad("Select a supplier from the supplier list before saving this draft.");
        if (invoice == null)
            throw ApiException.bad("Invoice values are required to save this draft.");
        Supplier supplier = supplier(supplierId);
        boolean duplicate = !blank(invoice.invoiceNo())
                && isDuplicate(supplier, supplier.getGstin(), invoice.invoiceNo().trim());
        return new SupplierPdfPreview(supplier.getId(), supplier.getName(), invoice, duplicate);
    }

    @Transactional
    public Grn importReviewed(SupplierPdfImportRequest request, MultipartFile originalPdf) {
        return importReviewed(request, originalPdf, false);
    }

    /** Saves the bill; with addStock its medicines are available in the catalogue and POS straight away. */
    @Transactional
    public Grn importReviewed(SupplierPdfImportRequest request, MultipartFile originalPdf, boolean addStock) {
        if (request == null || blank(request.supplierId()))
            throw ApiException.bad("Select a supplier from the supplier list before importing the PDF.");
        SupplierPdfInvoice invoice = request.invoice();
        if (invoice == null)
            throw ApiException.bad("Invoice details could not be read. Upload the PDF again.");
        byte[] pdfContent = originalPdfContent(originalPdf);
        return importReviewedStored(request, pdfContent, originalPdfName(originalPdf, invoice.invoiceNo()), addStock);
    }

    @Transactional
    public Grn importReviewedStored(SupplierPdfImportRequest request, byte[] pdfContent, String pdfFileName) {
        return importReviewedStored(request, pdfContent, pdfFileName, false);
    }

    @Transactional
    public Grn importReviewedStored(SupplierPdfImportRequest request, byte[] pdfContent, String pdfFileName, boolean addStock) {
        if (request == null || blank(request.supplierId()))
            throw ApiException.bad("Select a supplier from the supplier list before importing the PDF.");
        SupplierPdfInvoice invoice = request.invoice();
        if (invoice == null)
            throw ApiException.bad("Invoice details could not be read. Upload the PDF again.");
        validateStoredPdf(pdfContent, pdfFileName);
        Supplier supplier = supplier(request.supplierId());
        String detectedInvoiceNo = blank(invoice.invoiceNo()) ? null : invoice.invoiceNo().trim().toUpperCase(Locale.ROOT);
        if (detectedInvoiceNo != null && isDuplicate(supplier, supplier.getGstin(), detectedInvoiceNo))
            throw ApiException.conflict("This supplier invoice number has already been imported.");
        List<Medicine> catalog = medicines.findAll();
        if (!addStock) return saveInvoiceWithoutStock(supplier, invoice, catalog, pdfContent, pdfFileName);
        // everything is checked before the first write, because a local MongoDB has no transactions
        List<String> problems = stockProblems(invoice, catalog);
        if (!problems.isEmpty())
            throw ApiException.bad("Stock was not added and the bill was not saved. " + String.join(" ", problems));
        return receiveStock(saveInvoiceWithoutStock(supplier, invoice, catalog, pdfContent, pdfFileName).getId());
    }

    /** A bill typed in by hand: the same details, checks and stock as an imported one, without a file. */
    @Transactional
    public Grn saveManual(SupplierPdfImportRequest request) {
        if (request == null || blank(request.supplierId())) throw ApiException.bad("Select a supplier.");
        SupplierPdfInvoice invoice = request.invoice();
        if (invoice == null) throw ApiException.bad("Enter the bill details.");
        Supplier supplier = supplier(request.supplierId());
        if (blank(invoice.invoiceNo())) throw ApiException.bad("Invoice number is missing.");
        if (invoice.invoiceNo().trim().length() > 50) throw ApiException.bad("Invoice number must be 50 characters or fewer.");
        if (invoice.invoiceDate() == null) throw ApiException.bad("Invoice date is missing.");
        if (invoice.invoiceDate().isAfter(LocalDate.now(InventoryService.IST))) throw ApiException.bad("Invoice date cannot be in the future.");
        if (invoice.grandTotal() == null || invoice.grandTotal().signum() <= 0) throw ApiException.bad("Grand Total must be more than 0.");
        if (locks != null) locks.assertUnlocked(invoice.invoiceDate());
        if (isDuplicate(supplier, supplier.getGstin(), invoice.invoiceNo().trim().toUpperCase(Locale.ROOT)))
            throw ApiException.conflict("This supplier invoice number has already been entered.");
        List<Medicine> catalog = medicines.findAll();
        // everything is checked before the first write, because a local MongoDB has no transactions
        List<String> problems = new ArrayList<>(stockProblems(invoice, catalog));
        if (problems.isEmpty())
            for (int i = 0; i < invoice.lines().size(); i++) {
                SupplierPdfLine line = invoice.lines().get(i);
                if (line.totalAmount() == null || line.totalAmount().signum() < 0)
                    problems.add("Row " + (i + 1) + " (" + line.itemName().trim() + "): check Total Amount.");
            }
        if (!problems.isEmpty()) throw ApiException.bad("The bill was not saved. " + String.join(" ", problems));
        return receiveStock(saveInvoiceWithoutStock(supplier, invoice, catalog, null, null).getId());
    }

    @Transactional
    public Grn receiveStock(String purchaseId) {
        String branchId = BranchContext.requireBranchId();
        Grn purchase = grns.findById(purchaseId).filter(item -> branchId.equals(item.getBranchId()))
                .orElseThrow(() -> ApiException.notFound("Purchase not found."));
        if (!Boolean.FALSE.equals(purchase.getStockReceived())) return purchase;

        List<Grn.Item> sourceItems = purchase.getItems();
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
            if (brandName == null || blank(item.getBatchNo())
                    || (item.getExpiryDate() != null && !item.getExpiryDate().isAfter(today)) || item.getRate() == null
                    || item.getMrp() == null
                    || (item.getQty() < 1 && item.getPacks() < 1
                    && item.getFreeQty() < 1 && item.getFreePacks() < 1)
                    || (item.getUnitsPerPack() == null && blank(item.getPack()))) {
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
                        .unitsPerPack(item.getUnitsPerPack() == null ? unitsPerPack(item.getPack()) : item.getUnitsPerPack()).hsnCode(item.getHsnCode())
                        .gstPercent(item.getGstPercent() == null ? BigDecimal.ZERO : item.getGstPercent())
                        .schedule("OTC").storage("ROOM").reorderLevel(0).active(true).build());
                catalog.add(medicine);
            }

            int packUnits = medicine.getUnitsPerPack();
            int packs = item.getPacks() > 0 ? item.getPacks() : item.getQty();
            int freePacks = item.getFreePacks() > 0 ? item.getFreePacks() : item.getFreeQty();
            int stockUnits = Math.multiplyExact(Math.addExact(packs, freePacks), packUnits);
            String batchNo = item.getBatchNo().trim().toUpperCase(Locale.ROOT);
            // per loose unit, like manual stock entry; reports multiply it by loose stock
            BigDecimal effectiveCost = item.getRate().divide(BigDecimal.valueOf(packUnits), 4, RoundingMode.HALF_UP);
            BigDecimal gstPercent = item.getGstPercent() == null ? medicine.getGstPercent() : item.getGstPercent();
            Batch batch = mongo.findOne(batchQuery(branchId, medicine.getId(), batchNo), Batch.class);
            // an expiry that is not printed on the bill stays empty until it is added in the saved bill; such stock cannot be sold
            java.time.LocalDate expiry = item.getExpiryDate() == null && batch != null ? batch.getExpiryDate() : item.getExpiryDate();
            if (batch != null && batch.getExpiryDate() != null && !batch.getExpiryDate().equals(expiry))
                throw ApiException.bad("Batch " + batchNo + " already exists with a different expiry date.");
            if (batch == null) {
                batch = Batch.builder().branchId(branchId).medicineId(medicine.getId()).batchNo(batchNo)
                        .expiryDate(expiry).purchaseRate(effectiveCost).effectiveUnitCost(effectiveCost)
                        .mrp(item.getMrp()).oldMrp(item.getOldMrp()).saleRate(item.getRate())
                        .gstPercent(gstPercent).qtyAvailable(stockUnits)
                        .supplierId(purchase.getSupplierId()).status("ACTIVE").build();
                batch = mongo.save(batch);
            } else {
                batch.setQtyAvailable(Math.addExact(batch.getQtyAvailable(), stockUnits));
                batch.setExpiryDate(expiry);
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
                    .batchNo(batchNo).mfgDate(item.getMfgDate()).expiryDate(expiry)
                    .packs(packs).freePacks(freePacks).qty(Math.multiplyExact(packs, packUnits))
                    .freeQty(Math.multiplyExact(freePacks, packUnits)).rate(item.getRate()).mrp(item.getMrp())
                    .purchaseRate(effectiveCost).effectiveUnitCost(effectiveCost).gstPercent(gstPercent)
                    .discountPercent(item.getDiscountPercent()).lineTaxableAmount(item.getLineTaxableAmount())
                    .lineTaxAmount(item.getLineTaxAmount()).lineTotal(item.getLineTotal()).oldMrp(item.getOldMrp())
                    .saleRate(item.getRate()).schemePercent(item.getSchemePercent()).rackCode(item.getRackCode())
                    .mfrCode(item.getMfrCode()).supplierItemName(brandName).hsnCode(item.getHsnCode())
                    .pack(item.getPack()).unitsPerPack(packUnits).build();
            receivedItems.set(index, received);
            receivedLineCount++;
            saveMapping(purchase.getSupplierId(), brandName, medicine.getId());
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

    /** Known medicines: the catalogue decides the pack size, and fills in a GST rate the bill did not show. */
    static SupplierPdfInvoice withCatalogue(SupplierPdfInvoice invoice, List<Medicine> catalog) {
        if (invoice == null || invoice.lines() == null || catalog.isEmpty()) return invoice;
        List<String> warnings = new ArrayList<>(invoice.ocrWarnings() == null ? List.of() : invoice.ocrWarnings());
        List<SupplierPdfLine> lines = new ArrayList<>();
        int row = 0;
        for (SupplierPdfLine line : invoice.lines()) {
            row++;
            Medicine known = known(line.itemName(), catalog);
            if (known == null) { lines.add(line); continue; }
            if (line.unitsPerPack() != null && line.unitsPerPack() != known.getUnitsPerPack())
                warnings.add(0, "Row " + row + " (" + line.itemName() + "): the bill shows pack " + line.pack()
                        + ", but the medicine catalogue has " + known.getUnitsPerPack() + " units per pack. The catalogue value is filled in. "
                        + "If the bill is right, correct the medicine first.");
            lines.add(new SupplierPdfLine(line.itemName(), line.qty(), line.batchNo(), line.expiryDate(), line.mrp(), line.rate(),
                    line.hsnCode() == null ? known.getHsnCode() : line.hsnCode(), line.totalAmount(), line.freeQty(),
                    known.getUnitsPerPack(), line.gstPercent() == null ? known.getGstPercent() : line.gstPercent(), line.pack()));
        }
        return new SupplierPdfInvoice(invoice.invoiceNo(), invoice.invoiceDate(), List.copyOf(lines), List.copyOf(warnings),
                invoice.reviewConfirmed(), invoice.aiAssisted(), invoice.grandTotal());
    }

    private static Medicine known(String itemName, List<Medicine> catalog) {
        String name = normalizeName(itemName);
        return name.isBlank() ? null : catalog.stream().filter(Medicine::isActive)
                .filter(medicine -> name.equals(normalizeName(medicine.getBrandName()))).findFirst().orElse(null);
    }

    /** Everything that would put wrong stock into the catalogue, in words the user can act on. */
    private List<String> stockProblems(SupplierPdfInvoice invoice, List<Medicine> catalog) {
        List<String> problems = new ArrayList<>();
        LocalDate today = LocalDate.now(InventoryService.IST);
        Map<String, LocalDate> expiries = new java.util.HashMap<>();
        Map<String, Integer> newPacks = new java.util.HashMap<>();
        int row = 0;
        if (invoice.lines() == null || invoice.lines().isEmpty()) problems.add("The bill has no medicine lines.");
        else for (SupplierPdfLine line : invoice.lines()) {
            row++;
            List<String> missing = new ArrayList<>();
            if (line == null) { problems.add("Row " + row + " is empty."); continue; }
            if (blank(line.itemName())) missing.add("item name");
            if (blank(line.batchNo())) missing.add("batch");
            if (line.mrp() == null || line.mrp().signum() <= 0) missing.add("MRP");
            if (line.rate() == null || line.rate().signum() < 0) missing.add("S.Rate");
            if (line.unitsPerPack() == null || line.unitsPerPack() < 1 || line.unitsPerPack() > 1000) missing.add("units per pack");
            if (line.gstPercent() == null || LocalBillReader.gstRate(line.gstPercent().toPlainString()) == null) missing.add("GST %");
            int qty = line.qty() == null ? 0 : line.qty(), free = line.freeQty() == null ? 0 : line.freeQty();
            if (qty < 0 || free < 0 || qty + free < 1 || qty > 100_000 || free > 100_000) missing.add("Qty");
            String label = "Row " + row + " (" + (blank(line.itemName()) ? "no name" : line.itemName().trim()) + ")";
            if (!missing.isEmpty()) { problems.add(label + ": check " + String.join(", ", missing) + "."); continue; }
            if (line.expiryDate() != null && !line.expiryDate().isAfter(today)) problems.add(label + ": the batch is already expired.");
            Medicine known = known(line.itemName(), catalog);
            String name = normalizeName(line.itemName());
            int packUnits = known == null ? newPacks.computeIfAbsent(name, key -> line.unitsPerPack()) : known.getUnitsPerPack();
            if (packUnits != line.unitsPerPack())
                problems.add(label + ": units per pack is " + line.unitsPerPack() + ", but "
                        + (known == null ? "another row of this bill has " : "the medicine catalogue has ") + packUnits + ".");
            String batchNo = line.batchNo().trim().toUpperCase(Locale.ROOT);
            LocalDate other = expiries.putIfAbsent(name + "|" + batchNo, line.expiryDate());
            if (other == null && known != null) {
                Batch stored = mongo.findOne(batchQuery(BranchContext.requireBranchId(), known.getId(), batchNo), Batch.class);
                if (stored != null) other = stored.getExpiryDate();
            }
            if (other != null && line.expiryDate() != null && !other.equals(line.expiryDate()))
                problems.add(label + ": batch " + batchNo + " already exists with expiry " + other + ".");
        }
        return problems;
    }

    private static org.springframework.data.mongodb.core.query.Query batchQuery(String branchId, String medicineId, String batchNo) {
        return org.springframework.data.mongodb.core.query.Query.query(
                org.springframework.data.mongodb.core.query.Criteria.where("branchId").is(branchId)
                        .and("medicineId").is(medicineId).and("batchNo").is(batchNo));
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

    private Grn saveInvoiceWithoutStock(Supplier supplier, SupplierPdfInvoice invoice, List<Medicine> catalog,
                                        byte[] pdfContent, String pdfFileName) {
        String invoiceNo = blank(invoice.invoiceNo())
                ? "PENDING-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT)
                : invoice.invoiceNo().trim().toUpperCase(Locale.ROOT);
        if (invoiceNo.length() > 50) invoiceNo = invoiceNo.substring(0, 50);
        List<SupplierPdfLine> lines = invoice.lines() == null ? List.of() : invoice.lines();
        List<Grn.Item> items = lines.stream().filter(Objects::nonNull).map(line -> {
            String normalizedName = normalizeName(line.itemName());
            Medicine match = normalizedName.isBlank() ? null : catalog.stream().filter(Medicine::isActive)
                    .filter(item -> normalizedName.equals(normalizeName(item.getBrandName())))
                    .findFirst().orElse(null);
            return Grn.Item.builder().medicineId(match == null ? null : match.getId())
                    .medicineName(match == null ? line.itemName() : match.getBrandName())
                    .batchNo(line.batchNo()).expiryDate(line.expiryDate())
                    .qty(line.qty() == null ? 0 : line.qty()).rate(line.rate()).mrp(line.mrp())
                    .purchaseRate(line.rate()).lineTotal(line.totalAmount()).saleRate(line.rate())
                    .supplierItemName(line.itemName()).hsnCode(line.hsnCode())
                    .freeQty(line.freeQty() == null ? 0 : line.freeQty()).gstPercent(line.gstPercent())
                    .pack(blank(line.pack()) ? null : line.pack().trim()).unitsPerPack(line.unitsPerPack()).build();
        }).toList();
        BigDecimal lineAmounts = sumAmounts(lines);
        BigDecimal grandTotal = invoice.grandTotal();
        if (grandTotal != null && grandTotal.signum() <= 0)
            throw ApiException.bad("Grand Total must be more than 0.");
        LocalDate today = LocalDate.now(InventoryService.IST);
        String branchId = BranchContext.requireBranchId();
        VoidedBills.releaseNumber(grns, branchId, supplier.getId(), invoiceNo);
        boolean manual = pdfContent == null;
        Grn bill = Grn.builder().branchId(branchId).supplierId(supplier.getId())
                .supplierName(supplier.getName()).supplierGstin(supplier.getGstin())
                .supplierDrugLicenceNo(supplier.getDrugLicenceNo()).supplierEmail(supplier.getEmail())
                .supplierPhone(supplier.getPhone()).supplierInvoiceNo(invoiceNo)
                .invoiceDate(invoice.invoiceDate()).receivedDate(today).items(items)
                .subtotal(lineAmounts).total(grandTotal == null ? lineAmounts : grandTotal)
                .amountPaid(BigDecimal.ZERO).paymentStatus("UNPAID").source(manual ? "MANUAL" : "PDF_IMPORT")
                .status("ACTIVE").stockReceived(false).createdAt(LocalDateTime.now(InventoryService.IST))
                .stockReceiveWarning("Stock was not received. Review the extracted line fields before using the explicit stock-receive workflow.")
                .createdBy(AuditService.currentUser()).build();
        if (manual) InvoiceGst.apply(bill, pharmacyStateCode);
        Grn pending = grns.save(bill);
        if (manual) return pending;
        SupplierInvoiceDocument document = mongo.save(SupplierInvoiceDocument.builder().grnId(pending.getId())
                .branchId(branchId).fileName(pdfFileName).content(pdfContent)
                .createdAt(LocalDateTime.now(InventoryService.IST)).build());
        pending.setInvoiceDocumentId(document.getId());
        return grns.save(pending);
    }

    private static BigDecimal sumAmounts(List<SupplierPdfLine> lines) {
        if (lines.isEmpty() || lines.stream().anyMatch(line -> line == null || line.totalAmount() == null))
            return null;
        return lines.stream().map(SupplierPdfLine::totalAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static byte[] originalPdfContent(MultipartFile file) {
        if (file == null || file.isEmpty())
            throw ApiException.bad("Attach the original supplier invoice PDF before importing.");
        if (file.getSize() > MAX_PDF_BYTES)
            throw ApiException.bad("File must be 15 MB or smaller.");
        String name = file.getOriginalFilename();
        if (!LocalBillReader.isPdf(name) && !LocalBillReader.isImage(name))
            throw ApiException.bad(LocalBillReader.FILE_TYPES);
        try {
            if (LocalBillReader.isImage(name)) return photoAsPdf(file.getBytes(), name);
            byte[] content = file.getBytes();
            if (content.length < 5 || content[0] != '%' || content[1] != 'P'
                    || content[2] != 'D' || content[3] != 'F' || content[4] != '-')
                throw ApiException.bad("The attached invoice is not a valid PDF file.");
            return content;
        } catch (IOException exception) {
            throw ApiException.bad("Could not read the original invoice file.");
        }
    }

    /** A photographed invoice is kept as a one-page PDF, so drafts, purchases and downloads all work the same way. */
    private static byte[] photoAsPdf(byte[] photo, String name) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(photo));
        if (image == null)
            throw ApiException.bad("This image could not be read. " + LocalBillReader.FILE_TYPES);
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            BufferedImage rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = rgb.createGraphics();
            graphics.drawImage(image, 0, 0, Color.WHITE, null);
            graphics.dispose();
            float fit = Math.min(1f, 842f / Math.max(image.getWidth(), image.getHeight()));
            PDPage page = new PDPage(new PDRectangle(image.getWidth() * fit, image.getHeight() * fit));
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.drawImage(JPEGFactory.createFromImage(document, rgb, 0.9f), 0, 0,
                        page.getMediaBox().getWidth(), page.getMediaBox().getHeight());
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    private static void validateStoredPdf(byte[] content, String fileName) {
        if (content == null || content.length < 5)
            throw ApiException.bad("Attach the original supplier invoice PDF before importing.");
        if (content.length > MAX_PDF_BYTES)
            throw ApiException.bad("File must be 15 MB or smaller.");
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
        if (LocalBillReader.isImage(baseName)) baseName = baseName.substring(0, baseName.lastIndexOf('.')) + ".pdf";
        String fallback = blank(invoiceNo) ? "supplier-invoice" : invoiceNo;
        return baseName.isBlank() ? "invoice-" + fallback.replaceAll("[^A-Za-z0-9._-]", "_") + ".pdf"
                : baseName;
    }

    private void saveMapping(String supplierId, String itemName, String medicineId) {
        String normalizedName = normalizeName(itemName);
        if (normalizedName.isBlank()) return;
        SupplierItemMap map = itemMaps.findBySupplierIdAndNormalizedSupplierItemName(supplierId, normalizedName)
                .orElseGet(SupplierItemMap::new);
        map.setSupplierId(supplierId);
        map.setSupplierItemName(itemName.trim());
        map.setNormalizedSupplierItemName(normalizedName);
        map.setMedicineId(medicineId);
        itemMaps.save(map);
    }

    private Supplier supplier(String supplierId) {
        Supplier supplier = suppliers.findById(supplierId)
                .filter(record -> !Boolean.FALSE.equals(record.getActive()))
                .orElseThrow(() -> ApiException.notFound("Active supplier not found."));
        return supplier;
    }

    private boolean isDuplicate(Supplier supplier, String supplierGstin, String invoiceNo) {
        if (!exists(supplier, supplierGstin, invoiceNo)) return false;
        // a voided bill may be imported again, as in manual stock entry
        return grns.findAll().stream().filter(grn -> !"VOIDED".equals(grn.getStatus()))
                .filter(grn -> grn.getSupplierInvoiceNo() != null && grn.getSupplierInvoiceNo().trim().equalsIgnoreCase(invoiceNo))
                .anyMatch(grn -> supplier != null && supplier.getId().equals(grn.getSupplierId())
                        || !blank(supplierGstin) && normalizeCode(supplierGstin).equals(normalizeCode(grn.getSupplierGstin())));
    }

    private boolean exists(Supplier supplier, String supplierGstin, String invoiceNo) {
        return (supplier != null
                && grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase(supplier.getId(), invoiceNo))
                || (!blank(supplierGstin)
                && grns.existsBySupplierGstinAndSupplierInvoiceNoIgnoreCase(
                        normalizeCode(supplierGstin), invoiceNo));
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
