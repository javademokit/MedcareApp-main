package com.pharmacy.service;

import static org.springframework.data.mongodb.core.aggregation.Aggregation.*;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Batch;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.StockMovement;
import com.pharmacy.model.Grn;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.web.Dto.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class InventoryService {
    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    public static final Set<String> BATCH_STATUSES = Set.of("ACTIVE", "QUARANTINE", "RECALLED");
    private final MongoTemplate mongo;
    private final MedicineRepository medicines;
    private final AuditService audit;
    private final GrnRepository grns;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private AuditLockService locks;
    private void assertPeriodOpen(java.time.LocalDate date) { if (locks != null) locks.assertUnlocked(date); }

    @Data public static class StockRow { private String id; private int qty; }

    /** Sellable stock (ACTIVE, not expired) per medicine, in loose units. */
    public Map<String, Integer> stockByMedicine() {
        Aggregation agg = newAggregation(
                match(where("branchId").is(BranchContext.requireBranchId())
                        .and("status").is("ACTIVE").and("expiryDate").gt(LocalDate.now(IST))),
                group("medicineId").sum("qtyAvailable").as("qty"));
        Map<String, Integer> out = new HashMap<>();
        for (StockRow r : mongo.aggregate(agg, Batch.class, StockRow.class).getMappedResults()) out.put(r.getId(), r.getQty());
        return out;
    }

    /** A medicine is low when at most this percent of what was received is left (default 10%). */
    @org.springframework.beans.factory.annotation.Value("${pharmacy.low-stock-percent:10}")
    private int lowStockPercent = 10;

    /**
     * Medicines that need restocking in the active branch:
     * - low: some stock left, and either at most {@code lowStockPercent}% of the units received for the current
     *   (sellable) batches remain, or stock is below the medicine's reorder level;
     * - sold out: 0 sellable units after having had stock in this branch.
     * Rows with stock 0 are "out of stock"; rows with stock > 0 are "low stock".
     */
    public List<LowStockRow> lowStock() {
        String branchId = BranchContext.requireBranchId();
        LocalDate today = LocalDate.now(IST);
        // sellable batches: stock per medicine, and which batches it sits in
        List<Batch> sellable = mongo.find(query(where("branchId").is(branchId).and("status").is("ACTIVE")
                .and("expiryDate").gt(today).and("qtyAvailable").gt(0)), Batch.class);
        Map<String, Integer> stock = new HashMap<>();
        Map<String, String> batchMedicine = new HashMap<>();
        for (Batch b : sellable) {
            if (b.getMedicineId() == null) continue;
            stock.merge(b.getMedicineId(), b.getQtyAvailable(), Integer::sum);
            batchMedicine.put(b.getId(), b.getMedicineId());
        }
        // units received for those batches (purchases minus purchase returns / voids)
        Map<String, Integer> received = new HashMap<>();
        if (!batchMedicine.isEmpty()) {
            Aggregation agg = newAggregation(
                    match(where("branchId").is(branchId).and("batchId").in(batchMedicine.keySet())
                            .and("type").in("PURCHASE", "PURCHASE_RETURN", "PURCHASE_VOID")),
                    group("batchId").sum("qty").as("qty"));
            for (StockRow r : mongo.aggregate(agg, StockMovement.class, StockRow.class).getMappedResults()) {
                String med = batchMedicine.get(r.getId());
                if (med != null && r.getQty() > 0) received.merge(med, r.getQty(), Integer::sum);
            }
        }
        Set<String> everStocked = new HashSet<>(mongo.findDistinct(
                query(where("branchId").is(branchId)), "medicineId", Batch.class, String.class));
        int pct = Math.max(1, Math.min(100, lowStockPercent));
        return medicines.findAll().stream()
                .filter(Medicine::isActive)
                .map(m -> {
                    int left = stock.getOrDefault(m.getId(), 0);
                    // opening stock may have no purchase record: never treat received as less than what is left
                    int got = Math.max(received.getOrDefault(m.getId(), 0), left);
                    return new LowStockRow(m.getId(), m.getBrandName(), left, m.getReorderLevel(), got);
                })
                .filter(r -> r.stock() <= 0
                        ? everStocked.contains(r.medicineId())
                        : (r.reorderLevel() > 0 && r.stock() < r.reorderLevel())
                          || (r.received() > 0 && r.stock() * 100L <= (long) r.received() * pct))
                .sorted(Comparator.comparingInt(LowStockRow::stock)).toList();
    }

    /** Batches with stock. days != null -> only those expiring within N days (expired ones included). */
    public List<BatchView> batches(String medicineId, Integer days) {
        Criteria c = where("branchId").is(BranchContext.requireBranchId()).and("qtyAvailable").gt(0);
        if (medicineId != null && !medicineId.isBlank()) c.and("medicineId").is(medicineId);
        if (days != null) c.and("expiryDate").lte(LocalDate.now(IST).plusDays(days));
        List<Batch> list = mongo.find(query(c).with(Sort.by("expiryDate")).limit(300), Batch.class);
        Map<String, Medicine> meds = medicines.findAllById(list.stream().map(Batch::getMedicineId).distinct().toList())
                .stream().collect(Collectors.toMap(Medicine::getId, m -> m));
        return list.stream().map(b -> {
            Medicine m = meds.get(b.getMedicineId());
            return new BatchView(b.getId(), b.getMedicineId(), m == null ? "?" : m.getBrandName(), b.getBatchNo(),
                    b.getMfgDate(), b.getExpiryDate(), b.getMrp(), b.getPurchaseRate(), b.getQtyAvailable(),
                    m == null ? 1 : m.getUnitsPerPack(), b.getStatus());
        }).toList();
    }

    @Transactional
    public void adjust(AdjustRequest r) {
        if (r.qtyDelta() == 0) throw ApiException.bad("Quantity change cannot be zero");
        assertPeriodOpen(LocalDate.now(IST));
        var q = where("id").is(r.batchId()).and("branchId").is(BranchContext.requireBranchId());
        if (r.qtyDelta() < 0) q = q.and("qtyAvailable").gte(-r.qtyDelta());
        Batch b = mongo.findAndModify(query(q), new Update().inc("qtyAvailable", r.qtyDelta()),
                FindAndModifyOptions.options().returnNew(true), Batch.class);
        if (b == null) throw ApiException.bad("Batch not found or not enough stock for this reduction");
        mongo.insert(StockMovement.builder().branchId(BranchContext.requireBranchId())
                .batchId(b.getId()).medicineId(b.getMedicineId()).type("ADJUSTMENT")
                .qty(r.qtyDelta()).refType("ADJUSTMENT").reason(r.reason()).at(LocalDateTime.now())
                .by(AuditService.currentUser()).build());
        audit.log("ADJUST_STOCK", "Batch", b.getId(), r.qtyDelta() + " units: " + r.reason());
    }

    /** Fills in an expiry that was not on the supplier bill, in the stock and in that bill. A known expiry is not changed here. */
    @Transactional
    public void addMissingExpiry(String batchId, LocalDate expiry) {
        String branchId = BranchContext.requireBranchId();
        if (expiry.getYear() < 2000 || expiry.isAfter(LocalDate.now(IST).plusYears(15)))
            throw ApiException.bad("Check the year of the expiry date.");
        Batch batch = mongo.findAndModify(query(where("id").is(batchId).and("branchId").is(branchId).and("expiryDate").is(null)),
                new Update().set("expiryDate", expiry), Batch.class);
        if (batch == null) throw ApiException.conflict("The expiry of this batch is already entered. Search for the medicine again.");
        for (Grn grn : grns.findAllByBranchId(branchId)) {
            if (grn.getItems() == null || "VOIDED".equals(grn.getStatus())) continue;
            boolean changed = false;
            for (Grn.Item item : grn.getItems()) {
                if (item.getExpiryDate() != null || !batch.getMedicineId().equals(item.getMedicineId())
                        || !batch.getBatchNo().equals(item.getBatchNo())) continue;
                item.setExpiryDate(expiry);
                changed = true;
            }
            if (changed) grns.save(grn);
        }
        audit.log("BATCH_EXPIRY", "Batch", batchId, batch.getBatchNo() + ": expiry " + expiry + " added");
    }

    public void setStatus(String batchId, String status) {
        if (!BATCH_STATUSES.contains(status)) throw ApiException.bad("Status must be one of " + BATCH_STATUSES);
        var res = mongo.updateFirst(query(where("id").is(batchId)
                .and("branchId").is(BranchContext.requireBranchId())),
                new Update().set("status", status), Batch.class);
        if (res.getMatchedCount() == 0) throw ApiException.notFound("Batch not found");
        audit.log("BATCH_STATUS", "Batch", batchId, status);
    }
}
