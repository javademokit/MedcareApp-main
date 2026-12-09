package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.pharmacy.model.Batch;
import com.pharmacy.model.Sale;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

@ExtendWith(MockitoExtension.class)
class DashboardServiceTest {
    @Mock private MongoTemplate mongo;
    @Mock private InventoryService inventory;
    @Mock private PurchaseService purchases;
    private DashboardService service;

    @BeforeEach
    void setUp() {
        service = new DashboardService(mongo, inventory, purchases);
        BranchContextTestSupport.setBranch("branch-1");
    }

    @AfterEach
    void clearBranch() {
        BranchContextTestSupport.clear();
    }

    @Test
    void reportsSevenDaysOfCompletedSalesAndPaymentMix() {
        LocalDate today = LocalDate.now(InventoryService.IST);
        Sale firstToday = sale(today.atTime(10, 0), "12.50", "CASH");
        Sale secondToday = sale(today.atTime(11, 0), "7.50", "CASH");
        Sale yesterday = sale(today.minusDays(1).atTime(16, 0), "50.00", "UPI");
        when(mongo.find(any(Query.class), eq(Sale.class))).thenReturn(List.of(firstToday, secondToday, yesterday));
        when(mongo.count(any(Query.class), eq(Batch.class))).thenReturn(0L);
        when(inventory.lowStock()).thenReturn(List.of());

        var result = service.summary();

        assertEquals(new BigDecimal("20.00"), result.todaySales());
        assertEquals(2, result.todayBills());
        assertEquals(7, result.salesTrend().size());
        assertEquals(today.minusDays(6), result.salesTrend().get(0).date());
        assertEquals(new BigDecimal("50.00"), result.salesTrend().get(5).sales());
        assertEquals(1, result.salesTrend().get(5).bills());
        assertEquals(new BigDecimal("20.00"), result.salesTrend().get(6).sales());
        assertEquals(2, result.salesTrend().get(6).bills());
        assertEquals("UPI", result.paymentBreakdown().get(0).paymentMode());
        assertEquals(new BigDecimal("50.00"), result.paymentBreakdown().get(0).sales());
        assertEquals("CASH", result.paymentBreakdown().get(1).paymentMode());
        assertEquals(2, result.paymentBreakdown().get(1).bills());
    }

    private Sale sale(LocalDateTime date, String total, String paymentMode) {
        return Sale.builder().invoiceDate(date).grandTotal(new BigDecimal(total)).paymentMode(paymentMode).build();
    }
}
