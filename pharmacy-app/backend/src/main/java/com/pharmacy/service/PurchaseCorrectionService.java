package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Batch;
import com.pharmacy.model.Grn;
import com.pharmacy.model.StockMovement;
import com.pharmacy.model.Supplier;
import com.pharmacy.model.SupplierPayment;
import com.pharmacy.repo.Repos.BatchRepository;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.PurchaseCorrection;
import com.pharmacy.web.Dto.PurchaseCorrectionLine;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.bson.types.Decimal128;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Corrects a saved bill: its supplier, number, date and lines, and the stock that came from it.
 * Everything is checked before the first write, because a local MongoDB has no transactions.
 */
@Service
@RequiredArgsConstructor
public class PurchaseCorrectionService {
    private final PurchaseService purchases;
    private final SupplierRepository suppliers;
    private final BatchRepository batches;
    private final GrnRepository grns;
    private final MongoTemplate mongo;
    private final AuditService audit;
    @Autowired(required = false) private AuditLockService locks;
    @org.springframework.beans.factory.annotation.Value("${pharmacy.state-code:29}") private String pharmacyStateCode = "29";

    private record Change(Grn.Item item, PurchaseCorrectionLine line, Batch batch, String batchNo, LocalDate expiry, int unitsPerPack, int unitChange) {}

