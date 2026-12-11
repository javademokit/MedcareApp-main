package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.Supplier;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.SupplierOrderDailyReport;
import com.pharmacy.web.Dto.SupplierOrderMonthlyReport;
import com.pharmacy.web.Dto.SupplierOrderOption;
import com.pharmacy.web.Dto.SupplierOrderReport;
import com.pharmacy.web.Dto.SupplierOrderRow;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SupplierOrderService {
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private final GrnRepository grns;
    private final MedicineRepository medicines;
    private final SupplierRepository suppliers;

    public SupplierOrderReport list(LocalDate from, LocalDate to, String supplierId, String search,
                                    int requestedPage, int requestedPageSize) {
        if (from != null && to != null && from.isAfter(to))
            throw ApiException.bad("The start date must not be after the end date.");

        String branchId = BranchContext.requireBranchId();
        int page = Math.max(0, requestedPage);
        int pageSize = Math.min(100, Math.max(25, requestedPageSize <= 0 ? 25 : requestedPageSize));
        String query = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);

        List<Grn> purchases = grns.findAllByBranchId(branchId).stream()
                .filter(purchase -> branchId.equals(purchase.getBranchId()))
                .filter(SupplierOrderService::isActive)
                .filter(purchase -> supplierId == null || supplierId.isBlank()
                        || supplierId.equals(purchase.getSupplierId()))
                .filter(purchase -> withinDates(purchaseDate(purchase), from, to))
                .sorted(Comparator.comparing(this::purchaseDate, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(Grn::getSupplierInvoiceNo, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .toList();

        Map<String, Medicine> medicineById = medicines.findAll().stream()
                .collect(Collectors.toMap(Medicine::getId, medicine -> medicine, (first, ignored) -> first));
        List<SupplierOrderRow> allItems = new ArrayList<>();
        for (Grn purchase : purchases) {
            if (purchase.getItems() == null) continue;
            LocalDate invoiceDate = purchaseDate(purchase);
            for (Grn.Item item : purchase.getItems()) {
                Medicine medicine = medicineById.get(item.getMedicineId());
                SupplierOrderRow row = toRow(purchase, item, medicine, invoiceDate);
                if (matches(row, query)) allItems.add(row);
            }
        }

        Set<String> invoiceIds = allItems.stream().map(SupplierOrderRow::invoiceId).collect(Collectors.toSet());
        Set<String> medicineIds = allItems.stream().map(SupplierOrderRow::medicineId)
                .filter(id -> id != null && !id.isBlank()).collect(Collectors.toSet());
        long totalUnits = allItems.stream().mapToLong(this::stockUnits).sum();
        BigDecimal totalValue = allItems.stream().map(SupplierOrderRow::lineTotal)
                .reduce(ZERO, BigDecimal::add);
        long start = (long) page * pageSize;
        List<SupplierOrderRow> pageItems = start >= allItems.size() ? List.of()
                : allItems.subList((int) start, Math.min(allItems.size(), (int) start + pageSize));

        List<SupplierOrderOption> supplierOptions = suppliers.findAll().stream()
                .map(supplier -> new SupplierOrderOption(supplier.getId(), supplier.getName(), supplier.getGstin()))
                .sorted(Comparator.comparing(SupplierOrderOption::name,
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .toList();

        return new SupplierOrderReport(supplierOptions, pageItems, page, pageSize, allItems.size(),
                invoiceIds.size(), allItems.size(), medicineIds.size(), totalUnits, totalValue,
                dailyReport(allItems), monthlyReport(allItems));
    }

    private SupplierOrderRow toRow(Grn purchase, Grn.Item item, Medicine medicine, LocalDate invoiceDate) {
        int unitsPerPack = medicine == null || medicine.getUnitsPerPack() < 1 ? 1 : medicine.getUnitsPerPack();
        boolean baseUnitQuantity = item.getQty() > 0 || item.getFreeQty() > 0;
        BigDecimal purchaseRate = baseUnitQuantity
                ? value(item.getPurchaseRate(), value(item.getRate()).divide(
                        BigDecimal.valueOf(unitsPerPack), 4, RoundingMode.HALF_UP))
                : value(item.getRate());
        BigDecimal mrp = value(item.getMrp());
        if (baseUnitQuantity) mrp = mrp.divide(BigDecimal.valueOf(unitsPerPack), 2, RoundingMode.HALF_UP);

        return new SupplierOrderRow(purchase.getId(), purchase.getSupplierId(), purchase.getSupplierName(),
                purchase.getSupplierGstin(), purchase.getSupplierInvoiceNo(), invoiceDate,
                item.getMedicineId(), item.getMedicineName(), medicine == null ? null : medicine.getBarcode(),
                item.getBatchNo(), item.getMfgDate(), item.getExpiryDate(),
                baseUnitQuantity ? "BASE_UNIT" : "PACK",
                baseUnitQuantity ? item.getQty() : item.getPacks(),
                baseUnitQuantity ? item.getFreeQty() : item.getFreePacks(), unitsPerPack,
                purchaseRate, mrp, value(item.getGstPercent()), value(item.getDiscountPercent()),
                value(item.getLineTaxableAmount()), value(item.getLineTaxAmount()), lineTotal(item, baseUnitQuantity),
                purchase.getSource() == null ? "MANUAL" : purchase.getSource());
    }

    private List<SupplierOrderDailyReport> dailyReport(List<SupplierOrderRow> items) {
        Map<LocalDate, PeriodTotals> totalsByDate = new TreeMap<>();
        items.stream().filter(item -> item.invoiceDate() != null).forEach(item ->
                totalsByDate.computeIfAbsent(item.invoiceDate(), ignored -> new PeriodTotals()).add(item, stockUnits(item)));
        return totalsByDate.entrySet().stream().map(entry -> {
            PeriodTotals totals = entry.getValue();
            return new SupplierOrderDailyReport(entry.getKey(), totals.invoices.size(), totals.lines,
                    totals.units, totals.value);
        }).toList();
    }

    private List<SupplierOrderMonthlyReport> monthlyReport(List<SupplierOrderRow> items) {
        Map<YearMonth, PeriodTotals> totalsByMonth = new TreeMap<>();
        items.stream().filter(item -> item.invoiceDate() != null).forEach(item ->
                totalsByMonth.computeIfAbsent(YearMonth.from(item.invoiceDate()), ignored -> new PeriodTotals())
                        .add(item, stockUnits(item)));
        return totalsByMonth.entrySet().stream().map(entry -> {
            PeriodTotals totals = entry.getValue();
            return new SupplierOrderMonthlyReport(entry.getKey().toString(), totals.invoices.size(),
                    totals.lines, totals.units, totals.value);
        }).toList();
    }

    private long stockUnits(SupplierOrderRow item) {
        long quantity = (long) item.qty() + item.freeQty();
        return "PACK".equals(item.quantityUnit()) ? quantity * item.unitsPerPack() : quantity;
    }

    private static boolean matches(SupplierOrderRow item, String query) {
        if (query.isBlank()) return true;
        return contains(item.supplierName(), query) || contains(item.supplierGstin(), query)
                || contains(item.invoiceNo(), query) || contains(item.medicineName(), query)
                || contains(item.medicineCode(), query) || contains(item.batchNo(), query);
    }

    private static boolean contains(String value, String query) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(query);
    }

    private static boolean withinDates(LocalDate date, LocalDate from, LocalDate to) {
        return (from == null || date != null && !date.isBefore(from))
                && (to == null || date != null && !date.isAfter(to));
    }

    private LocalDate purchaseDate(Grn purchase) {
        if (purchase.getInvoiceDate() != null) return purchase.getInvoiceDate();
        if (purchase.getReceivedDate() != null) return purchase.getReceivedDate();
        return purchase.getCreatedAt() == null ? null
                : purchase.getCreatedAt().atZone(InventoryService.IST).toLocalDate();
    }

    private static boolean isActive(Grn purchase) {
        return purchase.getStatus() == null || "ACTIVE".equals(purchase.getStatus());
    }

    private static BigDecimal lineTotal(Grn.Item item, boolean baseUnitQuantity) {
        if (item.getLineTotal() != null) return item.getLineTotal();
        if (item.getLineTaxableAmount() != null || item.getLineTaxAmount() != null)
            return value(item.getLineTaxableAmount()).add(value(item.getLineTaxAmount()));
        BigDecimal rate = baseUnitQuantity ? value(item.getPurchaseRate()) : value(item.getRate());
        int paidQuantity = baseUnitQuantity ? item.getQty() : item.getPacks();
        return rate.multiply(BigDecimal.valueOf(paidQuantity)).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal value(BigDecimal value) {
        return value == null ? ZERO : value;
    }

    private static BigDecimal value(BigDecimal value, BigDecimal fallback) {
        return value == null ? fallback : value;
    }

    private static final class PeriodTotals {
        private final Set<String> invoices = new HashSet<>();
        private long lines;
        private long units;
        private BigDecimal value = ZERO;

        private void add(SupplierOrderRow item, long stockUnits) {
            invoices.add(item.invoiceId());
            lines++;
            units += stockUnits;
            value = value.add(item.lineTotal());
        }
    }
}
