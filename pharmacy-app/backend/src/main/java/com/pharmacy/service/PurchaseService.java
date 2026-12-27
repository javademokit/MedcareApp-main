package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.*;
import com.pharmacy.repo.Repos.*;
import com.pharmacy.web.Dto.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.bson.types.Decimal128;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PurchaseService {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    private static final Set<String> PAYMENT_MODES = Set.of("CASH", "UPI", "BANK_TRANSFER", "CHEQUE", "OTHER");
    private final SupplierRepository suppliers;
    private final MedicineRepository medicines;
    private final BatchRepository batches;
    private final GrnRepository grns;
    private final SupplierPaymentRepository payments;
    private final MongoTemplate mongo;
    private final AuditService audit;
    @Value("${pharmacy.state-code:29}") private String pharmacyStateCode;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private AuditLockService locks;
    private void assertPeriodOpen(java.time.LocalDate date) { if (locks != null) locks.assertUnlocked(date); }

    @Transactional
    public Grn createGrn(GrnRequest request) {
        return createGrn(request, "MANUAL");
    }

    @Transactional
    public Grn createGrn(GrnRequest request, String source) {
        return createGrn(request, source, null, null, null);
    }

    @Transactional
    public Grn createAvenuesGrn(
            GrnRequest request, SupplierPdfFooter footer, String customerCode, String supplierGstin) {
        return createGrn(request, "PDF_IMPORT", footer, customerCode, supplierGstin);
    }

    @Transactional
    public Grn createAvenuesGrn(
            GrnRequest request, SupplierPdfFooter footer, String customerCode, String supplierGstin,
            String representativeCode, String representativeName, String salesmanMobile, String edOrderNo) {
        return createGrn(request, "PDF_IMPORT", footer, customerCode, supplierGstin,
                representativeCode, representativeName, salesmanMobile, edOrderNo);
    }

    private Grn createGrn(
            GrnRequest request, String source, SupplierPdfFooter invoiceFooter, String customerCode,
            String invoiceSupplierGstin) {
        return createGrn(request, source, invoiceFooter, customerCode, invoiceSupplierGstin,
                null, null, null, null);
    }

    private Grn createGrn(
            GrnRequest request, String source, SupplierPdfFooter invoiceFooter, String customerCode,
            String invoiceSupplierGstin, String representativeCode, String representativeName,
            String salesmanMobile, String edOrderNo) {
        assertPeriodOpen(request.invoiceDate());
        String branchId = BranchContext.requireBranchId();
        Supplier supplier = suppliers.findById(request.supplierId())
                .orElseThrow(() -> ApiException.notFound("Supplier not found"));
        if (Boolean.FALSE.equals(supplier.getActive())) throw ApiException.bad("This supplier is inactive.");
        String supplierGstin = invoiceSupplierGstin == null ? supplier.getGstin() : invoiceSupplierGstin;
        LocalDate today = LocalDate.now(InventoryService.IST);
        if (request.invoiceDate() == null) throw ApiException.bad("Invoice date is required.");
        if (request.invoiceDate().isAfter(today)) throw ApiException.bad("Invoice date cannot be in the future.");
        if (request.dueDate() != null && request.dueDate().isBefore(request.invoiceDate()))
            throw ApiException.bad("Due date cannot be before the invoice date.");
        String invoiceNo = request.supplierInvoiceNo().trim();
        if (invoiceNo.length() > 50) throw ApiException.bad("Supplier invoice number must be 50 characters or fewer.");
        if (invoiceExists(supplier.getId(), invoiceNo, null))
            throw ApiException.conflict("This supplier invoice number is already entered");

        BigDecimal subtotal = ZERO;
        BigDecimal discountAmount = ZERO;
        BigDecimal cgst = ZERO;
        BigDecimal sgst = ZERO;
        BigDecimal igst = ZERO;
        List<PreparedItem> prepared = new ArrayList<>();
        List<Grn.Item> grnItems = new ArrayList<>();
        Set<String> batchKeys = new HashSet<>();

        for (GrnItemReq item : request.items()) {
            Medicine medicine = medicines.findById(item.medicineId())
                    .orElseThrow(() -> ApiException.notFound("Medicine not found: " + item.medicineId()));
            if (!medicine.isActive()) throw ApiException.bad(medicine.getBrandName() + " is inactive.");
            if (item.expiryDate() == null || !item.expiryDate().isAfter(today))
                throw ApiException.bad(medicine.getBrandName() + " batch " + item.batchNo() + " is already expired");
            if (item.mfgDate() != null && item.mfgDate().isAfter(item.expiryDate()))
                throw ApiException.bad("Manufacturing date must not be after expiry date.");
            boolean unitQuantities = item.qty() != null;
            int packs = item.packs() == null ? 0 : item.packs();
            int freePacks = item.freePacks() == null ? 0 : item.freePacks();
            int itemQty = item.qty() == null ? 0 : item.qty();
            int itemFreeQty = item.freeQty() == null ? 0 : item.freeQty();
            if ((unitQuantities && (itemQty < 1 || itemFreeQty < 0))
                    || (!unitQuantities && (packs < 0 || freePacks < 0 || packs + freePacks < 1))
                    || medicine.getUnitsPerPack() < 1)
                throw ApiException.bad("Quantity must be positive and free quantity cannot be negative.");
            if (item.rate() == null || item.rate().signum() < 0 || item.mrp() == null || item.mrp().signum() < 0)
                throw ApiException.bad("Purchase rate and MRP must be zero or more.");
            if (item.discountPercent() != null
                    && (item.discountPercent().signum() < 0 || item.discountPercent().compareTo(HUNDRED) > 0))
                throw ApiException.bad("Discount percent must be between 0 and 100.");

            String batchNo = item.batchNo().trim().toUpperCase(Locale.ROOT);
            if (batchNo.isBlank()) throw ApiException.bad("Batch number is required.");
            String batchKey = medicine.getId() + "|" + batchNo;
            if (!batchKeys.add(batchKey))
                throw ApiException.bad("Medicine " + medicine.getBrandName() + " batch " + batchNo + " is listed more than once.");
            int qty = unitQuantities ? itemQty : Math.multiplyExact(packs, medicine.getUnitsPerPack());
            int freeQty = unitQuantities ? itemFreeQty : Math.multiplyExact(freePacks, medicine.getUnitsPerPack());
            int stockUnits = Math.addExact(qty, freeQty);

            Batch existing = batches.findByBranchIdAndMedicineIdAndBatchNo(
                    branchId, medicine.getId(), batchNo).orElse(null);
            if (existing != null && existing.getExpiryDate() != null && !existing.getExpiryDate().equals(item.expiryDate()))
                throw ApiException.bad("Batch " + batchNo + " already exists with a different expiry date");

            BigDecimal lineGross = item.rate().multiply(BigDecimal.valueOf(unitQuantities ? qty : packs))
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal discountPercent = item.discountPercent() == null ? BigDecimal.ZERO : item.discountPercent();
            BigDecimal lineDiscount = lineGross.multiply(discountPercent)
                    .divide(HUNDRED, 2, RoundingMode.HALF_UP);
            BigDecimal taxable = lineGross.subtract(lineDiscount).setScale(2, RoundingMode.HALF_UP);
            BigDecimal gstPercent = item.gstPercent() != null ? item.gstPercent()
                    : medicine.getGstPercent() == null ? BigDecimal.ZERO : medicine.getGstPercent();
            if (!List.of("0", "5", "12", "18", "28").contains(gstPercent.stripTrailingZeros().toPlainString()))
                throw ApiException.bad("GST for " + medicine.getBrandName() + " must be 0, 5, 12, 18, or 28.");
            BigDecimal tax = taxable.multiply(gstPercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            if (item.invoiceGstAmount() != null) tax = item.invoiceGstAmount().setScale(2, RoundingMode.HALF_UP);
            if (item.invoiceLineTotal() != null && item.invoiceGstAmount() != null)
                taxable = item.invoiceLineTotal().subtract(tax).setScale(2, RoundingMode.HALF_UP);
            boolean interState = supplierGstin != null && supplierGstin.length() >= 2
                    && !supplierGstin.substring(0, 2).equals(pharmacyStateCode);
            BigDecimal lineCgst = interState ? ZERO : tax.divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
            BigDecimal lineSgst = interState ? ZERO : tax.subtract(lineCgst);
            BigDecimal lineIgst = interState ? tax : ZERO;
            subtotal = subtotal.add(lineGross);
            discountAmount = discountAmount.add(lineDiscount);
            cgst = cgst.add(lineCgst);
            sgst = sgst.add(lineSgst);
            igst = igst.add(lineIgst);

            BigDecimal unitRate = unitQuantities ? item.rate()
                    : item.rate().divide(BigDecimal.valueOf(medicine.getUnitsPerPack()), 4, RoundingMode.HALF_UP);
            BigDecimal packRate = unitQuantities ? item.rate().multiply(BigDecimal.valueOf(medicine.getUnitsPerPack()))
                    : item.rate();
            BigDecimal packMrp = unitQuantities ? item.mrp().multiply(BigDecimal.valueOf(medicine.getUnitsPerPack()))
                    : item.mrp();
            BigDecimal effectiveUnitCost = item.effectiveUnitCost() == null ? unitRate : item.effectiveUnitCost();
            BigDecimal lineTotal = item.invoiceLineTotal() == null
                    ? taxable.add(tax).setScale(2, RoundingMode.HALF_UP)
                    : item.invoiceLineTotal().setScale(2, RoundingMode.HALF_UP);
            Grn.Item grnItem = Grn.Item.builder().medicineId(medicine.getId()).medicineName(medicine.getBrandName())
                    .batchNo(batchNo).mfgDate(item.mfgDate()).expiryDate(item.expiryDate())
                    .packs(unitQuantities ? 0 : packs).freePacks(unitQuantities ? 0 : freePacks)
                    .rate(packRate).mrp(packMrp).qty(qty).freeQty(freeQty).purchaseRate(effectiveUnitCost).gstPercent(gstPercent)
                    .discountPercent(discountPercent)
                    .lineTaxableAmount(taxable).lineTaxAmount(tax).lineTotal(lineTotal)
                    .oldMrp(item.oldMrp()).saleRate(item.rate()).effectiveUnitCost(effectiveUnitCost)
                    .schemePercent(item.schemePercent()).rackCode(item.rackCode()).mfrCode(item.mfrCode())
                    .supplierItemName(item.supplierItemName()).hsnCode(item.hsnCode()).pack(item.pack())
                    .build();
            grnItems.add(grnItem);
            prepared.add(new PreparedItem(medicine, existing, stockUnits));
        }

        BigDecimal roundOff = ZERO;
        BigDecimal net;
        if (invoiceFooter != null) {
            subtotal = invoiceFooter.goodsValue();
            discountAmount = invoiceFooter.discountValue();
            BigDecimal invoiceGst = invoiceFooter.gstValue();
            boolean interState = supplierGstin != null && supplierGstin.length() >= 2
                    && !supplierGstin.substring(0, 2).equals(pharmacyStateCode);
            cgst = interState ? ZERO : invoiceGst.divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
            sgst = interState ? ZERO : invoiceGst.subtract(cgst).setScale(2, RoundingMode.HALF_UP);
            igst = interState ? invoiceGst : ZERO;
            roundOff = invoiceFooter.rounding();
            net = invoiceFooter.invoiceAmount();
        } else {
            net = subtotal.subtract(discountAmount).add(cgst).add(sgst).add(igst).setScale(2, RoundingMode.HALF_UP);
        }
        String user = AuditService.currentUser();
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        VoidedBills.releaseNumber(grns, branchId, supplier.getId(), invoiceNo);
        Grn grn = grns.save(Grn.builder().branchId(branchId)
                .supplierId(supplier.getId()).supplierName(supplier.getName())
                .supplierGstin(supplierGstin).supplierDrugLicenceNo(supplier.getDrugLicenceNo())
                .supplierEmail(supplier.getEmail()).supplierPhone(supplier.getPhone())
                .supplierInvoiceNo(invoiceNo).invoiceDate(request.invoiceDate())
                .customerCode(customerCode).representativeCode(representativeCode)
                .representativeName(representativeName).salesmanMobile(salesmanMobile).edOrderNo(edOrderNo)
                .receivedDate(today).dueDate(request.dueDate()).items(grnItems)
                .subtotal(subtotal).discountAmount(discountAmount)
                .cgstAmount(cgst).sgstAmount(sgst).igstAmount(igst).roundOff(roundOff)
                .total(net).amountPaid(ZERO).paymentStatus("UNPAID").source(source)
                .status("ACTIVE").stockReceived(true).createdAt(now).createdBy(user).build());

        for (int i = 0; i < prepared.size(); i++) {
            PreparedItem p = prepared.get(i);
            Grn.Item item = grnItems.get(i);
            String batchId;
            if (p.existing() != null) {
                Batch existing = p.existing();
                Update batchUpdate = new Update().inc("qtyAvailable", p.stockUnits())
                        .set("mrp", new Decimal128(item.getMrp()))
                        .set("purchaseRate", new Decimal128(item.getPurchaseRate()));
                if (item.getOldMrp() != null) batchUpdate.set("oldMrp", new Decimal128(item.getOldMrp()));
                if (item.getSaleRate() != null) batchUpdate.set("saleRate", new Decimal128(item.getSaleRate()));
                if (item.getEffectiveUnitCost() != null)
                    batchUpdate.set("effectiveUnitCost", new Decimal128(item.getEffectiveUnitCost()));
                if (item.getGstPercent() != null) batchUpdate.set("gstPercent", new Decimal128(item.getGstPercent()));
                mongo.updateFirst(query(where("id").is(existing.getId()).and("branchId").is(branchId)),
                        batchUpdate, Batch.class);
                batchId = existing.getId();
            } else {
                batchId = batches.save(Batch.builder().branchId(branchId)
                        .medicineId(p.medicine().getId()).batchNo(item.getBatchNo())
                        .mfgDate(item.getMfgDate()).expiryDate(item.getExpiryDate()).purchaseRate(item.getPurchaseRate())
                        .mrp(item.getMrp()).oldMrp(item.getOldMrp()).saleRate(item.getSaleRate())
                        .effectiveUnitCost(item.getEffectiveUnitCost()).gstPercent(item.getGstPercent())
                        .qtyAvailable(p.stockUnits()).supplierId(supplier.getId()).status("ACTIVE").build()).getId();
            }
            mongo.insert(StockMovement.builder().branchId(branchId).batchId(batchId)
                    .medicineId(p.medicine().getId()).type("PURCHASE")
                    .qty(p.stockUnits()).refType("GRN").refId(grn.getId()).reason(invoiceNo).at(now).by(user).build());
        }
        audit.log("GRN", "Grn", grn.getId(), supplier.getName() + " / " + invoiceNo + " / " + source);
        return grn;
    }

    public PurchasePage page(PurchaseFilters filters) {
        return page(filters, false);
    }

    /** With byUploadedDate, from and to are matched with the day the invoice was uploaded instead of its invoice date. */
    public PurchasePage page(PurchaseFilters filters, boolean byUploadedDate) {
        Function<Grn, LocalDate> day = byUploadedDate ? this::uploadedDate : this::purchaseDate;
        int page = Math.max(0, filters.page());
        int pageSize = Math.min(100, Math.max(25, filters.pageSize() <= 0 ? 25 : filters.pageSize()));
        String branchId = BranchContext.requireBranchId();
        List<Grn> all = grns.findAll().stream().filter(grn -> branchId.equals(grn.getBranchId()))
                .filter(grn -> filters.from() == null || !day.apply(grn).isBefore(filters.from()))
                .filter(grn -> filters.to() == null || !day.apply(grn).isAfter(filters.to()))
                .filter(grn -> blank(filters.supplierId()) || filters.supplierId().equals(grn.getSupplierId()))
                .filter(grn -> blank(filters.paymentStatus())
                        || ("PENDING_IMPORT".equals(filters.paymentStatus())
                        ? "PENDING_IMPORT".equals(grn.getStatus())
                        : "VOIDED".equals(filters.paymentStatus())
                        ? !isActive(grn) && !"PENDING_IMPORT".equals(grn.getStatus())
                        : isActive(grn) && paymentStatus(grn).equals(filters.paymentStatus())))
                .filter(grn -> blank(filters.source()) || source(grn).equals(filters.source()))
                .filter(grn -> blank(filters.q()) || lower(grn.getSupplierInvoiceNo()).contains(filters.q().trim().toLowerCase(Locale.ROOT)))
                .toList();

        Comparator<Grn> comparator = comparator(filters.sort());
        if ("desc".equalsIgnoreCase(filters.direction())) comparator = comparator.reversed();
        all = all.stream().sorted(comparator).toList();
        List<Grn> active = all.stream().filter(this::isActive).toList();
        BigDecimal netTotal = active.stream().map(this::total).reduce(ZERO, BigDecimal::add);
        BigDecimal paidTotal = active.stream().map(this::paid).reduce(ZERO, BigDecimal::add);
        long start = (long) page * pageSize;
        List<Grn> items = start >= all.size() ? List.of() : all.subList((int) start, Math.min(all.size(), (int) start + pageSize));
        items.forEach(this::refreshPaymentFields);
        return new PurchasePage(items, page, pageSize, all.size(), netTotal, paidTotal, netTotal.subtract(paidTotal));
    }

    public Grn get(String id) {
        String branchId = BranchContext.requireBranchId();
        Grn purchase = grns.findById(id).filter(grn -> branchId.equals(grn.getBranchId()))
                .orElseThrow(() -> ApiException.notFound("Purchase not found"));
        refreshPaymentFields(purchase);
        return purchase;
    }

    public List<SupplierPayment> payments(String purchaseId) {
        get(purchaseId);
        return payments.findAllByPurchaseIdOrderByPaymentDateAscCreatedAtAsc(purchaseId);
    }

    @Transactional
    public SupplierPayment recordPayment(String purchaseId, SupplierPaymentRequest request) {
        Grn purchase = get(purchaseId);
        assertPeriodOpen(request.paymentDate());
        if (!isActive(purchase)) throw ApiException.bad("Payments cannot be added to a voided purchase.");
        if (!PAYMENT_MODES.contains(request.mode())) throw ApiException.bad("Unsupported payment mode.");
        if (request.paymentDate().isAfter(LocalDate.now(InventoryService.IST)))
            throw ApiException.bad("Payment date cannot be in the future.");
        BigDecimal outstanding = total(purchase).subtract(paid(purchase)).setScale(2, RoundingMode.HALF_UP);
        if (request.amount().compareTo(outstanding) > 0)
            throw ApiException.bad("Payment cannot exceed the outstanding balance of " + outstanding.toPlainString() + ".");
        SupplierPayment payment = payments.save(SupplierPayment.builder().branchId(BranchContext.requireBranchId())
                .supplierId(purchase.getSupplierId())
                .purchaseId(purchase.getId()).amount(request.amount().setScale(2, RoundingMode.HALF_UP))
                .paymentDate(request.paymentDate()).mode(request.mode()).referenceNo(referenceOrGenerate(request.referenceNo(), request.paymentDate()))
                .notes(notesOrDefault(request.notes(), request.paymentDate())).enteredBy(AuditService.currentUser())
                .createdAt(LocalDateTime.now(InventoryService.IST)).build());
        refreshPaymentFields(purchase);
        grns.save(purchase);
        audit.log("SUPPLIER_PAYMENT", "Grn", purchase.getId(),
                payment.getAmount() + " via " + payment.getMode() + " / " + payment.getReferenceNo());
        return payment;
    }

    @Transactional
    public void deletePayment(String purchaseId, String paymentId) {
        Grn purchase = get(purchaseId);
        SupplierPayment payment = payments.findById(paymentId)
                .filter(p -> purchaseId.equals(p.getPurchaseId()))
                .orElseThrow(() -> ApiException.notFound("Supplier payment not found"));
        assertPeriodOpen(payment.getPaymentDate());
        payments.delete(payment);
        refreshPaymentFields(purchase);
        grns.save(purchase);
        audit.log("DELETE_SUPPLIER_PAYMENT", "Grn", purchaseId, payment.getAmount() + " / " + paymentId);
    }

    @Transactional
    public Grn voidPurchase(String id, String reason) {
        Grn purchase = get(id);
        assertPeriodOpen(purchase.getInvoiceDate());
        if (!isActive(purchase)) throw ApiException.conflict("This purchase is already voided.");
        String user = AuditService.currentUser();
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        // an imported bill whose stock was never received has nothing to take back
        List<Grn.Item> receivedItems = Boolean.FALSE.equals(purchase.getStockReceived()) || purchase.getItems() == null
                ? List.of() : purchase.getItems();
        for (Grn.Item item : receivedItems) {
            Batch batch = batches.findByBranchIdAndMedicineIdAndBatchNo(
                            BranchContext.requireBranchId(), item.getMedicineId(), item.getBatchNo())
                    .orElseThrow(() -> ApiException.conflict("Cannot void: batch " + item.getBatchNo() + " no longer exists."));
            int receivedUnits = item.getQty() > 0 || item.getFreeQty() > 0
                    ? Math.addExact(item.getQty(), item.getFreeQty())
                    : Math.multiplyExact(item.getPacks() + item.getFreePacks(),
                    medicines.findById(item.getMedicineId()).orElseThrow().getUnitsPerPack());
            if (batch.getQtyAvailable() < receivedUnits)
                throw ApiException.conflict("Cannot void: stock from batch " + item.getBatchNo()
                        + " has already been sold or adjusted.");
        }
        for (Grn.Item item : receivedItems) {
            Batch batch = batches.findByBranchIdAndMedicineIdAndBatchNo(
                    BranchContext.requireBranchId(), item.getMedicineId(), item.getBatchNo()).orElseThrow();
            int receivedUnits = item.getQty() > 0 || item.getFreeQty() > 0
                    ? Math.addExact(item.getQty(), item.getFreeQty())
                    : Math.multiplyExact(item.getPacks() + item.getFreePacks(),
                    medicines.findById(item.getMedicineId()).orElseThrow().getUnitsPerPack());
            mongo.updateFirst(query(where("id").is(batch.getId()).and("branchId").is(BranchContext.requireBranchId())
                            .and("qtyAvailable").gte(receivedUnits)),
                    new Update().inc("qtyAvailable", -receivedUnits), Batch.class);
            mongo.insert(StockMovement.builder().branchId(BranchContext.requireBranchId())
                    .batchId(batch.getId()).medicineId(item.getMedicineId())
                    .type("PURCHASE_VOID").qty(-receivedUnits).refType("GRN").refId(purchase.getId())
                    .reason(reason.trim()).at(now).by(user).build());
        }
        purchase.setStatus("VOIDED");
        purchase.setVoidReason(reason.trim());
        purchase.setVoidedBy(user);
        purchase.setVoidedAt(now);
        purchase = grns.save(purchase);
        audit.log("VOID_GRN", "Grn", id, reason.trim());
        return purchase;
    }

    public List<PurchaseDailyReport> dailyReport(LocalDate from, LocalDate to) {
        return dailyReport(from, to, null);
    }

    public List<PurchaseDailyReport> dailyReport(LocalDate from, LocalDate to, String supplierId) {
        Map<LocalDate, List<Grn>> days = activePurchases(from, to, supplierId).stream().collect(Collectors.groupingBy(
                this::purchaseDate, Collectors.toList()));
        return days.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(entry -> {
            List<Grn> purchases = entry.getValue();
            long itemCount = purchases.stream().mapToLong(g -> g.getItems() == null ? 0 : g.getItems().size()).sum();
            BigDecimal taxable = purchases.stream()
                    .map(g -> g.getSubtotal() == null ? total(g)
                            : g.getSubtotal().subtract(safe(g.getDiscountAmount())))
                    .reduce(ZERO, BigDecimal::add);
            BigDecimal gst = purchases.stream().map(this::gstTotal).reduce(ZERO, BigDecimal::add);
            BigDecimal net = purchases.stream().map(this::total).reduce(ZERO, BigDecimal::add);
            return new PurchaseDailyReport(entry.getKey(), purchases.size(), itemCount, taxable, gst, net);
        }).toList();
    }

    public List<PurchaseMonthlyReport> monthlyReport(LocalDate from, LocalDate to) {
        return monthlyReport(from, to, null);
    }

    public List<PurchaseMonthlyReport> monthlyReport(LocalDate from, LocalDate to, String supplierId) {
        return activePurchases(from, to, supplierId).stream().collect(Collectors.groupingBy(
                        purchase -> YearMonth.from(purchaseDate(purchase)), Collectors.toList()))
                .entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> new PurchaseMonthlyReport(entry.getKey().toString(),
                        entry.getValue().size(), entry.getValue().stream().map(this::total).reduce(ZERO, BigDecimal::add)))
                .toList();
    }

    public List<PurchaseVendorReport> vendorReport(LocalDate from, LocalDate to) {
        return vendorReport(from, to, null);
    }

    public List<PurchaseVendorReport> vendorReport(LocalDate from, LocalDate to, String supplierId) {
        return vendorReportFor(activePurchases(from, to, supplierId));
    }

    public List<PurchaseVendorReport> importedVendorReport() {
        List<Grn> imported = activePurchases(null, null).stream()
                .filter(purchase -> "PDF_IMPORT".equals(source(purchase))
                        || "EXCEL_IMPORT".equals(source(purchase)))
                .toList();
        return vendorReportFor(imported);
    }

    private List<PurchaseVendorReport> vendorReportFor(List<Grn> list) {
        BigDecimal grandTotal = list.stream().map(this::total).reduce(ZERO, BigDecimal::add);
        return list.stream().collect(Collectors.groupingBy(Grn::getSupplierId, Collectors.toList()))
                .entrySet().stream().map(entry -> {
                    List<Grn> supplierPurchases = entry.getValue();
                    Grn latest = supplierPurchases.stream().max(Comparator.comparing(this::purchaseDate)).orElseThrow();
                    BigDecimal purchased = supplierPurchases.stream().map(this::total).reduce(ZERO, BigDecimal::add);
                    BigDecimal paid = supplierPurchases.stream().map(this::paid).reduce(ZERO, BigDecimal::add);
                    BigDecimal overdue = supplierPurchases.stream()
                            .filter(g -> g.getDueDate() != null && g.getDueDate().isBefore(LocalDate.now(InventoryService.IST))
                                    && !paymentStatus(g).equals("PAID"))
                            .map(g -> total(g).subtract(paid(g))).reduce(ZERO, BigDecimal::add);
                    return new PurchaseVendorReport(entry.getKey(), latest.getSupplierName(), latest.getSupplierGstin(),
                            supplierPurchases.size(), purchased, paid, purchased.subtract(paid), overdue,
                            purchaseDate(latest), grandTotal.signum() == 0 ? ZERO
                            : purchased.multiply(HUNDRED).divide(grandTotal, 2, RoundingMode.HALF_UP));
                }).sorted(Comparator.comparing(PurchaseVendorReport::purchased).reversed()).toList();
    }

    public List<SupplierRevenueReport> supplierRevenue(LocalDate from, LocalDate to) {
        return supplierRevenue(from, to, null);
    }

    public List<SupplierRevenueReport> supplierRevenue(LocalDate from, LocalDate to, String selectedSupplierId) {
        if (from == null || to == null || from.isAfter(to))
            throw ApiException.bad("A valid report date range is required.");
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();
        List<Sale> salesInPeriod = mongo.find(query(where("branchId").is(BranchContext.requireBranchId())
                .and("invoiceDate").gte(start).lt(end).and("status").ne("CANCELLED")), Sale.class).stream()
                .filter(sale -> !"CANCELLED".equals(sale.getStatus()))
                .toList();
        Set<String> batchIds = salesInPeriod.stream().filter(sale -> sale.getItems() != null)
                .flatMap(sale -> sale.getItems().stream()).map(Sale.Line::getBatchId)
                .filter(id -> id != null && !id.isBlank()).collect(Collectors.toSet());
        Map<String, Batch> batchById = new java.util.HashMap<>();
        batches.findAllById(batchIds).forEach(batch -> batchById.put(batch.getId(), batch));
        Map<String, Supplier> supplierById = suppliers.findAll().stream()
                .collect(Collectors.toMap(Supplier::getId, supplier -> supplier, (first, ignored) -> first));
        Map<String, SupplierActivity> activity = new java.util.HashMap<>();
        String period = YearMonth.from(from).equals(YearMonth.from(to))
                ? YearMonth.from(from).toString() : Integer.toString(from.getYear());

        for (Grn purchase : activePurchases(from, to, selectedSupplierId)) {
            SupplierActivity row = activity.computeIfAbsent(purchase.getSupplierId(), unused -> new SupplierActivity());
            row.purchaseInvoices++;
            row.purchased = row.purchased.add(total(purchase));
            BigDecimal amountPaid = paid(purchase);
            row.paid = row.paid.add(amountPaid);
            row.purchaseOutstanding = row.purchaseOutstanding.add(total(purchase).subtract(amountPaid));
        }
        for (Sale sale : salesInPeriod) {
            if (sale.getItems() == null) continue;
            Set<String> supplierIdsOnBill = new HashSet<>();
            for (Sale.Line line : sale.getItems()) {
                Batch sourceBatch = line.getBatchId() == null ? null : batchById.get(line.getBatchId());
                String supplierKey = line.getSupplierId() != null ? line.getSupplierId()
                        : sourceBatch == null ? null : sourceBatch.getSupplierId();
                if (supplierKey == null || supplierKey.isBlank()) supplierKey = "UNATTRIBUTED";
                if (selectedSupplierId != null && !selectedSupplierId.equals(supplierKey)) continue;
                SupplierActivity row = activity.computeIfAbsent(supplierKey, unused -> new SupplierActivity());
                row.salesRevenue = row.salesRevenue.add(safe(line.getTotal()));
                row.unitsSold += line.getQty();
                supplierIdsOnBill.add(supplierKey);
            }
            supplierIdsOnBill.forEach(supplierId -> activity.get(supplierId).salesBills++);
        }

        return activity.entrySet().stream().map(entry -> {
            String supplierId = entry.getKey();
            SupplierActivity row = entry.getValue();
            Supplier supplier = supplierById.get(supplierId);
            String supplierName = "UNATTRIBUTED".equals(supplierId) ? "Unattributed sales"
                    : supplier == null ? "Supplier " + supplierId : supplier.getName();
            return new SupplierRevenueReport(period, supplierId, supplierName, row.purchaseInvoices,
                    row.purchased, row.paid, row.purchaseOutstanding, row.salesBills, row.unitsSold,
                    row.salesRevenue, row.salesRevenue.subtract(row.purchased));
        }).sorted(Comparator.comparing(SupplierRevenueReport::supplierName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public PurchaseReportTotals reportTotals() {
        return reportTotals(null);
    }

    public PurchaseReportTotals reportTotals(String supplierId) {
        LocalDate today = LocalDate.now(InventoryService.IST);
        String branchId = BranchContext.requireBranchId();
        List<Grn> purchases = grns.findAll().stream()
                .filter(grn -> branchId.equals(grn.getBranchId())).filter(this::isActive)
                .filter(grn -> supplierId == null || supplierId.equals(grn.getSupplierId())).toList();
        BigDecimal todayTotal = purchases.stream().filter(g -> purchaseDate(g).equals(today))
                .map(this::total).reduce(ZERO, BigDecimal::add);
        BigDecimal monthTotal = purchases.stream().filter(g -> YearMonth.from(purchaseDate(g)).equals(YearMonth.from(today)))
                .map(this::total).reduce(ZERO, BigDecimal::add);
        BigDecimal outstanding = purchases.stream().map(g -> total(g).subtract(paid(g))).reduce(ZERO, BigDecimal::add);
        long overdue = purchases.stream().filter(g -> g.getDueDate() != null && g.getDueDate().isBefore(today)
                && !paymentStatus(g).equals("PAID")).count();
        return new PurchaseReportTotals(todayTotal, monthTotal, outstanding, overdue);
    }

    public record RangeTotals(BigDecimal total, long invoices) {}

    /** Active purchase invoices uploaded within the inclusive date range (dashboard only; reports use the invoice date). */
    public RangeTotals rangeTotals(LocalDate from, LocalDate to) {
        List<Grn> inRange = activePurchases(null, null).stream()
                .filter(g -> !uploadedDate(g).isBefore(from) && !uploadedDate(g).isAfter(to)).toList();
        return new RangeTotals(inRange.stream().map(this::total).reduce(ZERO, BigDecimal::add), inRange.size());
    }

    private boolean invoiceExists(String supplierId, String invoiceNo, String excludedId) {
        String normalized = invoiceNo.trim().toLowerCase(Locale.ROOT);
        String branchId = BranchContext.requireBranchId();
        return grns.findAll().stream().anyMatch(grn -> branchId.equals(grn.getBranchId())
                && supplierId.equals(grn.getSupplierId())
                && !java.util.Objects.equals(grn.getId(), excludedId) && isActive(grn)
                && lower(grn.getSupplierInvoiceNo()).equals(normalized));
    }

    private List<Grn> activePurchases(LocalDate from, LocalDate to) {
        return activePurchases(from, to, null);
    }

    private List<Grn> activePurchases(LocalDate from, LocalDate to, String supplierId) {
        String branchId = BranchContext.requireBranchId();
        return grns.findAll().stream().filter(grn -> branchId.equals(grn.getBranchId())).filter(this::isActive)
                .filter(g -> supplierId == null || supplierId.equals(g.getSupplierId()))
                .filter(g -> from == null || !purchaseDate(g).isBefore(from))
                .filter(g -> to == null || !purchaseDate(g).isAfter(to)).toList();
    }

    private Comparator<Grn> comparator(String sort) {
        return switch (sort == null ? "invoiceDate" : sort) {
            case "receivedDate" -> Comparator.comparing(Grn::getReceivedDate, Comparator.nullsLast(LocalDate::compareTo));
            case "supplierName" -> Comparator.comparing(Grn::getSupplierName, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER));
            case "supplierInvoiceNo" -> Comparator.comparing(Grn::getSupplierInvoiceNo, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER));
            case "total" -> Comparator.comparing(this::total);
            case "amountPaid" -> Comparator.comparing(this::paid);
            default -> Comparator.comparing(this::purchaseDate);
        };
    }

    private LocalDate purchaseDate(Grn purchase) {
        if (purchase.getInvoiceDate() != null) return purchase.getInvoiceDate();
        if (purchase.getReceivedDate() != null) return purchase.getReceivedDate();
        return purchase.getCreatedAt() == null
                ? LocalDate.MIN : purchase.getCreatedAt().atZone(InventoryService.IST).toLocalDate();
    }

    /** The day the invoice was entered in the app. */
    private LocalDate uploadedDate(Grn purchase) {
        if (purchase.getReceivedDate() != null) return purchase.getReceivedDate();
        return purchase.getCreatedAt() == null
                ? purchaseDate(purchase) : purchase.getCreatedAt().atZone(InventoryService.IST).toLocalDate();
    }

    private void refreshPaymentFields(Grn purchase) {
        BigDecimal paid = paid(purchase);
        purchase.setAmountPaid(paid);
        purchase.setPaymentStatus(paymentStatus(purchase));
    }

    private BigDecimal paid(Grn purchase) {
        BigDecimal recorded = payments.findAllByPurchaseIdOrderByPaymentDateAscCreatedAtAsc(purchase.getId()).stream()
                .map(SupplierPayment::getAmount).reduce(ZERO, BigDecimal::add);
        return recorded.setScale(2, RoundingMode.HALF_UP);
    }

    private String paymentStatus(Grn purchase) {
        BigDecimal amount = paid(purchase);
        if (amount.signum() == 0) return "UNPAID";
        return amount.compareTo(total(purchase)) >= 0 ? "PAID" : "PARTIAL";
    }

    private BigDecimal total(Grn purchase) {
        if (purchase.getTotal() != null) return purchase.getTotal();
        return purchase.getItems() == null ? ZERO : purchase.getItems().stream()
                .map(item -> item.getRate().multiply(BigDecimal.valueOf(item.getPacks())))
                .reduce(ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal gstTotal(Grn purchase) {
        return safe(purchase.getCgstAmount()).add(safe(purchase.getSgstAmount())).add(safe(purchase.getIgstAmount()));
    }

    private boolean isActive(Grn purchase) {
        return purchase.getStatus() == null || purchase.getStatus().equals("ACTIVE");
    }

    private String source(Grn purchase) { return purchase.getSource() == null ? "MANUAL" : purchase.getSource(); }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static String lower(String value) { return value == null ? "" : value.trim().toLowerCase(Locale.ROOT); }
    private static String trim(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private static BigDecimal safe(BigDecimal value) { return value == null ? ZERO : value; }
    private record PreparedItem(Medicine medicine, Batch existing, int stockUnits) {}
    private static final class SupplierActivity {
        private long purchaseInvoices;
        private BigDecimal purchased = ZERO;
        private BigDecimal paid = ZERO;
        private BigDecimal purchaseOutstanding = ZERO;
        private long salesBills;
        private long unitsSold;
        private BigDecimal salesRevenue = ZERO;
    }

    /** Uses the reference typed by the user, or generates a unique one (PAY-yyyyMMdd-XXXXXXXX) when left blank. */
    private String referenceOrGenerate(String typed, LocalDate paymentDate) {
        String ref = trim(typed);
        if (ref != null && !ref.isBlank()) return ref;
        String day = paymentDate.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
        String candidate;
        do {
            candidate = "PAY-" + day + "-" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        } while (mongo.exists(org.springframework.data.mongodb.core.query.Query.query(
                org.springframework.data.mongodb.core.query.Criteria.where("referenceNo").is(candidate)), SupplierPayment.class));
        return candidate;
    }

    /** Uses the typed note, or "Paid-dd-MM-yyyy" (the payment date) when left blank. */
    private String notesOrDefault(String typed, LocalDate paymentDate) {
        String note = trim(typed);
        if (note != null && !note.isBlank()) return note;
        return "Paid-" + paymentDate.format(java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy"));
    }
}
