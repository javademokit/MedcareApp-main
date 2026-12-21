package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Batch;
import com.pharmacy.model.Sale;
import com.pharmacy.model.Supplier;
import com.pharmacy.repo.Repos.SupplierRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * Supplier Sell Catalog: every medicine line sold on customer invoices, matched to the supplier
 * the medicine was bought from. Read-only: it never changes bills, stock or purchases.
 */
@Service
@RequiredArgsConstructor
public class SupplierCatalogService {
    /** Lines whose batch has no supplier (for example opening stock). */
    public static final String NO_SUPPLIER = "NONE";
    private static final int MAX_RANGE_DAYS = 366;

    private final MongoTemplate mongo;
    private final SupplierRepository suppliers;
    private final PharmacyProfileService profile;

    /** One medicine line of a customer invoice. Columns match the Customer Invoices page. */
    public record SoldLine(String saleId, String invoiceNo, LocalDateTime invoiceDate, String supplierId, String supplierName,
                           String medicineId, String medicineName, String batchNo, LocalDate expiryDate, String hsn,
                           int qty, BigDecimal mrp, BigDecimal discountAmount, BigDecimal discountPercent,
                           BigDecimal gstPercent, BigDecimal amount) {}
    public record SoldLinesResponse(LocalDate from, LocalDate to, long totalUnits, BigDecimal totalAmount, List<SoldLine> lines) {}

    /**
     * Medicine lines of completed customer invoices in the date range, latest invoice first.
     * supplierIds empty or null = all suppliers.
     */
    public SoldLinesResponse soldLines(Collection<String> supplierIds, LocalDate from, LocalDate to) {
        String branchId = BranchContext.requireBranchId();
        LocalDate[] range = range(from, to);
        Set<String> wanted = new HashSet<>();
        if (supplierIds != null) for (String id : supplierIds) if (id != null && !id.isBlank()) wanted.add(id.trim());

        List<Sale> sales = mongo.find(query(where("branchId").is(branchId).and("status").is("COMPLETED")
                .and("invoiceDate").gte(range[0].atStartOfDay()).lt(range[1].plusDays(1).atStartOfDay())), Sale.class);

        // older bills may not carry supplierId on the line: look it up from the batch
        Set<String> missing = new HashSet<>();
        for (Sale s : sales) if (s.getItems() != null) for (Sale.Line l : s.getItems())
            if (!l.isManual() && l.getMedicineId() != null && l.getSupplierId() == null && l.getBatchId() != null) missing.add(l.getBatchId());
        Map<String, String> batchSupplier = new HashMap<>();
        if (!missing.isEmpty()) for (Batch b : mongo.find(query(where("id").in(missing)), Batch.class))
            if (b.getSupplierId() != null) batchSupplier.put(b.getId(), b.getSupplierId());

        List<Sale.Line> picked = new ArrayList<>();
        List<Sale> pickedSale = new ArrayList<>();
        List<String> pickedSupplier = new ArrayList<>();
        for (Sale s : sales) {
            if (s.getItems() == null) continue;
            for (Sale.Line l : s.getItems()) {
                if (l.isManual() || l.getMedicineId() == null) continue;
                String sid = l.getSupplierId() != null ? l.getSupplierId() : batchSupplier.get(l.getBatchId());
                if (sid == null) sid = NO_SUPPLIER;
                if (!wanted.isEmpty() && !wanted.contains(sid)) continue;
                picked.add(l); pickedSale.add(s); pickedSupplier.add(sid);
            }
        }
        Map<String, String> names = new HashMap<>();
        Set<String> ids = new HashSet<>(pickedSupplier);
        ids.remove(NO_SUPPLIER);
        if (!ids.isEmpty()) for (Supplier sp : suppliers.findAllById(ids)) names.put(sp.getId(), sp.getName());

        List<SoldLine> lines = new ArrayList<>();
        long units = 0; BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < picked.size(); i++) {
            Sale.Line l = picked.get(i); Sale s = pickedSale.get(i); String sid = pickedSupplier.get(i);
            String sname = NO_SUPPLIER.equals(sid) ? "No supplier (opening stock)" : names.getOrDefault(sid, "Unknown supplier");
            lines.add(new SoldLine(s.getId(), s.getInvoiceNo(), s.getInvoiceDate(), sid, sname, l.getMedicineId(), l.getName(),
                    l.getBatchNo(), l.getExpiryDate(), l.getHsn(), l.getQty(), l.getMrp(),
                    l.getDiscountAmount(), l.getDiscountPercent(), l.getGstPercent(), l.getTotal()));
            units += l.getQty();
            if (l.getTotal() != null) total = total.add(l.getTotal());
        }
        lines.sort(Comparator.comparing(SoldLine::invoiceDate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(SoldLine::invoiceNo, Comparator.nullsLast(Comparator.reverseOrder())));
        return new SoldLinesResponse(range[0], range[1], units, total.setScale(2, RoundingMode.HALF_UP), lines);
    }

