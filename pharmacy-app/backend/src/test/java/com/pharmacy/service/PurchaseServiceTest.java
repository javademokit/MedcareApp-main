package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

import com.pharmacy.model.Batch;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.Sale;
import com.pharmacy.model.Supplier;
import com.pharmacy.repo.Repos.BatchRepository;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.SupplierPaymentRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.GrnItemReq;
import com.pharmacy.web.Dto.GrnRequest;
import com.pharmacy.web.Dto.PurchaseFilters;
import com.pharmacy.web.Dto.SupplierPdfFooter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class PurchaseServiceTest {
    @Mock private SupplierRepository suppliers;
    @Mock private MedicineRepository medicines;
    @Mock private BatchRepository batches;
    @Mock private GrnRepository grns;
    @Mock private SupplierPaymentRepository payments;
    @Mock private MongoTemplate mongo;
    @Mock private AuditService audit;

    @BeforeEach
    void setBranch() {
        BranchContextTestSupport.setBranch("branch-1");
    }

    @AfterEach
    void clearBranch() {
        BranchContextTestSupport.clear();
    }

    @Test
    void voidsAnImportedBillWhoseStockWasNeverReceived() {
        Grn bill = Grn.builder().id("g-1").branchId("branch-1").supplierInvoiceNo("F-26-855686").status("ACTIVE")
                .stockReceived(false).invoiceDate(LocalDate.now())
                .items(List.of(Grn.Item.builder().medicineName("PAN 40MG INJ").batchNo("26740051").qty(20).build())).build();
        when(grns.findById("g-1")).thenReturn(Optional.of(bill));
        when(grns.save(any(Grn.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PurchaseService service = new PurchaseService(suppliers, medicines, batches, grns, payments, mongo, audit);
        assertEquals("VOIDED", service.voidPurchase("g-1", "Wrong supplier").getStatus());

        org.mockito.Mockito.verifyNoInteractions(batches);
        org.mockito.Mockito.verify(mongo, org.mockito.Mockito.never()).insert(any(com.pharmacy.model.StockMovement.class));
    }

    @Test
    void createsPurchaseFromBaseUnitQuantitiesWithDiscountAndSplitGst() {
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Supplier")
                .gstin("29ABCDE1234F1Z5").active(true).build();
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("Example Brand")
                .unitsPerPack(10).gstPercent(new BigDecimal("12")).active(true).build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        when(medicines.findById("medicine-1")).thenReturn(Optional.of(medicine));
        when(grns.findAll()).thenReturn(List.of());
        when(batches.findByBranchIdAndMedicineIdAndBatchNo("branch-1", "medicine-1", "B-204"))
                .thenReturn(Optional.empty());
        when(batches.save(any(Batch.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(grns.save(any(Grn.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PurchaseService service = new PurchaseService(suppliers, medicines, batches, grns, payments, mongo, audit);
        ReflectionTestUtils.setField(service, "pharmacyStateCode", "29");
        GrnItemReq item = new GrnItemReq("medicine-1", "B-204", null, LocalDate.now().plusMonths(18),
                null, null, new BigDecimal("1.25"), new BigDecimal("2.00"), new BigDecimal("5"),
                15, 2, new BigDecimal("12"));

        Grn purchase = service.createGrn(new GrnRequest("supplier-1", "INV-204", LocalDate.now(), List.of(item)),
                "EXCEL_IMPORT");

        assertEquals(new BigDecimal("17.81"), purchase.getSubtotal().subtract(purchase.getDiscountAmount()));
        assertEquals(new BigDecimal("1.07"), purchase.getCgstAmount());
        assertEquals(new BigDecimal("1.07"), purchase.getSgstAmount());
        assertEquals(new BigDecimal("19.95"), purchase.getTotal());
        assertEquals(new BigDecimal("17.81"), purchase.getItems().get(0).getLineTaxableAmount());
        assertEquals(15, purchase.getItems().get(0).getQty());
        assertEquals(2, purchase.getItems().get(0).getFreeQty());
        assertEquals(new BigDecimal("1.25"), purchase.getItems().get(0).getPurchaseRate());
        assertEquals(new BigDecimal("12.50"), purchase.getItems().get(0).getRate());
    }

    @Test
    void createsPdfPurchaseWithFreeStockAndBatchAuditPrices() {
        Supplier supplier = Supplier.builder().id("supplier-1").name("Avenues Pharma Distributors")
                .gstin("29BXBPR6933E1Z7").active(true).build();
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("PAN 40MG INJ")
                .unitsPerPack(10).gstPercent(new BigDecimal("12")).active(true).build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        when(medicines.findById("medicine-1")).thenReturn(Optional.of(medicine));
        when(grns.findAll()).thenReturn(List.of());
        when(batches.findByBranchIdAndMedicineIdAndBatchNo("branch-1", "medicine-1", "B-1"))
                .thenReturn(Optional.empty());
        when(batches.save(any(Batch.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(grns.save(any(Grn.class))).thenAnswer(invocation -> invocation.getArgument(0));
        PurchaseService service = new PurchaseService(suppliers, medicines, batches, grns, payments, mongo, audit);
        ReflectionTestUtils.setField(service, "pharmacyStateCode", "29");
        LocalDate expiry = LocalDate.now().plusYears(2);
        var item = new GrnItemReq("medicine-1", "B-1", null, expiry, 2, 3,
                new BigDecimal("41.33"), new BigDecimal("54.24"), BigDecimal.ZERO,
                null, null, new BigDecimal("12"), new BigDecimal("3.20"), new BigDecimal("100.00"),
                new BigDecimal("22.00"), new BigDecimal("20.000000"), BigDecimal.ZERO,
                "R-1", "M-22", "PAN 40MG INJ", "30049099", "VIAL");
        var footer = new SupplierPdfFooter(new BigDecimal("100.00"), BigDecimal.ZERO,
                new BigDecimal("3.20"), new BigDecimal("0.17"), new BigDecimal("100.17"), 2, 3);

        Grn purchase = service.createAvenuesGrn(new GrnRequest("supplier-1", "INV-1", LocalDate.now(),
                List.of(item), LocalDate.now().plusDays(30)), footer, "15979", "29BXBPR6933E1Z7",
                "18", "RAVIKUMAR B.N", "9008457139", "17770383");

        assertEquals(new BigDecimal("100.17"), purchase.getTotal());
        assertEquals("15979", purchase.getCustomerCode());
        assertEquals("18", purchase.getRepresentativeCode());
        assertEquals("RAVIKUMAR B.N", purchase.getRepresentativeName());
        assertEquals("9008457139", purchase.getSalesmanMobile());
        assertEquals("17770383", purchase.getEdOrderNo());
        assertEquals(20, purchase.getItems().get(0).getQty());
        assertEquals(30, purchase.getItems().get(0).getFreeQty());
        assertEquals(new BigDecimal("54.24"), purchase.getItems().get(0).getMrp());
        assertEquals(new BigDecimal("22.00"), purchase.getItems().get(0).getOldMrp());
        assertEquals(new BigDecimal("20.000000"), purchase.getItems().get(0).getEffectiveUnitCost());
        assertEquals("VIAL", purchase.getItems().get(0).getPack());
        ArgumentCaptor<Batch> batch = ArgumentCaptor.forClass(Batch.class);
        verify(batches).save(batch.capture());
        assertEquals(50, batch.getValue().getQtyAvailable());
        assertEquals(new BigDecimal("54.24"), batch.getValue().getMrp());
        assertEquals(new BigDecimal("22.00"), batch.getValue().getOldMrp());
        assertEquals(new BigDecimal("20.000000"), batch.getValue().getPurchaseRate());
    }

    @Test
    void filtersLegacyPurchasesUsingReceivedDateWhenInvoiceDateIsMissing() {
        LocalDate received = LocalDate.now().minusDays(1);
        Grn legacy = Grn.builder().id("legacy").branchId("branch-1").supplierId("supplier-1").supplierName("Legacy Supplier")
                .supplierInvoiceNo("OLD-100").receivedDate(received).total(new BigDecimal("20.00"))
                .items(List.of()).build();
        when(grns.findAll()).thenReturn(List.of(legacy));
        PurchaseService service = new PurchaseService(suppliers, medicines, batches, grns, payments, mongo, audit);

        var page = service.page(new PurchaseFilters(received, received, null, null, null, null,
                0, 25, "invoiceDate", "asc"));

        assertEquals(1, page.total());
        assertEquals("OLD-100", page.purchases().get(0).getSupplierInvoiceNo());
    }

    @Test
    void dashboardCountsAnOldInvoiceOnTheDayItWasUploaded() {
        LocalDate uploaded = LocalDate.of(2026, 12, 27), invoiced = LocalDate.of(2026, 12, 11);
        Grn purchase = Grn.builder().id("p").branchId("branch-1").supplierId("supplier-1").supplierInvoiceNo("F-26-855686")
                .invoiceDate(invoiced).receivedDate(uploaded).total(new BigDecimal("15982.00")).status("ACTIVE").items(List.of()).build();
        when(grns.findAll()).thenReturn(List.of(purchase));
        PurchaseService service = new PurchaseService(suppliers, medicines, batches, grns, payments, mongo, audit);

        assertEquals(new BigDecimal("15982.00"), service.rangeTotals(uploaded, uploaded).total());
        assertEquals(1, service.rangeTotals(uploaded, uploaded).invoices());
        assertEquals(0, service.rangeTotals(invoiced, invoiced).invoices());
        PurchaseFilters today = new PurchaseFilters(uploaded, uploaded, null, null, null, null, 0, 25, "receivedDate", "desc");
        assertEquals(1, service.page(today, true).total());
        assertEquals(0, service.page(today).total(), "the purchase list and reports keep the invoice date");
        assertEquals(1, service.dailyReport(invoiced, invoiced, null).size());
        assertEquals(0, service.dailyReport(uploaded, uploaded, null).size());
    }

    @Test
    void reportsSupplierMonthlySalesAndPurchasesUsingSoldBatchAttribution() {
        LocalDate from = LocalDate.of(2026, 12, 1);
        LocalDate to = LocalDate.of(2026, 12, 31);
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Supplier").build();
        Grn purchase = Grn.builder().id("purchase-1").branchId("branch-1").supplierId("supplier-1")
                .supplierName("Example Supplier").supplierInvoiceNo("INV-1")
                .invoiceDate(LocalDate.of(2026, 12, 5)).total(new BigDecimal("100.00"))
                .status("ACTIVE").items(List.of()).build();
        Sale.Line saleLine = Sale.Line.builder().batchId("batch-1").qty(3)
                .total(new BigDecimal("150.00")).build();
        Sale sale = Sale.builder().id("sale-1").branchId("branch-1")
                .invoiceDate(LocalDateTime.of(2026, 12, 8, 10, 0))
                .status("COMPLETED").items(List.of(saleLine)).build();
        Sale cancelledSale = Sale.builder().id("sale-2").branchId("branch-1")
                .invoiceDate(LocalDateTime.of(2026, 12, 9, 10, 0))
                .status("CANCELLED").items(List.of(saleLine)).build();
        Batch batch = Batch.builder().id("batch-1").supplierId("supplier-1").build();
        when(grns.findAll())        .thenReturn(List.of(purchase));
        when(mongo.find(any(org.springframework.data.mongodb.core.query.Query.class), org.mockito.ArgumentMatchers.eq(Sale.class)))
                .thenReturn(List.of(sale, cancelledSale));
        when(batches.findAllById(org.mockito.ArgumentMatchers.<Iterable<String>>any())).thenReturn(List.of(batch));
        when(suppliers.findAll()).thenReturn(List.of(supplier));
        when(payments.findAllByPurchaseIdOrderByPaymentDateAscCreatedAtAsc("purchase-1")).thenReturn(List.of());
        PurchaseService service = new PurchaseService(suppliers, medicines, batches, grns, payments, mongo, audit);

        var report = service.supplierRevenue(from, to);

        assertEquals(1, report.size());
        assertEquals("2026-12", report.get(0).period());
        assertEquals("supplier-1", report.get(0).supplierId());
        assertEquals(1, report.get(0).purchaseInvoices());
        assertEquals(new BigDecimal("100.00"), report.get(0).purchased());
        assertEquals(1, report.get(0).salesBills());
        assertEquals(3, report.get(0).unitsSold());
        assertEquals(new BigDecimal("150.00"), report.get(0).salesRevenue());
        assertEquals(new BigDecimal("50.00"), report.get(0).salesLessPurchases());

        var annualReport = service.supplierRevenue(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        assertEquals(1, annualReport.size());
        assertEquals("2026", annualReport.get(0).period());
        assertEquals(new BigDecimal("150.00"), annualReport.get(0).salesRevenue());
    }
}
