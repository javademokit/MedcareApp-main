package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.model.AuditLog;
import com.pharmacy.model.Sale;
import com.pharmacy.repo.Repos.AuditRepository;
import com.pharmacy.repo.Repos.SaleRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SalesAuditServiceTest {
    @Mock private SaleRepository sales;
    @Mock private AuditRepository audits;

    @BeforeEach
    void setUp() {
        BranchContextTestSupport.setBranch("branch-1");
    }

    @AfterEach
    void tearDown() {
        BranchContextTestSupport.clear();
    }

    @Test
    void returnsBranchDailyInvoicesLogsAndCompletedSalesTotal() {
        LocalDate day = LocalDate.of(2026, 12, 11);
        Sale completed = Sale.builder().id("sale-1").status("COMPLETED")
                .grandTotal(new BigDecimal("125.50")).build();
        Sale cancelled = Sale.builder().id("sale-2").status("CANCELLED")
                .grandTotal(new BigDecimal("20.00")).build();
        AuditLog log = AuditLog.builder().id("log-1").entityId("sale-1").action("SALE")
                .user("cashier").details("Invoice created").build();
        when(sales.findAllForBranchAndInvoiceDateRange(
                "branch-1", day.atStartOfDay(), day.plusDays(1).atStartOfDay()))
                .thenReturn(List.of(completed, cancelled));
        when(audits.findAllByEntityAndEntityIdInOrderByAtDesc(eq("Sale"), anyCollection()))
                .thenReturn(List.of(log));

        var report = new SalesAuditService(sales, audits).forDay(day);

        assertEquals(day, report.date());
        assertEquals(2, report.invoiceCount());
        assertEquals(1, report.completedCount());
        assertEquals(1, report.cancelledCount());
        assertEquals(new BigDecimal("125.50"), report.totalSales());
        assertEquals(List.of(log), report.invoices().get(0).auditLogs());
        verify(sales).findAllForBranchAndInvoiceDateRange(
                "branch-1", day.atStartOfDay(), day.plusDays(1).atStartOfDay());
    }
}
