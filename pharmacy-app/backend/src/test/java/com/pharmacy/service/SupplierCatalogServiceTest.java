package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.pharmacy.model.*;
import com.pharmacy.repo.Repos.SupplierRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class SupplierCatalogServiceTest {
    @Mock MongoTemplate mongo;
    @Mock SupplierRepository suppliers;
    @Mock PharmacyProfileService profile;
    @InjectMocks SupplierCatalogService service;

    @BeforeEach void branch() {
        var auth = new UsernamePasswordAuthenticationToken("u", null, List.of());
        auth.setDetails(new BranchContext.Details("b1"));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private void stubSales() {
        LocalDate day = LocalDate.of(2026, 12, 21);
        Sale older = Sale.builder().id("s1").invoiceNo("INV/1").status("COMPLETED").invoiceDate(day.atTime(9, 0)).items(List.of(
                Sale.Line.builder().itemSource(Sale.SOURCE_CATALOG).medicineId("para").batchId("bt1").supplierId("sA")
                        .name("Paracetamol").qty(4).total(new BigDecimal("8.00")).build(),
                Sale.Line.builder().itemSource(Sale.SOURCE_MANUAL).name("Typed item").qty(3).total(BigDecimal.TEN).build())).build();
        Sale newer = Sale.builder().id("s2").invoiceNo("INV/2").status("COMPLETED").invoiceDate(day.atTime(18, 0)).items(List.of(
                Sale.Line.builder().itemSource(Sale.SOURCE_CATALOG).medicineId("neo").batchId("bt9")
                        .name("NEOMOL IV").qty(1).total(new BigDecimal("591.50")).build())).build();
        when(mongo.find(any(Query.class), eq(Sale.class))).thenReturn(List.of(older, newer));
        when(mongo.find(any(Query.class), eq(Batch.class))).thenReturn(List.of(
                Batch.builder().id("bt9").medicineId("neo").supplierId("sB").build()));
    }

    @Test
    void allSuppliersLatestInvoiceFirstAndManualLinesLeftOut() {
        stubSales();
        when(suppliers.findAllById(anyCollection())).thenReturn(List.of(
                Supplier.builder().id("sA").name("Alpha").build(), Supplier.builder().id("sB").name("Beta").build()));

        var res = service.soldLines(null, LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 21));

        assertEquals(2, res.lines().size());
        assertEquals("NEOMOL IV", res.lines().get(0).medicineName());   // 18:00 bill first
        assertEquals("Beta", res.lines().get(0).supplierName());       // supplier found from the batch
        assertEquals("Paracetamol", res.lines().get(1).medicineName());
        assertEquals(5, res.totalUnits());
        assertEquals(0, new BigDecimal("599.50").compareTo(res.totalAmount()));
    }

    @Test
    void filtersBySelectedSuppliers() {
        stubSales();
        when(suppliers.findAllById(anyCollection())).thenReturn(List.of(Supplier.builder().id("sA").name("Alpha").build()));

        var res = service.soldLines(List.of("sA"), null, null);

        assertEquals(1, res.lines().size());
        assertEquals("Alpha", res.lines().get(0).supplierName());
    }
}
