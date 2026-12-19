package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.model.Batch;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Sale;
import com.pharmacy.model.Supplier;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * Supplier-wise sales and profit for a date range.
 * Profit = sales excluding GST - cost of the medicines sold (quantity x the batch's per-unit purchase cost).
 * GST is left out of both sides because it is collected for, and paid to, the government.
 */
@Service
@RequiredArgsConstructor
public class SupplierDashboardService {
    private static final String UNASSIGNED = "UNASSIGNED";
    private final MongoTemplate mongo;

    public record TopMedicine(String name, long units, BigDecimal sales, BigDecimal profit) {}

    public record SupplierRow(String supplierId, String name, BigDecimal salesExGst, BigDecimal salesInclGst,
                              BigDecimal cost, BigDecimal profit, double marginPercent, long unitsSold,
                              int medicinesSold, int medicinesPurchased, int bills, BigDecimal purchased,
                              int purchaseInvoices, List<TopMedicine> topMedicines) {}

    public record DayRow(LocalDate date, BigDecimal sales, BigDecimal profit) {}

    public record Totals(BigDecimal salesExGst, BigDecimal salesInclGst, BigDecimal cost, BigDecimal profit,
                         double marginPercent, long unitsSold, int medicinesSold, int bills,
                         BigDecimal purchased, int purchaseInvoices, int activeSuppliers, int linesWithoutCost) {}

    public record Response(LocalDate from, LocalDate to, Totals totals, List<SupplierRow> suppliers,
                           List<DayRow> trend) {}

    private static final class MedAcc {
        String name; long units; BigDecimal sales = BigDecimal.ZERO; BigDecimal profit = BigDecimal.ZERO;
    }

    private static final class Acc {
        String id; String name;
        BigDecimal salesEx = BigDecimal.ZERO, salesIncl = BigDecimal.ZERO, cost = BigDecimal.ZERO;
        BigDecimal purchased = BigDecimal.ZERO;
        long units; int purchaseInvoices;
        Set<String> medicinesSold = new HashSet<>(), medicinesBought = new HashSet<>(), bills = new HashSet<>();
        Map<String, MedAcc> meds = new HashMap<>();
        Acc(String id, String name) { this.id = id; this.name = name; }
    }

    public Response summary(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(InventoryService.IST);
        LocalDate last = to == null ? today : to;
        LocalDate first = from == null ? last.minusDays(29) : from;
        if (first.isAfter(last)) { LocalDate swap = first; first = last; last = swap; }
        if (first.plusDays(366).isBefore(last)) first = last.minusDays(365);
        String branchId = BranchContext.requireBranchId();

        List<Sale> sales = mongo.find(query(where("branchId").is(branchId).and("status").is("COMPLETED")
                .and("invoiceDate").gte(first.atStartOfDay()).lt(last.plusDays(1).atStartOfDay())), Sale.class);
        List<Grn> grns = mongo.find(query(where("branchId").is(branchId).and("status").ne("VOIDED")
                .and("invoiceDate").gte(first).lte(last)), Grn.class);

        Set<String> batchIds = new HashSet<>();
        for (Sale sale : sales) if (sale.getItems() != null)
            for (Sale.Line line : sale.getItems()) if (line.getBatchId() != null) batchIds.add(line.getBatchId());
        Map<String, Batch> batches = new HashMap<>();
        if (!batchIds.isEmpty())
            for (Batch batch : mongo.find(query(where("id").in(batchIds)), Batch.class)) batches.put(batch.getId(), batch);

        Map<String, Acc> suppliers = new LinkedHashMap<>();
        Map<LocalDate, BigDecimal[]> days = new LinkedHashMap<>();
        for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) days.put(d, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
        int linesWithoutCost = 0;

        for (Sale sale : sales) {
            if (sale.getItems() == null) continue;
            LocalDate day = sale.getInvoiceDate().toLocalDate();
            for (Sale.Line line : sale.getItems()) {
                Batch batch = line.getBatchId() == null ? null : batches.get(line.getBatchId());
                String supplierId = line.getSupplierId() != null ? line.getSupplierId()
                        : batch != null && batch.getSupplierId() != null ? batch.getSupplierId() : UNASSIGNED;
                Acc acc = suppliers.computeIfAbsent(supplierId, id -> new Acc(id, null));
                BigDecimal unitCost = batch == null ? null
                        : batch.getEffectiveUnitCost() != null ? batch.getEffectiveUnitCost() : batch.getPurchaseRate();
                BigDecimal lineCost = BigDecimal.ZERO;
                if (unitCost != null) lineCost = unitCost.multiply(BigDecimal.valueOf(line.getQty()));
                else linesWithoutCost++;
                BigDecimal lineEx = line.getTaxable() != null ? line.getTaxable()
                        : line.getTotal() != null ? line.getTotal() : BigDecimal.ZERO;
                BigDecimal lineIncl = line.getTotal() != null ? line.getTotal() : lineEx;
                acc.salesEx = acc.salesEx.add(lineEx);
                acc.salesIncl = acc.salesIncl.add(lineIncl);
                acc.cost = acc.cost.add(lineCost);
                acc.units += line.getQty();
                if (line.getMedicineId() != null) acc.medicinesSold.add(line.getMedicineId());
                acc.bills.add(sale.getId());
                String medKey = line.getMedicineId() != null ? line.getMedicineId() : String.valueOf(line.getName());
                MedAcc med = acc.meds.computeIfAbsent(medKey, k -> new MedAcc());
                med.name = line.getName() == null ? "Medicine" : line.getName();
                med.units += line.getQty();
                med.sales = med.sales.add(lineEx);
                med.profit = med.profit.add(lineEx.subtract(lineCost));
                BigDecimal[] bucket = days.get(day);
                if (bucket != null) { bucket[0] = bucket[0].add(lineEx); bucket[1] = bucket[1].add(lineEx.subtract(lineCost)); }
            }
        }
        for (Grn grn : grns) {
            String supplierId = grn.getSupplierId() == null ? UNASSIGNED : grn.getSupplierId();
            Acc acc = suppliers.computeIfAbsent(supplierId, id -> new Acc(id, null));
            if (acc.name == null) acc.name = grn.getSupplierName();
            acc.purchaseInvoices++;
            acc.purchased = acc.purchased.add(grn.getTotal() == null ? BigDecimal.ZERO : grn.getTotal());
            if (grn.getItems() != null) for (Grn.Item item : grn.getItems())
                if (item.getMedicineId() != null) acc.medicinesBought.add(item.getMedicineId());
        }
        List<String> unnamed = suppliers.values().stream().filter(a -> a.name == null && !UNASSIGNED.equals(a.id))
                .map(a -> a.id).toList();
        if (!unnamed.isEmpty())
            for (Supplier s : mongo.find(query(where("id").in(unnamed)), Supplier.class)) suppliers.get(s.getId()).name = s.getName();

        List<SupplierRow> rows = new ArrayList<>();
        Set<String> allSoldMeds = new HashSet<>(), allBills = new HashSet<>();
        BigDecimal tEx = BigDecimal.ZERO, tIncl = BigDecimal.ZERO, tCost = BigDecimal.ZERO, tBought = BigDecimal.ZERO;
        long tUnits = 0; int tInvoices = 0;
        for (Acc a : suppliers.values()) {
            BigDecimal profit = a.salesEx.subtract(a.cost);
            List<TopMedicine> top = a.meds.values().stream()
                    .sorted(Comparator.comparing((MedAcc m) -> m.profit).reversed()).limit(5)
                    .map(m -> new TopMedicine(m.name, m.units, m.sales.setScale(2, RoundingMode.HALF_UP),
                            m.profit.setScale(2, RoundingMode.HALF_UP))).toList();
            rows.add(new SupplierRow(a.id, a.name == null ? (UNASSIGNED.equals(a.id) ? "Unassigned supplier" : "Supplier") : a.name,
                    a.salesEx.setScale(2, RoundingMode.HALF_UP), a.salesIncl.setScale(2, RoundingMode.HALF_UP),
                    a.cost.setScale(2, RoundingMode.HALF_UP), profit.setScale(2, RoundingMode.HALF_UP),
                    margin(profit, a.salesEx), a.units, a.medicinesSold.size(), a.medicinesBought.size(), a.bills.size(),
                    a.purchased.setScale(2, RoundingMode.HALF_UP), a.purchaseInvoices, top));
            allSoldMeds.addAll(a.medicinesSold); allBills.addAll(a.bills);
            tEx = tEx.add(a.salesEx); tIncl = tIncl.add(a.salesIncl); tCost = tCost.add(a.cost);
            tBought = tBought.add(a.purchased); tUnits += a.units; tInvoices += a.purchaseInvoices;
        }
        rows.sort(Comparator.comparing(SupplierRow::profit).reversed());
        BigDecimal tProfit = tEx.subtract(tCost);
        int active = (int) rows.stream().filter(r -> r.salesExGst().signum() > 0 || r.purchaseInvoices() > 0).count();
        Totals totals = new Totals(tEx.setScale(2, RoundingMode.HALF_UP), tIncl.setScale(2, RoundingMode.HALF_UP),
                tCost.setScale(2, RoundingMode.HALF_UP), tProfit.setScale(2, RoundingMode.HALF_UP), margin(tProfit, tEx),
                tUnits, allSoldMeds.size(), allBills.size(), tBought.setScale(2, RoundingMode.HALF_UP), tInvoices,
                active, linesWithoutCost);
        List<DayRow> trend = new ArrayList<>();
        days.forEach((d, v) -> trend.add(new DayRow(d, v[0].setScale(2, RoundingMode.HALF_UP), v[1].setScale(2, RoundingMode.HALF_UP))));
        return new Response(first, last, totals, rows, trend);
    }

    // ------------------------------------------------------------------ one supplier
    public record Info(String id, String name, String phone, String email, String gstin, String address, String drugLicenceNo, Boolean active) {}
    public record Kpis(BigDecimal purchased, int invoices, BigDecimal paid, BigDecimal outstanding, BigDecimal overdue,
                       BigDecimal returns, BigDecimal salesExGst, BigDecimal salesInclGst, BigDecimal cost, BigDecimal profit,
                       double marginPercent, long unitsSold, int bills, int medicinesSold, long stockUnits, BigDecimal stockValue,
                       BigDecimal expiredValue, BigDecimal nearExpiryValue, int stockBatches) {}
    public record TrendRow(LocalDate date, BigDecimal purchases, BigDecimal sales, BigDecimal profit) {}
    public record PurchaseRow(String id, LocalDate date, String invoiceNo, BigDecimal total, BigDecimal paid, BigDecimal balance,
                              String status, LocalDate dueDate, int items) {}
    public record SoldRow(String name, long units, BigDecimal sales, BigDecimal profit, long stockLeft) {}
    public record StockRow(String medicine, String batchNo, LocalDate expiry, long qty, BigDecimal unitCost, BigDecimal value,
                           BigDecimal mrp, long daysToExpiry) {}
    public record PaymentRow(LocalDate date, BigDecimal amount, String mode, String reference) {}
    public record Detail(Info supplier, LocalDate from, LocalDate to, Kpis kpis, List<TrendRow> trend, List<PurchaseRow> purchases,
                         List<SoldRow> sold, List<StockRow> stock, List<PaymentRow> payments) {}

    private static BigDecimal z(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
    private static BigDecimal r2(BigDecimal v) { return z(v).setScale(2, RoundingMode.HALF_UP); }

    public Detail detail(String supplierId, LocalDate from, LocalDate to) {
        String branchId = BranchContext.requireBranchId();
        Supplier sup = mongo.findById(supplierId, Supplier.class);
        if (sup == null) throw com.pharmacy.common.ApiException.notFound("Supplier not found.");
        LocalDate today = LocalDate.now(InventoryService.IST);
        LocalDate last = to == null ? today : to;
        LocalDate first = from == null ? last.minusDays(29) : from;
        if (first.isAfter(last)) { LocalDate sw = first; first = last; last = sw; }
        if (first.plusDays(366).isBefore(last)) first = last.minusDays(365);

        // purchases (period) and dues (all time)
        List<Grn> allGrns = mongo.find(query(where("branchId").is(branchId).and("supplierId").is(supplierId)), Grn.class);
        BigDecimal purchased = BigDecimal.ZERO, paidPeriod = BigDecimal.ZERO, outstanding = BigDecimal.ZERO, overdue = BigDecimal.ZERO;
        int invoices = 0;
        Set<String> medsSupplied = new HashSet<>();
        List<PurchaseRow> purchaseRows = new ArrayList<>();
        Map<LocalDate, BigDecimal> purchaseByDay = new HashMap<>();
        for (Grn g : allGrns) {
            boolean active = g.getStatus() == null || "ACTIVE".equals(g.getStatus());
            boolean inRange = g.getInvoiceDate() != null && !g.getInvoiceDate().isBefore(first) && !g.getInvoiceDate().isAfter(last);
            BigDecimal total = z(g.getTotal()), paid = z(g.getAmountPaid());
            if (active) {
                BigDecimal bal = total.subtract(paid);
                if (bal.compareTo(BigDecimal.ONE) > 0) {
                    outstanding = outstanding.add(bal);
                    LocalDate due = g.getDueDate() != null ? g.getDueDate() : (g.getInvoiceDate() == null ? null : g.getInvoiceDate().plusDays(30));
                    if (due != null && due.isBefore(today)) overdue = overdue.add(bal);
                }
            }
            if (inRange) {
                purchaseRows.add(new PurchaseRow(g.getId(), g.getInvoiceDate(), g.getSupplierInvoiceNo(), r2(total), r2(paid), r2(total.subtract(paid)),
                        active ? (g.getPaymentStatus() == null ? "UNPAID" : g.getPaymentStatus()) : "VOIDED", g.getDueDate(),
                        g.getItems() == null ? 0 : g.getItems().size()));
                if (active) {
                    purchased = purchased.add(total); paidPeriod = paidPeriod.add(paid); invoices++;
                    purchaseByDay.merge(g.getInvoiceDate(), total, BigDecimal::add);
                    if (g.getItems() != null) for (Grn.Item it : g.getItems()) if (it.getMedicineId() != null) medsSupplied.add(it.getMedicineId());
                }
            }
        }
        purchaseRows.sort(Comparator.comparing(PurchaseRow::date).reversed());

        BigDecimal returns = BigDecimal.ZERO;
        for (com.pharmacy.model.PurchaseReturn r : mongo.find(query(where("branchId").is(branchId).and("supplierId").is(supplierId)
                .and("returnDate").gte(first).lte(last)), com.pharmacy.model.PurchaseReturn.class)) returns = returns.add(z(r.getTotal()));

        List<PaymentRow> payments = new ArrayList<>();
        for (com.pharmacy.model.SupplierPayment p : mongo.find(query(where("branchId").is(branchId).and("supplierId").is(supplierId)
                .and("paymentDate").gte(first).lte(last)).with(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "paymentDate")),
                com.pharmacy.model.SupplierPayment.class))
            payments.add(new PaymentRow(p.getPaymentDate(), r2(p.getAmount()), p.getMode(), p.getReferenceNo()));

        // stock on hand for this supplier
        List<Batch> myBatches = mongo.find(query(where("branchId").is(branchId).and("supplierId").is(supplierId).and("qtyAvailable").gt(0)), Batch.class);
        Set<String> medIds = new HashSet<>();
        for (Batch b : myBatches) if (b.getMedicineId() != null) medIds.add(b.getMedicineId());
        Map<String, com.pharmacy.model.Medicine> meds = new HashMap<>();

        // sales of this supplier's medicines
        List<Sale> sales = mongo.find(query(where("branchId").is(branchId).and("status").is("COMPLETED")
                .and("invoiceDate").gte(first.atStartOfDay()).lt(last.plusDays(1).atStartOfDay())), Sale.class);
        Set<String> batchIds = new HashSet<>();
        for (Sale sale : sales) if (sale.getItems() != null) for (Sale.Line l : sale.getItems()) if (l.getBatchId() != null) batchIds.add(l.getBatchId());
        Map<String, Batch> soldBatches = new HashMap<>();
        if (!batchIds.isEmpty()) for (Batch b : mongo.find(query(where("id").in(batchIds)), Batch.class)) soldBatches.put(b.getId(), b);
        for (Batch b : soldBatches.values()) if (b.getMedicineId() != null) medIds.add(b.getMedicineId());
        if (!medIds.isEmpty()) for (com.pharmacy.model.Medicine m : mongo.find(query(where("id").in(medIds)), com.pharmacy.model.Medicine.class)) meds.put(m.getId(), m);

        BigDecimal salesEx = BigDecimal.ZERO, salesIncl = BigDecimal.ZERO, cost = BigDecimal.ZERO;
        long units = 0;
        Set<String> billIds = new HashSet<>();
        Map<String, MedAcc> medAcc = new HashMap<>();
        Map<LocalDate, BigDecimal[]> saleByDay = new HashMap<>();
        for (Sale sale : sales) {
            if (sale.getItems() == null) continue;
            LocalDate day = sale.getInvoiceDate().toLocalDate();
            for (Sale.Line l : sale.getItems()) {
                Batch b = l.getBatchId() == null ? null : soldBatches.get(l.getBatchId());
                String sid = l.getSupplierId() != null ? l.getSupplierId() : b != null ? b.getSupplierId() : null;
                if (!supplierId.equals(sid)) continue;
                BigDecimal unitCost = unitCostOf(b, meds);
                BigDecimal lineCost = unitCost == null ? BigDecimal.ZERO : unitCost.multiply(BigDecimal.valueOf(l.getQty()));
                BigDecimal lineEx = l.getTaxable() != null ? l.getTaxable() : z(l.getTotal());
                salesEx = salesEx.add(lineEx); salesIncl = salesIncl.add(l.getTotal() != null ? l.getTotal() : lineEx); cost = cost.add(lineCost);
                units += l.getQty(); billIds.add(sale.getId());
                String key = l.getMedicineId() != null ? l.getMedicineId() : String.valueOf(l.getName());
                MedAcc m = medAcc.computeIfAbsent(key, k -> new MedAcc());
                m.name = l.getName() == null ? "Medicine" : l.getName();
                m.units += l.getQty(); m.sales = m.sales.add(lineEx); m.profit = m.profit.add(lineEx.subtract(lineCost));
                BigDecimal[] d = saleByDay.computeIfAbsent(day, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
                d[0] = d[0].add(lineEx); d[1] = d[1].add(lineEx.subtract(lineCost));
            }
        }
        Map<String, Long> stockLeftByMed = new HashMap<>();
        List<StockRow> stock = new ArrayList<>();
        long stockUnits = 0; BigDecimal stockValue = BigDecimal.ZERO, expired = BigDecimal.ZERO, near = BigDecimal.ZERO;
        for (Batch b : myBatches) {
            BigDecimal uc = unitCostOf(b, meds);
            BigDecimal value = uc == null ? BigDecimal.ZERO : uc.multiply(BigDecimal.valueOf(b.getQtyAvailable()));
            long days = b.getExpiryDate() == null ? 9999 : java.time.temporal.ChronoUnit.DAYS.between(today, b.getExpiryDate());
            com.pharmacy.model.Medicine m = meds.get(b.getMedicineId());
            stock.add(new StockRow(m == null ? "Medicine" : m.getBrandName(), b.getBatchNo(), b.getExpiryDate(), b.getQtyAvailable(),
                    uc == null ? null : uc.setScale(2, RoundingMode.HALF_UP), r2(value), b.getMrp(), days));
            stockUnits += b.getQtyAvailable(); stockValue = stockValue.add(value);
            if (days < 0) expired = expired.add(value); else if (days <= 90) near = near.add(value);
            stockLeftByMed.merge(m == null ? "" : m.getBrandName(), (long) b.getQtyAvailable(), Long::sum);
        }
        stock.sort(Comparator.comparingLong(StockRow::daysToExpiry));
        List<SoldRow> sold = medAcc.values().stream().sorted(Comparator.comparing((MedAcc m) -> m.sales).reversed())
                .map(m -> new SoldRow(m.name, m.units, r2(m.sales), r2(m.profit), stockLeftByMed.getOrDefault(m.name, 0L))).toList();

        List<TrendRow> trend = new ArrayList<>();
        for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
            BigDecimal[] sv = saleByDay.get(d);
            trend.add(new TrendRow(d, r2(purchaseByDay.get(d)), r2(sv == null ? null : sv[0]), r2(sv == null ? null : sv[1])));
        }
        BigDecimal profit = salesEx.subtract(cost);
        Kpis k = new Kpis(r2(purchased), invoices, r2(paidPeriod), r2(outstanding), r2(overdue), r2(returns), r2(salesEx), r2(salesIncl), r2(cost), r2(profit),
                margin(profit, salesEx), units, billIds.size(), medAcc.size(), stockUnits, r2(stockValue), r2(expired), r2(near), myBatches.size());
        return new Detail(new Info(sup.getId(), sup.getName(), sup.getPhone(), sup.getEmail(), sup.getGstin(), sup.getAddress(), sup.getDrugLicenceNo(), sup.getActive()),
                first, last, k, trend, purchaseRows, sold, stock, payments);
    }

    private static BigDecimal unitCostOf(Batch b, Map<String, com.pharmacy.model.Medicine> meds) {
        if (b == null) return null;
        if (b.getEffectiveUnitCost() != null) return b.getEffectiveUnitCost();
        if (b.getPurchaseRate() == null) return null;
        com.pharmacy.model.Medicine m = meds.get(b.getMedicineId());
        int per = m == null || m.getUnitsPerPack() <= 0 ? 1 : m.getUnitsPerPack();
        return b.getPurchaseRate().divide(BigDecimal.valueOf(per), 4, RoundingMode.HALF_UP);
    }

    private static double margin(BigDecimal profit, BigDecimal sales) {
        return sales.signum() == 0 ? 0 : profit.multiply(BigDecimal.valueOf(100)).divide(sales, 1, RoundingMode.HALF_UP).doubleValue();
    }
}
