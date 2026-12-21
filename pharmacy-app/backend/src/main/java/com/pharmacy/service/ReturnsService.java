package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Batch;
import com.pharmacy.model.Counter;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.PurchaseReturn;
import com.pharmacy.model.Sale;
import com.pharmacy.model.SalesReturn;
import com.pharmacy.model.StockMovement;
import com.pharmacy.model.Supplier;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.SaleRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Purchase returns (to suppliers) and sales returns (from customers). Both move stock and are ledgered. */
@Service
@RequiredArgsConstructor
public class ReturnsService {
    public record PurchaseReturnItemReq(String batchId, int qty, BigDecimal unitCost) {}
    public record PurchaseReturnReq(String supplierId, String purchaseId, LocalDate returnDate, String creditNoteNo,
                                    String reason, List<PurchaseReturnItemReq> items) {}
    public record SalesReturnItemReq(String batchId, int qty) {}
    public record SalesReturnReq(String saleId, LocalDate returnDate, String reason, String refundMode,
                                 List<SalesReturnItemReq> items) {}

    private final MongoTemplate mongo;
    private final SupplierRepository suppliers;
    private final MedicineRepository medicines;
    private final SaleRepository sales;
    private final AuditService audit;
    private final AuditLockService locks;

    private static BigDecimal money(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_UP); }

    private long next(String key) {
        Counter c = mongo.findAndModify(query(where("id").is(key)), new Update().inc("seq", 1),
                FindAndModifyOptions.options().upsert(true).returnNew(true), Counter.class);
        return c.getSeq();
    }

    @Transactional
    public PurchaseReturn createPurchaseReturn(PurchaseReturnReq r) {
        String branchId = BranchContext.requireBranchId();
        if (r.supplierId() == null || r.supplierId().isBlank()) throw ApiException.bad("Choose a supplier.");
        if (r.items() == null || r.items().isEmpty()) throw ApiException.bad("Add at least one medicine to return.");
        if (r.reason() == null || r.reason().isBlank()) throw ApiException.bad("Enter the reason for the return.");
        LocalDate today = LocalDate.now(InventoryService.IST);
        LocalDate date = r.returnDate() == null ? today : r.returnDate();
        if (date.isAfter(today)) throw ApiException.bad("Return date cannot be in the future.");
        locks.assertUnlocked(branchId, date);
        Supplier supplier = suppliers.findById(r.supplierId()).orElseThrow(() -> ApiException.notFound("Supplier not found"));
        String user = AuditService.currentUser();
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);

        List<PurchaseReturn.Item> items = new ArrayList<>();
        List<StockMovement> movements = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal gstTotal = BigDecimal.ZERO;
        for (PurchaseReturnItemReq req : r.items()) {
            if (req.qty() <= 0) throw ApiException.bad("Return quantity must be more than zero.");
            Batch b = mongo.findAndModify(query(where("id").is(req.batchId()).and("branchId").is(branchId)
                            .and("qtyAvailable").gte(req.qty())), new Update().inc("qtyAvailable", -req.qty()),
                    FindAndModifyOptions.options().returnNew(true), Batch.class);
            if (b == null) throw ApiException.bad("A batch was not found or does not have enough stock to return.");
            Medicine m = medicines.findById(b.getMedicineId()).orElse(null);
            BigDecimal unitCost = req.unitCost();
            if (unitCost == null) unitCost = b.getEffectiveUnitCost();
            if (unitCost == null && b.getPurchaseRate() != null) {
                int perPack = m == null || m.getUnitsPerPack() <= 0 ? 1 : m.getUnitsPerPack();
                unitCost = b.getPurchaseRate().divide(BigDecimal.valueOf(perPack), 4, RoundingMode.HALF_UP);
            }
            if (unitCost == null) unitCost = BigDecimal.ZERO;
            BigDecimal gstPercent = b.getGstPercent() != null ? b.getGstPercent()
                    : m != null && m.getGstPercent() != null ? m.getGstPercent() : BigDecimal.ZERO;
            BigDecimal base = unitCost.multiply(BigDecimal.valueOf(req.qty()));
            BigDecimal gst = base.multiply(gstPercent).divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
            BigDecimal amount = money(base.add(gst));
            total = total.add(amount);
            gstTotal = gstTotal.add(money(gst));
            items.add(PurchaseReturn.Item.builder().medicineId(b.getMedicineId())
                    .medicineName(m == null ? "Medicine" : m.getBrandName()).batchId(b.getId()).batchNo(b.getBatchNo())
                    .qty(req.qty()).unitCost(unitCost.setScale(4, RoundingMode.HALF_UP)).gstPercent(gstPercent)
                    .amount(amount).build());
            movements.add(StockMovement.builder().branchId(branchId).batchId(b.getId()).medicineId(b.getMedicineId())
                    .type("PURCHASE_RETURN").qty(-req.qty()).refType("PURCHASE_RETURN").reason(r.reason()).at(now).by(user).build());
        }
        String invoiceNo = null;
        if (r.purchaseId() != null && !r.purchaseId().isBlank()) {
            var grn = mongo.findById(r.purchaseId(), com.pharmacy.model.Grn.class);
            if (grn != null) invoiceNo = grn.getSupplierInvoiceNo();
        }
        PurchaseReturn saved = mongo.insert(PurchaseReturn.builder().branchId(branchId)
                .returnNo(String.format("PRN-%05d", next("purchase-return")))
                .supplierId(supplier.getId()).supplierName(supplier.getName())
                .purchaseId(blankToNull(r.purchaseId())).supplierInvoiceNo(invoiceNo).returnDate(date)
                .creditNoteNo(blankToNull(r.creditNoteNo())).reason(r.reason().trim()).items(items)
                .total(money(total)).gstAmount(money(gstTotal)).createdBy(user).createdAt(now).build());
        for (StockMovement mv : movements) { mv.setRefId(saved.getId()); mongo.insert(mv); }
        audit.log("PURCHASE_RETURN", "PurchaseReturn", saved.getId(),
                saved.getReturnNo() + " / " + supplier.getName() + " / " + saved.getTotal());
        return saved;
    }

    public List<PurchaseReturn> listPurchaseReturns(LocalDate from, LocalDate to, String supplierId) {
        var c = where("branchId").is(BranchContext.requireBranchId());
        if (supplierId != null && !supplierId.isBlank()) c = c.and("supplierId").is(supplierId);
        if (from != null) c = c.and("returnDate").gte(from);
        if (to != null) c = (from != null) ? c.andOperator(where("returnDate").lte(to)) : c.and("returnDate").lte(to);
        return mongo.find(query(c).with(Sort.by(Sort.Direction.DESC, "returnDate", "createdAt")).limit(500), PurchaseReturn.class);
    }

    /** Record the credit note number once the supplier sends it. */
    public PurchaseReturn setCreditNote(String id, String creditNoteNo) {
        PurchaseReturn pr = mongo.findById(id, PurchaseReturn.class);
        if (pr == null || !BranchContext.requireBranchId().equals(pr.getBranchId())) throw ApiException.notFound("Purchase return not found");
        locks.assertUnlocked(pr.getBranchId(), pr.getReturnDate());
        pr.setCreditNoteNo(blankToNull(creditNoteNo));
        mongo.save(pr);
        audit.log("PURCHASE_RETURN_CREDIT_NOTE", "PurchaseReturn", id, String.valueOf(creditNoteNo));
        return pr;
    }

    @Transactional
    public SalesReturn createSalesReturn(SalesReturnReq r) {
        String branchId = BranchContext.requireBranchId();
        if (r.saleId() == null || r.saleId().isBlank()) throw ApiException.bad("Choose the invoice the customer is returning against.");
        if (r.items() == null || r.items().isEmpty()) throw ApiException.bad("Add at least one medicine to return.");
        if (r.reason() == null || r.reason().isBlank()) throw ApiException.bad("Enter the reason for the return.");
        LocalDate today = LocalDate.now(InventoryService.IST);
        LocalDate date = r.returnDate() == null ? today : r.returnDate();
        if (date.isAfter(today)) throw ApiException.bad("Return date cannot be in the future.");
        locks.assertUnlocked(branchId, date);
        Sale sale = sales.findById(r.saleId()).orElseThrow(() -> ApiException.notFound("Invoice not found"));
        if (!branchId.equals(sale.getBranchId())) throw ApiException.notFound("Invoice not found");
        if (!"COMPLETED".equals(sale.getStatus())) throw ApiException.bad("Returns can only be made against completed invoices.");
        if (date.isBefore(sale.getInvoiceDate().toLocalDate())) throw ApiException.bad("Return date cannot be before the invoice date.");

        Map<String, Integer> alreadyReturned = new HashMap<>();
        for (SalesReturn prior : mongo.find(query(where("branchId").is(branchId).and("saleId").is(sale.getId())), SalesReturn.class)) {
            if (prior.getItems() == null) continue;
            for (SalesReturn.Item it : prior.getItems()) alreadyReturned.merge(it.getBatchId(), it.getQty(), Integer::sum);
        }
        String user = AuditService.currentUser();
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        List<SalesReturn.Item> items = new ArrayList<>();
        List<StockMovement> movements = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal gstTotal = BigDecimal.ZERO;
        Map<String, Integer> thisReturn = new HashMap<>();
        for (SalesReturnItemReq req : r.items()) {
            if (req.qty() <= 0) throw ApiException.bad("Return quantity must be more than zero.");
            if (req.batchId() == null || req.batchId().isBlank() || "null".equals(req.batchId()))
                throw ApiException.bad("Manually added (non-registered) items have no stock batch and cannot be returned here.");
            int sold = 0;
            BigDecimal soldAmount = BigDecimal.ZERO;
            Sale.Line first = null;
            for (Sale.Line l : sale.getItems()) {
                if (req.batchId().equals(l.getBatchId())) {
                    sold += l.getQty();
                    soldAmount = soldAmount.add(l.getTotal() == null ? BigDecimal.ZERO : l.getTotal());
                    if (first == null) first = l;
                }
            }
            if (first == null || sold == 0) throw ApiException.bad("A returned medicine was not on this invoice.");
            int used = alreadyReturned.getOrDefault(req.batchId(), 0) + thisReturn.getOrDefault(req.batchId(), 0);
            if (req.qty() > sold - used) {
                throw ApiException.bad(first.getName() + ": only " + (sold - used) + " units can still be returned.");
            }
            thisReturn.merge(req.batchId(), req.qty(), Integer::sum);
            BigDecimal amount = money(soldAmount.multiply(BigDecimal.valueOf(req.qty()))
                    .divide(BigDecimal.valueOf(sold), 4, RoundingMode.HALF_UP));
            BigDecimal gstPercent = first.getGstPercent() == null ? BigDecimal.ZERO : first.getGstPercent();
            BigDecimal gst = amount.subtract(amount.divide(BigDecimal.ONE.add(gstPercent.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP)),
                    2, RoundingMode.HALF_UP));
            total = total.add(amount);
            gstTotal = gstTotal.add(gst);
            Batch b = mongo.findAndModify(query(where("id").is(req.batchId()).and("branchId").is(branchId)),
                    new Update().inc("qtyAvailable", req.qty()), FindAndModifyOptions.options().returnNew(true), Batch.class);
            if (b == null) throw ApiException.bad("The batch of a returned medicine no longer exists.");
            items.add(SalesReturn.Item.builder().medicineId(first.getMedicineId()).medicineName(first.getName())
                    .batchId(req.batchId()).batchNo(first.getBatchNo()).qty(req.qty())
                    .unitPrice(amount.divide(BigDecimal.valueOf(req.qty()), 4, RoundingMode.HALF_UP))
                    .gstPercent(gstPercent).amount(amount).build());
            movements.add(StockMovement.builder().branchId(branchId).batchId(req.batchId()).medicineId(first.getMedicineId())
                    .type("SALE_RETURN").qty(req.qty()).refType("SALE_RETURN").reason(r.reason()).at(now).by(user).build());
        }
        SalesReturn saved = mongo.insert(SalesReturn.builder().branchId(branchId)
                .returnNo(String.format("SRN-%05d", next("sales-return"))).saleId(sale.getId()).invoiceNo(sale.getInvoiceNo())
                .returnDate(date).reason(r.reason().trim())
                .refundMode(r.refundMode() == null || r.refundMode().isBlank() ? sale.getPaymentMode() : r.refundMode())
                .items(items).total(money(total)).gstAmount(money(gstTotal)).createdBy(user).createdAt(now).build());
        for (StockMovement mv : movements) { mv.setRefId(saved.getId()); mongo.insert(mv); }
        audit.log("SALE_RETURN", "SalesReturn", saved.getId(), saved.getReturnNo() + " / " + sale.getInvoiceNo() + " / " + saved.getTotal());
        return saved;
    }

    public List<SalesReturn> listSalesReturns(LocalDate from, LocalDate to) {
        var c = where("branchId").is(BranchContext.requireBranchId());
        if (from != null) c = c.and("returnDate").gte(from);
        if (to != null) c = (from != null) ? c.andOperator(where("returnDate").lte(to)) : c.and("returnDate").lte(to);
        Query q = query(c).with(Sort.by(Sort.Direction.DESC, "returnDate", "createdAt")).limit(500);
        return mongo.find(q, SalesReturn.class);
    }

    private static String blankToNull(String v) { return v == null || v.isBlank() ? null : v.trim(); }
}
