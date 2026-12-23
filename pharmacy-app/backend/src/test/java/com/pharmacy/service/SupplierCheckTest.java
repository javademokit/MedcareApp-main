package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.*;

import com.pharmacy.model.Supplier;
import com.pharmacy.service.SupplierCheck.Printed;
import java.util.List;
import org.junit.jupiter.api.Test;

class SupplierCheckTest {
    private final Supplier avenues = supplier("a", "AVENUES PHARMA DISTRIBUTORS PRIVATE LIMITED", "29AASCA0892K1ZZ");
    private final Supplier mahendra = supplier("m", "MAHENDRA SALES", "29CKOPR0552C1Z0");
    private final Supplier renuka = supplier("r", "RENUKA PHARMA", "29ABIFR2129L1ZS");
    private final List<Supplier> all = List.of(avenues, mahendra, renuka);

    @Test
    void theRightSupplierGivesNoWarning() {
        assertNull(SupplierCheck.check(new Printed("AVENUES PHARMA DISTRIBUTORS PVT LTD", null, null), avenues, all));
        assertNull(SupplierCheck.check(new Printed("MAHINDRA SALES", null, null), mahendra, all));
        assertNull(SupplierCheck.check(new Printed("unreadable", "29ABIFR2129L1ZS", null), renuka, all));
        assertNull(SupplierCheck.check(new Printed(null, null, "RENUKA PHARMA GSTIN : 29ABIFR2129L1ZS"), renuka, all));
        assertNull(SupplierCheck.check(null, renuka, all));
        assertNull(SupplierCheck.check(new Printed(null, null, "no supplier here"), renuka, all));
    }

    @Test
    void theOtherListedSupplierIsSuggested() {
        var found = SupplierCheck.check(new Printed("AVENUES PHARMA DISTRIBUTORS PRIVATE LIMITED", null, null), renuka, all);
        assertEquals("a", found.suggestedSupplierId());
        assertTrue(found.warning().contains("AVENUES") && found.warning().contains("RENUKA PHARMA is selected"));
    }

    @Test
    void aSupplierThatIsNotListedIsNamed() {
        var found = SupplierCheck.check(new Printed("Vardhman Medisales Private Limited", null, null), renuka, all);
        assertNull(found.suggestedSupplierId());
        assertTrue(found.warning().contains("Vardhman Medisales Private Limited, which is not in your supplier list"));
    }

    private static Supplier supplier(String id, String name, String gstin) {
        return Supplier.builder().id(id).name(name).gstin(gstin).active(true).build();
    }
}
