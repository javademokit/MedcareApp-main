package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

import com.pharmacy.model.Grn;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.Supplier;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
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
class SupplierOrderServiceTest {
    @Mock private GrnRepository grns;
    @Mock private MedicineRepository medicines;
    @Mock private SupplierRepository suppliers;

    @BeforeEach
    void setBranch() {
        BranchContextTestSupport.setBranch("branch-1");
    }

    @AfterEach
    void clearBranch() {
        BranchContextTestSupport.clear();
    }

    @Test
    void reportsBranchScopedActiveLinesWithPackConversionsAndPeriodTotals() {
        LocalDate marchDate = LocalDate.of(2026, 3, 10);
        LocalDate aprilDate = LocalDate.of(2026, 4, 4);
        Grn marchPurchase = purchase("purchase-march", "branch-1", "supplier-1", "March Supplier",
                "INV-30", marchDate, "ACTIVE", List.of(
                        item("medicine-1", "Pain relief", "B-BASE", 20, 2, 0, 0,
                                "10.00", "200.00", "190.00", "22.80", "212.80"),
                        item("medicine-2", "Cough relief", "B-PACK", 0, 0, 3, 1,
                                "100.00", "120.00", "300.00", "36.00", "336.00")));
        Grn aprilPurchase = purchase("purchase-april", "branch-1", "supplier-1", "April Supplier",
                "INV-40", aprilDate, "ACTIVE", List.of(
                        item("medicine-1", "Pain relief", "B-APR", 10, 0, 0, 0,
                                "10.00", "200.00", "100.00", "12.00", "112.00")));
        Grn voidedPurchase = purchase("purchase-voided", "branch-1", "supplier-1", "Void Supplier",
                "INV-VOID", aprilDate, "VOIDED", List.of(
                        item("medicine-1", "Pain relief", "B-VOID", 100, 0, 0, 0,
                                "10.00", "200.00", "1000.00", "120.00", "1120.00")));
        Grn otherBranchPurchase = purchase("purchase-other-branch", "branch-2", "supplier-1", "Other Branch",
                "INV-OTHER", aprilDate, "ACTIVE", List.of(
                        item("medicine-1", "Pain relief", "B-OTHER", 100, 0, 0, 0,
                                "10.00", "200.00", "1000.00", "120.00", "1120.00")));
        when(grns.findAllByBranchId("branch-1"))
                .thenReturn(List.of(marchPurchase, aprilPurchase, voidedPurchase, otherBranchPurchase));
        when(medicines.findAll()).thenReturn(List.of(
                Medicine.builder().id("medicine-1").brandName("Pain relief").barcode("MED-001")
                        .unitsPerPack(10).build(),
                Medicine.builder().id("medicine-2").brandName("Cough relief").barcode("MED-002")
                        .unitsPerPack(10).build()));
        when(suppliers.findAll()).thenReturn(List.of(
                Supplier.builder().id("supplier-1").name("Current Supplier").gstin("GSTIN-1").build()));

        var report = new SupplierOrderService(grns, medicines, suppliers)
                .list(null, null, null, null, 0, 25);

        assertEquals(3, report.total());
        assertEquals(2, report.totalInvoices());
        assertEquals(3, report.totalLines());
        assertEquals(2, report.totalMedicines());
        assertEquals(72, report.totalUnits());
        assertEquals(0, new BigDecimal("660.80").compareTo(report.totalValue()));
        assertEquals("INV-40", report.items().get(0).invoiceNo());
        var baseUnitLine = report.items().stream().filter(row -> "B-BASE".equals(row.batchNo())).findFirst().orElseThrow();
        assertEquals("BASE_UNIT", baseUnitLine.quantityUnit());
        assertEquals(new BigDecimal("20.00"), baseUnitLine.mrp());
        assertEquals("MED-001", baseUnitLine.medicineCode());
        var packLine = report.items().stream().filter(row -> "B-PACK".equals(row.batchNo())).findFirst().orElseThrow();
        assertEquals("PACK", packLine.quantityUnit());
        assertEquals(40, (packLine.qty() + packLine.freeQty()) * packLine.unitsPerPack());
        assertEquals(2, report.daily().size());
        assertEquals(2, report.monthly().size());
        assertEquals("2026-03", report.monthly().get(0).month());
        assertEquals(62, report.monthly().get(0).units());
    }

    @Test
    void filtersSupplierDateAndSearchBeforePaginationAndCharts() {
        LocalDate purchaseDate = LocalDate.of(2026, 4, 4);
        Grn matchingPurchase = purchase("purchase-match", "branch-1", "supplier-1", "Example Supplier",
                "INV-44", purchaseDate, "ACTIVE", List.of(
                        item("medicine-1", "Pain relief", "MATCH-BATCH", 5, 1, 0, 0,
                                "10.00", "200.00", "50.00", "6.00", "56.00")));
        Grn otherSupplierPurchase = purchase("purchase-other", "branch-1", "supplier-2", "Other Supplier",
                "INV-45", purchaseDate, "ACTIVE", List.of(
                        item("medicine-1", "Pain relief", "OTHER-BATCH", 5, 0, 0, 0,
                                "10.00", "200.00", "50.00", "6.00", "56.00")));
        when(grns.findAllByBranchId("branch-1")).thenReturn(List.of(matchingPurchase, otherSupplierPurchase));
        when(medicines.findAll()).thenReturn(List.of(
                Medicine.builder().id("medicine-1").brandName("Pain relief").unitsPerPack(10).build()));
        when(suppliers.findAll()).thenReturn(List.of());

        var report = new SupplierOrderService(grns, medicines, suppliers)
                .list(purchaseDate, purchaseDate, "supplier-1", "match-batch", 0, 25);

        assertEquals(1, report.total());
        assertEquals(1, report.items().size());
        assertEquals("MATCH-BATCH", report.items().get(0).batchNo());
        assertEquals(6, report.totalUnits());
        assertEquals(1, report.daily().size());
    }

    private static Grn purchase(String id, String branchId, String supplierId, String supplierName,
                                String invoice, LocalDate date, String status, List<Grn.Item> items) {
        return Grn.builder().id(id).branchId(branchId).supplierId(supplierId).supplierName(supplierName)
                .supplierGstin("GSTIN-1").supplierInvoiceNo(invoice).invoiceDate(date).status(status)
                .source("EXCEL_IMPORT").items(items).build();
    }

    private static Grn.Item item(String medicineId, String medicineName, String batch, int qty, int freeQty,
                                 int packs, int freePacks, String rate, String mrp, String taxable,
                                 String tax, String total) {
        return Grn.Item.builder().medicineId(medicineId).medicineName(medicineName).batchNo(batch)
                .qty(qty).freeQty(freeQty).packs(packs).freePacks(freePacks)
                .rate(new BigDecimal(rate)).purchaseRate(new BigDecimal(rate)).mrp(new BigDecimal(mrp))
                .gstPercent(new BigDecimal("12")).discountPercent(new BigDecimal("5"))
                .lineTaxableAmount(new BigDecimal(taxable)).lineTaxAmount(new BigDecimal(tax))
                .lineTotal(new BigDecimal(total)).build();
    }
}