    @Transactional
    public Grn correct(String id, PurchaseCorrection request) {
        Grn bill = purchases.get(id);
        if (bill.getStatus() != null && !"ACTIVE".equals(bill.getStatus())) throw ApiException.bad("A voided bill cannot be changed.");
        if (Boolean.FALSE.equals(bill.getStockReceived()))
            throw ApiException.bad("This bill was saved without stock. Void it and import it again.");
        if (locks != null) { locks.assertUnlocked(bill.getInvoiceDate()); locks.assertUnlocked(request.invoiceDate()); }
        if (request.invoiceDate().isAfter(LocalDate.now(InventoryService.IST))) throw ApiException.bad("Invoice date cannot be in the future.");
        String branchId = BranchContext.requireBranchId();
        String invoiceNo = request.invoiceNo().trim().toUpperCase(Locale.ROOT);
        Supplier supplier = suppliers.findById(request.supplierId()).filter(s -> !Boolean.FALSE.equals(s.getActive()))
                .orElseThrow(() -> ApiException.notFound("Active supplier not found."));
        if (grns.findAll().stream().anyMatch(grn -> branchId.equals(grn.getBranchId()) && !id.equals(grn.getId())
                && supplier.getId().equals(grn.getSupplierId()) && !"VOIDED".equals(grn.getStatus())
                && grn.getSupplierInvoiceNo() != null && grn.getSupplierInvoiceNo().trim().equalsIgnoreCase(invoiceNo)))
            throw ApiException.conflict("Bill " + invoiceNo + " from " + supplier.getName() + " is already saved.");

        // older manual and Excel bills have their own discount and GST calculation (discountAmount is set), so they keep their amounts
        boolean amounts = bill.getDiscountAmount() == null && java.util.Set.of("PDF_IMPORT", "MANUAL").contains(String.valueOf(bill.getSource()));
        if (!amounts && !Objects.equals(state(bill.getSupplierGstin()), state(supplier.getGstin())))
            throw ApiException.bad("The new supplier is in another state, so the GST split would be wrong. Void this bill and enter it again.");
        List<Grn.Item> items = bill.getItems() == null ? List.of() : bill.getItems();
        if (request.lines() == null || request.lines().size() != items.size())
            throw ApiException.bad("The bill has changed in the meantime. Open it again.");
        List<Change> changes = new ArrayList<>();
        Map<String, Integer> perBatch = new HashMap<>();
        for (int i = 0; i < items.size(); i++) changes.add(check(branchId, bill, items, i, request.lines().get(i), amounts, perBatch));

        BigDecimal total = amounts ? request.total() : bill.getTotal();
        if (total == null || total.signum() <= 0) throw ApiException.bad("Grand Total must be more than 0.");
        total = total.setScale(2, RoundingMode.HALF_UP);
        BigDecimal paid = bill.getAmountPaid() == null ? BigDecimal.ZERO : bill.getAmountPaid();
        if (paid.compareTo(total) > 0)
            throw ApiException.bad("Rs " + paid.toPlainString() + " is already paid, which is more than the new total. Remove the payment first.");

        String before = summary(bill);
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        boolean otherSupplier = !supplier.getId().equals(bill.getSupplierId());
        for (Change change : changes) apply(branchId, bill, change, amounts, otherSupplier ? supplier.getId() : null, now);
        if (otherSupplier)
            mongo.updateMulti(query(where("purchaseId").is(id)), new Update().set("supplierId", supplier.getId()), SupplierPayment.class);
        if (otherSupplier || !invoiceNo.equals(bill.getSupplierInvoiceNo()))
            VoidedBills.releaseNumber(grns, branchId, supplier.getId(), invoiceNo);
        if (otherSupplier) {
            bill.setSupplierId(supplier.getId());
            bill.setSupplierName(supplier.getName());
            bill.setSupplierGstin(supplier.getGstin());
            bill.setSupplierDrugLicenceNo(supplier.getDrugLicenceNo());
            bill.setSupplierEmail(supplier.getEmail());
            bill.setSupplierPhone(supplier.getPhone());
        }
        bill.setSupplierInvoiceNo(invoiceNo);
        bill.setInvoiceDate(request.invoiceDate());
        if (amounts) {
            bill.setTotal(total);
            bill.setSubtotal(items.stream().map(Grn.Item::getLineTotal).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add));
            if (bill.getCgstAmount() != null || bill.getIgstAmount() != null) InvoiceGst.apply(bill, pharmacyStateCode);
        }
        bill.setPaymentStatus(paid.signum() == 0 ? "UNPAID" : paid.compareTo(total) >= 0 ? "PAID" : "PARTIAL");
        grns.save(bill);
        audit.log("CORRECT_GRN", "Grn", id, before + " -> " + summary(bill));
        return bill;
    }

    private Change check(String branchId, Grn bill, List<Grn.Item> items, int index, PurchaseCorrectionLine line, boolean amounts,
                         Map<String, Integer> perBatch) {
        Grn.Item item = items.get(index);
        String label = "Row " + (index + 1) + " (" + item.getMedicineName() + "): ";
        if (line.batchNo() == null || line.batchNo().isBlank()) throw ApiException.bad(label + "batch is missing.");
        // it may stay empty only when it was not on the bill
        if (line.expiryDate() == null && item.getExpiryDate() != null) throw ApiException.bad(label + "expiry is missing.");
        if (line.mrp() == null || line.mrp().signum() <= 0) throw ApiException.bad(label + "MRP must be more than 0.");
        String batchNo = line.batchNo().trim().toUpperCase(Locale.ROOT);
        Batch batch = item.getMedicineId() == null ? null
                : batches.findByBranchIdAndMedicineIdAndBatchNo(branchId, item.getMedicineId(), item.getBatchNo()).orElse(null);
        if (batch == null) throw ApiException.conflict(label + "its stock was not found, so this bill cannot be edited.");

        LocalDate expiry = line.expiryDate() == null ? batch.getExpiryDate() : line.expiryDate();
        // adding a missing expiry is always fine; changing one is not when the batch is shared
        boolean expiryChanged = batch.getExpiryDate() != null && !batch.getExpiryDate().equals(expiry);
        if (!batchNo.equals(item.getBatchNo()) || expiryChanged) {
            boolean twice = items.stream().filter(other -> Objects.equals(other.getMedicineId(), item.getMedicineId())
                    && Objects.equals(other.getBatchNo(), item.getBatchNo())).count() > 1;
            boolean otherBill = mongo.exists(query(where("batchId").is(batch.getId()).and("type").is("PURCHASE")
                    .and("refId").ne(bill.getId())), StockMovement.class);
            if (twice || otherBill)
                throw ApiException.conflict(label + "batch " + item.getBatchNo() + " also came with another bill or row, so its batch and expiry cannot be changed here.");
            if (!batchNo.equals(item.getBatchNo())
                    && batches.findByBranchIdAndMedicineIdAndBatchNo(branchId, item.getMedicineId(), batchNo).isPresent())
                throw ApiException.conflict(label + "batch " + batchNo + " already exists.");
        }
        int change = 0, packUnits = 0;
        if (amounts) {
            int oldPacks = item.getPacks() + item.getFreePacks(), oldUnits = item.getQty() + item.getFreeQty();
            if (oldPacks < 1 || oldUnits % oldPacks != 0) throw ApiException.conflict(label + "its pack size is unknown, so this bill cannot be edited.");
            packUnits = oldUnits / oldPacks;
            int qty = line.qty() == null ? 0 : line.qty(), free = line.freeQty() == null ? 0 : line.freeQty();
            if (qty < 0 || free < 0 || qty + free < 1 || qty + free > 100_000) throw ApiException.bad(label + "check Qty and Free.");
            if (line.rate() == null || line.rate().signum() < 0) throw ApiException.bad(label + "S.Rate is missing.");
            if (line.totalAmount() == null || line.totalAmount().signum() < 0) throw ApiException.bad(label + "Total Amount is missing.");
            change = Math.multiplyExact(qty + free, packUnits) - oldUnits;
            int all = perBatch.merge(batch.getId(), change, Integer::sum);
            if (batch.getQtyAvailable() + all < 0)
                throw ApiException.conflict(label + "only " + batch.getQtyAvailable() + " units are left in stock; the rest is already sold. The quantity cannot be reduced that far.");
        }
        return new Change(item, line, batch, batchNo, expiry, packUnits, change);
    }

    private void apply(String branchId, Grn bill, Change change, boolean amounts, String newSupplierId, LocalDateTime now) {
        Grn.Item item = change.item();
        PurchaseCorrectionLine line = change.line();
        Update update = new Update().set("batchNo", change.batchNo()).set("expiryDate", change.expiry()).set("mrp", new Decimal128(line.mrp()));
        if (newSupplierId != null) update.set("supplierId", newSupplierId);
        if (amounts) {
            BigDecimal unitCost = line.rate().divide(BigDecimal.valueOf(change.unitsPerPack()), 4, RoundingMode.HALF_UP);
            update.set("saleRate", new Decimal128(line.rate())).set("purchaseRate", new Decimal128(unitCost))
                    .set("effectiveUnitCost", new Decimal128(unitCost)).inc("qtyAvailable", change.unitChange());
            int qty = line.qty() == null ? 0 : line.qty(), free = line.freeQty() == null ? 0 : line.freeQty();
            item.setPacks(qty);
            item.setFreePacks(free);
            item.setQty(qty * change.unitsPerPack());
            item.setFreeQty(free * change.unitsPerPack());
            item.setRate(line.rate());
            item.setSaleRate(line.rate());
            item.setPurchaseRate(unitCost);
            item.setEffectiveUnitCost(unitCost);
            item.setLineTotal(line.totalAmount());
        }
        var target = where("id").is(change.batch().getId()).and("branchId").is(branchId);
        if (change.unitChange() < 0) target.and("qtyAvailable").gte(-change.unitChange());
        if (mongo.updateFirst(query(target), update, Batch.class).getMatchedCount() == 0)
            throw ApiException.conflict("Stock of " + item.getMedicineName() + " changed while saving. Open the bill again.");
        item.setBatchNo(change.batchNo());
        item.setExpiryDate(change.expiry());
        item.setMrp(line.mrp());
        if (change.unitChange() != 0)
            mongo.insert(StockMovement.builder().branchId(branchId).batchId(change.batch().getId()).medicineId(item.getMedicineId())
                    .type("PURCHASE").qty(change.unitChange()).refType("GRN").refId(bill.getId()).reason("Bill corrected")
                    .at(now).by(AuditService.currentUser()).build());
    }

    private static String state(String gstin) { return gstin == null || gstin.length() < 2 ? null : gstin.substring(0, 2); }

    private static String summary(Grn bill) {
        StringBuilder text = new StringBuilder(bill.getSupplierName() + " / " + bill.getSupplierInvoiceNo() + " / " + bill.getInvoiceDate() + " / " + bill.getTotal());
        for (Grn.Item item : bill.getItems())
            text.append("; ").append(item.getMedicineName()).append(' ').append(item.getBatchNo()).append(' ').append(item.getExpiryDate())
                    .append(" q").append(item.getQty()).append('+').append(item.getFreeQty()).append(" mrp").append(item.getMrp()).append(" r").append(item.getRate());
        return text.toString();
    }
}
