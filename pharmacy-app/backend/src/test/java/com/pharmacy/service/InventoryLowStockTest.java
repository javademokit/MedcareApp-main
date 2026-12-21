package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.pharmacy.model.Batch;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.StockMovement;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.web.Dto.LowStockRow;
import java.time.LocalDate;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class InventoryLowStockTest {
    @Mock MongoTemplate mongo;
    @Mock MedicineRepository medicines;
    @Mock AuditService audit;
    @InjectMocks InventoryService service;

    @BeforeEach void branch() {
        var auth = new UsernamePasswordAuthenticationToken("u", null, List.of());
        auth.setDetails(new BranchContext.Details("b1"));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private static Batch batch(String id, String med, int qty) {
        return Batch.builder().id(id).medicineId(med).qtyAvailable(qty).status("ACTIVE").expiryDate(LocalDate.now().plusYears(1)).build();
    }
    private static InventoryService.StockRow received(String batchId, int qty) {
        InventoryService.StockRow r = new InventoryService.StockRow(); r.setId(batchId); r.setQty(qty); return r;
    }

    @Test
    void lowAtTenPercentLeftSoldOutAndReorderLevel() {
        when(mongo.find(any(Query.class), eq(Batch.class))).thenReturn(List.of(
                batch("b-para", "para", 10),   // 10 of 100 left = 10%  -> low
                batch("b-crocin", "crocin", 11), // 11 of 100 left = 11% -> fine
                batch("b-open", "opening", 2),  // no purchase record   -> fine (no reorder level)
                batch("b-ors", "ors", 4)));     // 4 left, reorder 5    -> low
        when(mongo.aggregate(any(Aggregation.class), eq(StockMovement.class), eq(InventoryService.StockRow.class)))
                .thenReturn(new AggregationResults<>(List.of(received("b-para", 100), received("b-crocin", 100), received("b-ors", 40)), new Document()));
        when(mongo.findDistinct(any(Query.class), eq("medicineId"), eq(Batch.class), eq(String.class)))
                .thenReturn(List.of("para", "crocin", "opening", "ors", "chymonet"));
        when(medicines.findAll()).thenReturn(List.of(
                Medicine.builder().id("para").brandName("Paracetamol").active(true).build(),
                Medicine.builder().id("crocin").brandName("Crocin").active(true).build(),
                Medicine.builder().id("opening").brandName("Opening").active(true).build(),
                Medicine.builder().id("ors").brandName("ORS").reorderLevel(5).active(true).build(),
                Medicine.builder().id("chymonet").brandName("Chymonet").active(true).build(),   // sold out
                Medicine.builder().id("new").brandName("Never bought").active(true).build()));

        List<LowStockRow> rows = service.lowStock();

        assertEquals(List.of("chymonet", "ors", "para"), rows.stream().map(LowStockRow::medicineId).toList());
        assertEquals(0, rows.get(0).stock());
        assertEquals(100, rows.get(2).received());
    }
}
