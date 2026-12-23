package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Batch;
import com.pharmacy.model.Grn;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

class MissingExpiryTest {
    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final GrnRepository grns = mock(GrnRepository.class);
    private final InventoryService service = new InventoryService(mongo, mock(MedicineRepository.class), mock(AuditService.class), grns);
    private final LocalDate expiry = LocalDate.now().plusYears(2);

    @BeforeEach void branch() { BranchContextTestSupport.setBranch("branch-1"); }
    @AfterEach void clear() { BranchContextTestSupport.clear(); }

    private static Grn bill(String status, String batchNo) {
        return Grn.builder().status(status).items(List.of(Grn.Item.builder().medicineId("m-1").batchNo(batchNo).build())).build();
    }

    @Test
    void theExpiryIsAddedToTheStockAndItsBill() {
        when(mongo.findAndModify(any(Query.class), any(Update.class), eq(Batch.class)))
                .thenReturn(Batch.builder().id("b-1").medicineId("m-1").batchNo("C1").build());
        Grn own = bill("ACTIVE", "C1"), other = bill("ACTIVE", "C2"), voided = bill("VOIDED", "C1");
        when(grns.findAllByBranchId("branch-1")).thenReturn(List.of(own, other, voided));
        service.addMissingExpiry("b-1", expiry);
        assertEquals(expiry, own.getItems().get(0).getExpiryDate());
        assertNull(other.getItems().get(0).getExpiryDate());
        verify(grns).save(own);
        verify(grns, never()).save(other);
        verify(grns, never()).save(voided);
    }

    @Test
    void aKnownExpiryOrAWrongYearIsRefused() {
        assertThrows(ApiException.class, () -> service.addMissingExpiry("b-1", expiry));
        assertThrows(ApiException.class, () -> service.addMissingExpiry("b-1", LocalDate.of(29, 5, 31)));
        verify(grns, never()).save(any(Grn.class));
    }
}
