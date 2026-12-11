package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.AuditLog;
import com.pharmacy.model.Sale;
import com.pharmacy.repo.Repos.AuditRepository;
import com.pharmacy.repo.Repos.SaleRepository;
import com.pharmacy.web.Dto.SalesAuditInvoice;
import com.pharmacy.web.Dto.SalesAuditReport;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SalesAuditService {
    private final SaleRepository sales;
    private final AuditRepository audit;

    public SalesAuditReport forDay(LocalDate day) {
        if (day == null) throw ApiException.bad("Choose a date for the invoice audit.");
        String branchId = BranchContext.requireBranchId();
        List<Sale> invoices = sales.findAllForBranchAndInvoiceDateRange(
                branchId, day.atStartOfDay(), day.plusDays(1).atStartOfDay());
        List<String> invoiceIds = invoices.stream().map(Sale::getId).toList();
        List<AuditLog> logs = invoiceIds.isEmpty()
                ? List.of()
                : audit.findAllByEntityAndEntityIdInOrderByAtDesc("Sale", invoiceIds);
        Map<String, List<AuditLog>> logsByInvoice = logs.stream()
                .collect(Collectors.groupingBy(AuditLog::getEntityId));

        BigDecimal totalSales = BigDecimal.ZERO;
        long completed = 0;
        long cancelled = 0;
        for (Sale invoice : invoices) {
            if ("COMPLETED".equals(invoice.getStatus())) {
                completed++;
                if (invoice.getGrandTotal() != null) totalSales = totalSales.add(invoice.getGrandTotal());
            } else if ("CANCELLED".equals(invoice.getStatus())) {
                cancelled++;
            }
        }
        List<SalesAuditInvoice> auditedInvoices = invoices.stream()
                .map(invoice -> new SalesAuditInvoice(invoice, logsByInvoice.getOrDefault(invoice.getId(), List.of())))
                .toList();
        return new SalesAuditReport(day, invoices.size(), completed, cancelled, totalSales, auditedInvoices);
    }
}
