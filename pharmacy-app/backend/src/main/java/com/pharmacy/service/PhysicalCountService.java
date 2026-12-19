package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Batch;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.PhysicalCount;
import com.pharmacy.repo.Repos.MedicineRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/** Physical stock counts that the audit compares with system stock. */
@Service
@RequiredArgsConstructor
public class PhysicalCountService {
    public record SheetRow(String batchId, String medicineId, String medicineName, String batchNo,
                           LocalDate expiryDate, int systemQty) {}
    public record SheetPage(List<SheetRow> rows, long total, int page, int pageSize) {}
    public record LineReq(String batchId, int countedQty) {}
    public record CountReq(LocalDate countDate, String notes, List<LineReq> lines) {}

    private final MongoTemplate mongo;
    private final MedicineRepository medicines;
    private final AuditService audit;

    public SheetPage sheet(String q, int page, int pageSize) {
        String branchId = BranchContext.requireBranchId();
        Map<String, Medicine> meds = new HashMap<>();
        for (Medicine m : medicines.findAll()) meds.put(m.getId(), m);
        String needle = q == null ? "" : q.trim().toLowerCase();
        List<SheetRow> all = new ArrayList<>();
        for (Batch b : mongo.find(query(where("branchId").is(branchId)).with(Sort.by("expiryDate")), Batch.class)) {
            Medicine m = meds.get(b.getMedicineId());
            String name = m == null ? "Medicine" : m.getBrandName();
            if (!needle.isEmpty() && !(name.toLowerCase().contains(needle)
                    || (b.getBatchNo() != null && b.getBatchNo().toLowerCase().contains(needle)))) continue;
            all.add(new SheetRow(b.getId(), b.getMedicineId(), name, b.getBatchNo(), b.getExpiryDate(), b.getQtyAvailable()));
        }
        all.sort((x, y) -> x.medicineName().compareToIgnoreCase(y.medicineName()));
        int size = Math.max(1, Math.min(pageSize, 200));
        int from = Math.min(Math.max(0, page) * size, all.size());
        return new SheetPage(all.subList(from, Math.min(from + size, all.size())), all.size(), page, size);
    }

    public PhysicalCount save(CountReq r) {
        String branchId = BranchContext.requireBranchId();
        LocalDate today = LocalDate.now(InventoryService.IST);
        LocalDate date = r.countDate() == null ? today : r.countDate();
        if (date.isAfter(today)) throw ApiException.bad("Count date cannot be in the future.");
        if (r.lines() == null || r.lines().isEmpty()) throw ApiException.bad("Enter the counted quantity for at least one batch.");
        List<PhysicalCount.Line> lines = new ArrayList<>();
        for (LineReq l : r.lines()) {
            if (l.countedQty() < 0) throw ApiException.bad("Counted quantity cannot be negative.");
            Batch b = mongo.findOne(query(where("id").is(l.batchId()).and("branchId").is(branchId)), Batch.class);
            if (b == null) throw ApiException.bad("A counted batch was not found.");
            Medicine m = medicines.findById(b.getMedicineId()).orElse(null);
            lines.add(PhysicalCount.Line.builder().batchId(b.getId()).medicineId(b.getMedicineId())
                    .medicineName(m == null ? "Medicine" : m.getBrandName()).batchNo(b.getBatchNo()).countedQty(l.countedQty()).build());
        }
        PhysicalCount saved = mongo.insert(PhysicalCount.builder().branchId(branchId).countDate(date)
                .notes(r.notes() == null ? null : r.notes().trim()).lines(lines)
                .createdBy(AuditService.currentUser()).createdAt(LocalDateTime.now(InventoryService.IST)).build());
        audit.log("PHYSICAL_COUNT", "PhysicalCount", saved.getId(), date + " / " + lines.size() + " batches");
        return saved;
    }

    public List<PhysicalCount> list() {
        return mongo.find(query(where("branchId").is(BranchContext.requireBranchId()))
                .with(Sort.by(Sort.Direction.DESC, "countDate", "createdAt")).limit(50), PhysicalCount.class);
    }
}