    /** Same rows as the screen (supplier filter, dates and search box), as Excel. */
    public byte[] exportExcel(Collection<String> supplierIds, LocalDate from, LocalDate to, String search) {
        return SupplierSalesExport.excel(filtered(supplierIds, from, to, search), meta(supplierIds, search));
    }

    /** Same rows as the screen (supplier filter, dates and search box), as PDF. */
    public byte[] exportPdf(Collection<String> supplierIds, LocalDate from, LocalDate to, String search) {
        return SupplierSalesExport.pdf(filtered(supplierIds, from, to, search), meta(supplierIds, search));
    }

    private SoldLinesResponse filtered(Collection<String> supplierIds, LocalDate from, LocalDate to, String search) {
        SoldLinesResponse all = soldLines(supplierIds, from, to);
        String term = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        if (term.isEmpty()) return all;
        List<SoldLine> lines = all.lines().stream().filter(l -> (String.join(" ",
                Objects.toString(l.medicineName(), ""), Objects.toString(l.batchNo(), ""),
                Objects.toString(l.invoiceNo(), ""), Objects.toString(l.supplierName(), ""))).toLowerCase(Locale.ROOT).contains(term)).toList();
        long units = lines.stream().mapToLong(SoldLine::qty).sum();
        BigDecimal total = lines.stream().map(SoldLine::amount).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new SoldLinesResponse(all.from(), all.to(), units, total.setScale(2, RoundingMode.HALF_UP), lines);
    }

    private SupplierSalesExport.Meta meta(Collection<String> supplierIds, String search) {
        String label = "All suppliers";
        Set<String> ids = new LinkedHashSet<>();
        if (supplierIds != null) for (String id : supplierIds) if (id != null && !id.isBlank()) ids.add(id.trim());
        if (!ids.isEmpty()) {
            List<String> names = new ArrayList<>();
            Map<String, String> byId = new HashMap<>();
            for (Supplier sp : suppliers.findAllById(ids)) byId.put(sp.getId(), sp.getName());
            for (String id : ids) names.add(NO_SUPPLIER.equals(id) ? "No supplier (opening stock)" : byId.getOrDefault(id, "Unknown supplier"));
            label = String.join(", ", names);
        }
        String pharmacy = null;
        try { pharmacy = profile.get().pharmacyName(); } catch (RuntimeException ignored) { /* header line is optional */ }
        return new SupplierSalesExport.Meta(pharmacy, label, search);
    }

    private static LocalDate[] range(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(InventoryService.IST);
        LocalDate t = to == null ? today : to;
        LocalDate f = from == null ? t : from;
        if (f.isAfter(t)) throw ApiException.bad("From date must be on or before To date.");
        if (ChronoUnit.DAYS.between(f, t) > MAX_RANGE_DAYS) throw ApiException.bad("Choose a range of at most one year.");
        return new LocalDate[]{f, t};
    }
}
