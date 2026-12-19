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

    private static double margin(BigDecimal profit, BigDecimal sales) {
        return sales.signum() == 0 ? 0 : profit.multiply(BigDecimal.valueOf(100)).divide(sales, 1, RoundingMode.HALF_UP).doubleValue();
    }
}
