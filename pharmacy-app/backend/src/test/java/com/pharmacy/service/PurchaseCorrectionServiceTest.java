package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.mongodb.client.result.UpdateResult;
import com.pharmacy.common.ApiException;
import com.pharmacy.model.Batch;
import com.pharmacy.model.Grn;
import com.pharmacy.model.StockMovement;
import com.pharmacy.model.Supplier;
import com.pharmacy.model.SupplierPayment;
import com.pharmacy.repo.Repos.BatchRepository;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.PurchaseCorrection;
import com.pharmacy.web.Dto.PurchaseCorrectionLine;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
class PurchaseCorrectionServiceTest {
    private static final LocalDate EXPIRY = LocalDate.of(2028, 8, 31), DATE = LocalDate.of(2026, 12, 11);
    @Mock private PurchaseService purchases;
    @Mock private SupplierRepository suppliers;
    @Mock private BatchRepository batches;
    @Mock private GrnRepository grns;
    @Mock private MongoTemplate mongo;
    @Mock private AuditService audit;
    private Grn bill;
    private Batch batch;
    private PurchaseCorrectionService service;

    @BeforeEach
    void setUp() {
        BranchContextTestSupport.setBranch("branch-1");
        // 20 + 5 free strips of 15; 75 of the 375 tablets are already sold
        bill = Grn.builder().id("g-1").branchId("branch-1").supplierId("wrong").supplierName("Renuka").supplierInvoiceNo("F-1")
                .invoiceDate(DATE).status("ACTIVE").stockReceived(true).source("PDF_IMPORT").total(bd("500")).amountPaid(bd("500")).paymentStatus("PAID")
                .items(new ArrayList<>(List.of(Grn.Item.builder().medicineId("m-1").medicineName("CALPOL").batchNo("B1").expiryDate(EXPIRY)
                        .mrp(bd("32")).rate(bd("25")).packs(20).freePacks(5).qty(300).freeQty(75).lineTotal(bd("500")).build()))).build();
        batch = Batch.builder().id("b-1").branchId("branch-1").medicineId("m-1").batchNo("B1").expiryDate(EXPIRY).qtyAvailable(300).build();
        lenient().when(purchases.get("g-1")).thenReturn(bill);
        lenient().when(suppliers.findById("wrong")).thenReturn(Optional.of(Supplier.builder().id("wrong").name("Renuka").active(true).build()));
        lenient().when(suppliers.findById("right")).thenReturn(Optional.of(Supplier.builder().id("right").name("Avenues").gstin("29A").active(true).build()));
        lenient().when(batches.findByBranchIdAndMedicineIdAndBatchNo("branch-1", "m-1", "B1")).thenReturn(Optional.of(batch));
        lenient().when(grns.findAll()).thenReturn(List.of(bill));
        lenient().when(mongo.updateFirst(any(Query.class), any(Update.class), eq(Batch.class))).thenReturn(UpdateResult.acknowledged(1, 1L, null));
        service = new PurchaseCorrectionService(purchases, suppliers, batches, grns, mongo, audit);
    }

    @AfterEach
    void clear() { BranchContextTestSupport.clear(); }

    @Test
    void movesTheBillItsPaymentsAndItsStockToTheRightSupplier() {
        Grn saved = service.correct("g-1", request("right", "500", line("B1", 20, 5)));
        assertEquals("Avenues", saved.getSupplierName());
        assertEquals("29A", saved.getSupplierGstin());
        verify(mongo).updateMulti(any(Query.class), any(Update.class), eq(SupplierPayment.class));
        assertEquals("right", set(update()).get("supplierId"));
        verify(mongo, never()).insert(any(StockMovement.class));
        verify(grns).save(bill);
    }

    @Test
    void changesTheStockByTheDifferenceInQuantity() {
        service.correct("g-1", request("wrong", "600", line("B1", 18, 5)));
        assertEquals(-30, ((org.bson.Document) update().getUpdateObject().get("$inc")).get("qtyAvailable"));
        ArgumentCaptor<StockMovement> movement = ArgumentCaptor.forClass(StockMovement.class);
        verify(mongo).insert(movement.capture());
        assertEquals(-30, movement.getValue().getQty());
        assertEquals(270, bill.getItems().get(0).getQty());
        assertEquals("PARTIAL", bill.getPaymentStatus());
    }

    @Test
    void correctsBatchAndExpiry() {
        service.correct("g-1", request("wrong", "500", line("b2", 20, 5)));
        assertEquals("B2", set(update()).get("batchNo"));
        assertEquals("B2", bill.getItems().get(0).getBatchNo());
    }

    @Test
    void addsAnExpiryThatWasNotOnTheBillEvenWhenTheBatchIsShared() {
        batch.setExpiryDate(null);
        bill.getItems().get(0).setExpiryDate(null);
        lenient().when(mongo.exists(any(Query.class), eq(StockMovement.class))).thenReturn(true);
        service.correct("g-1", request("wrong", "500", line("B1", 20, 5)));
        assertEquals(EXPIRY, set(update()).get("expiryDate"));
        assertEquals(EXPIRY, bill.getItems().get(0).getExpiryDate());
    }

    @Test
    void anExpiryThatWasNotOnTheBillMayStayEmptyButAKnownOneMayNotBeRemoved() {
        PurchaseCorrectionLine empty = new PurchaseCorrectionLine("B1", null, bd("32"), bd("25"), 20, 5, bd("500"));
        refused("expiry is missing", request("wrong", "500", empty));
        batch.setExpiryDate(null);
        bill.getItems().get(0).setExpiryDate(null);
        service.correct("g-1", request("wrong", "500", empty));
        assertEquals(null, bill.getItems().get(0).getExpiryDate());
    }

    @Test
    void refusesWithoutChangingAnything() {
        refused("already sold", request("wrong", "500", line("B1", 1, 0)));
        refused("already paid", request("wrong", "400", line("B1", 20, 5)));
        lenient().when(mongo.exists(any(Query.class), eq(StockMovement.class))).thenReturn(true);
        refused("another bill", request("wrong", "500", line("B2", 20, 5)));
        lenient().when(grns.findAll()).thenReturn(List.of(bill, Grn.builder().id("g-2").branchId("branch-1").supplierId("right").supplierInvoiceNo("f-1").status("ACTIVE").build()));
        refused("already saved", request("right", "500", line("B1", 20, 5)));
        bill.setStatus("VOIDED");
        refused("voided", request("wrong", "500", line("B1", 20, 5)));
        verify(mongo, never()).updateFirst(any(Query.class), any(Update.class), eq(Batch.class));
        verify(grns, never()).save(any(Grn.class));
    }

    private void refused(String reason, PurchaseCorrection request) {
        String message = assertThrows(ApiException.class, () -> service.correct("g-1", request)).getMessage();
        assertTrue(message.contains(reason), message);
    }

    private Update update() {
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongo).updateFirst(any(Query.class), update.capture(), eq(Batch.class));
        return update.getValue();
    }

    private static org.bson.Document set(Update update) { return (org.bson.Document) update.getUpdateObject().get("$set"); }
    private static PurchaseCorrection request(String supplier, String total, PurchaseCorrectionLine line) {
        return new PurchaseCorrection(supplier, "F-1", DATE, bd(total), List.of(line));
    }
    private static PurchaseCorrectionLine line(String batchNo, int qty, int free) {
        return new PurchaseCorrectionLine(batchNo, EXPIRY, bd("32"), bd("25"), qty, free, bd("500"));
    }
    private static BigDecimal bd(String value) { return new BigDecimal(value); }
}
