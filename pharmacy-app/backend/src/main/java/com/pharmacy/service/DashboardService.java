package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.model.Batch;
import com.pharmacy.model.Sale;
import com.pharmacy.web.Dto.DailySalesReport;
import com.pharmacy.web.Dto.DashboardResponse;
import com.pharmacy.web.Dto.PaymentModeReport;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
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
        LocalDate today = LocalDate.now(InventoryService.IST);
        LocalDate firstDay = today.minusDays(6);
        LocalDateTime start = firstDay.atStartOfDay();
        LocalDateTime end = today.plusDays(1).atStartOfDay();
        String branchId = BranchContext.requireBranchId();
        Query salesQuery = query(where("branchId").is(branchId)
                .and("invoiceDate").gte(start).lt(end).and("status").is("COMPLETED"));
        salesQuery.fields().include("invoiceDate").include("grandTotal").include("paymentMode");
        List<Sale> sales = mongo.find(salesQuery, Sale.class);

        Map<LocalDate, BigDecimal> salesByDay = new LinkedHashMap<>();
        Map<LocalDate, Integer> billsByDay = new LinkedHashMap<>();
        for (LocalDate day = firstDay; !day.isAfter(today); day = day.plusDays(1)) {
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
        return new DashboardResponse(salesByDay.get(today), billsByDay.get(today), soon, expired,
                inventory.lowStock(), salesTrend, paymentBreakdown, purchases.reportTotals());
    }
}
