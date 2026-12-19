package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.model.Batch;
import com.pharmacy.model.Sale;
import com.pharmacy.web.Dto.DailySalesReport;
import com.pharmacy.web.Dto.DashboardResponse;
import com.pharmacy.web.Dto.PaymentModeReport;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DashboardService {
    private final MongoTemplate mongo;
    private final InventoryService inventory;
    private final PurchaseService purchases;

    public DashboardResponse summary() {
        return summary(null, null);
    }

    /** Dashboard for an inclusive date range; defaults to the last 7 days, at most 366 days. */
    public DashboardResponse summary(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(InventoryService.IST);
        LocalDate lastDay = to == null ? today : to;
        LocalDate firstDay = from == null ? lastDay.minusDays(6) : from;
        if (firstDay.isAfter(lastDay)) { LocalDate swap = firstDay; firstDay = lastDay; lastDay = swap; }
        if (firstDay.plusDays(366).isBefore(lastDay)) firstDay = lastDay.minusDays(365);
        LocalDateTime start = firstDay.atStartOfDay();
        LocalDateTime end = lastDay.plusDays(1).atStartOfDay();
        String branchId = BranchContext.requireBranchId();
        Query salesQuery = query(where("branchId").is(branchId)
                .and("invoiceDate").gte(start).lt(end).and("status").is("COMPLETED"));
        salesQuery.fields().include("invoiceDate").include("grandTotal").include("paymentMode").include("items");
        List<Sale> sales = mongo.find(salesQuery, Sale.class);

        Map<LocalDate, BigDecimal> salesByDay = new LinkedHashMap<>();
        Map<LocalDate, Integer> billsByDay = new LinkedHashMap<>();
        for (LocalDate day = firstDay; !day.isAfter(lastDay); day = day.plusDays(1)) {
            salesByDay.put(day, BigDecimal.ZERO);
            billsByDay.put(day, 0);
        }
        Map<String, PaymentModeReport> payments = new LinkedHashMap<>();
        for (Sale sale : sales) {
            LocalDate saleDay = sale.getInvoiceDate().toLocalDate();
            BigDecimal amount = sale.getGrandTotal();
            salesByDay.compute(saleDay, (day, total) -> total.add(amount));
            billsByDay.compute(saleDay, (day, count) -> count + 1);

            String mode = sale.getPaymentMode() == null || sale.getPaymentMode().isBlank()
                    ? "OTHER" : sale.getPaymentMode();
            PaymentModeReport previous = payments.get(mode);
            payments.put(mode, previous == null
                    ? new PaymentModeReport(mode, amount, 1)
                    : new PaymentModeReport(mode, previous.sales().add(amount), previous.bills() + 1));
        }
        List<DailySalesReport> salesTrend = new ArrayList<>();
        salesByDay.forEach((day, total) -> salesTrend.add(new DailySalesReport(day, total, billsByDay.get(day))));
        List<PaymentModeReport> paymentBreakdown = payments.values().stream()
                .sorted(Comparator.comparing(PaymentModeReport::sales).reversed()
                        .thenComparing(PaymentModeReport::paymentMode))
                .toList();

        long expired = mongo.count(query(where("branchId").is(branchId)
                .and("qtyAvailable").gt(0).and("expiryDate").lte(today)), Batch.class);
        long soon = mongo.count(query(where("branchId").is(branchId)
                .and("qtyAvailable").gt(0).and("expiryDate").gt(today).lte(today.plusDays(90))), Batch.class);
        PurchaseService.RangeTotals purchaseRange = purchases.rangeTotals(firstDay, lastDay);
        BigDecimal cost = costOfGoodsSold(sales, branchId);
        // Profit is measured before GST: sales excluding GST minus the cost of the medicines sold.
        BigDecimal salesExGst = BigDecimal.ZERO;
        for (Sale sale : sales) {
            if (sale.getItems() == null) continue;
            for (Sale.Line line : sale.getItems()) {
                BigDecimal amount = line.getTaxable() != null ? line.getTaxable() : line.getTotal();
                if (amount != null) salesExGst = salesExGst.add(amount);
            }
        }
        salesExGst = salesExGst.setScale(2, RoundingMode.HALF_UP);
        BigDecimal profit = salesExGst.subtract(cost).setScale(2, RoundingMode.HALF_UP);
        return new DashboardResponse(salesByDay.getOrDefault(today, BigDecimal.ZERO), billsByDay.getOrDefault(today, 0), soon, expired,
                inventory.lowStock(), salesTrend, paymentBreakdown, purchases.reportTotals(),
                cost, profit, purchaseRange.total(), purchaseRange.invoices(), salesExGst);
    }

    /** Cost price of the medicines sold: quantity sold x the batch's per-unit purchase cost. */
    private BigDecimal costOfGoodsSold(List<Sale> sales, String branchId) {
        Set<String> batchIds = new HashSet<>();
        for (Sale sale : sales) {
            if (sale.getItems() == null) continue;
            for (Sale.Line line : sale.getItems()) if (line.getBatchId() != null) batchIds.add(line.getBatchId());
        }
        Map<String, BigDecimal> unitCost = new LinkedHashMap<>();
        if (!batchIds.isEmpty()) {
            for (Batch batch : mongo.find(query(where("branchId").is(branchId).and("id").in(batchIds)), Batch.class)) {
                BigDecimal cost = batch.getEffectiveUnitCost() != null ? batch.getEffectiveUnitCost() : batch.getPurchaseRate();
                if (cost != null) unitCost.put(batch.getId(), cost);
            }
        }
        BigDecimal total = BigDecimal.ZERO;
        for (Sale sale : sales) {
            if (sale.getItems() == null) continue;
            for (Sale.Line line : sale.getItems()) {
                BigDecimal cost = unitCost.get(line.getBatchId());
                if (cost != null) total = total.add(cost.multiply(BigDecimal.valueOf(line.getQty())));
            }
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }
}
