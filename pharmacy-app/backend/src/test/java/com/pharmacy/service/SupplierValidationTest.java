package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.pharmacy.web.Dto.SupplierRequest;
import org.junit.jupiter.api.Test;

class SupplierValidationTest {
    @Test
    void normalizesIndianPhoneAndSupplierIdentifiers() {
        assertEquals("8095042235", SupplierValidation.normalizePhone("080950 42235"));
        assertEquals("8095042235", SupplierValidation.normalizePhone("+91 80950-42235"));
        assertEquals("8095042235", SupplierValidation.normalizePhone("8095042235"));
        assertEquals("29ABCDE1234F1Z5", SupplierValidation.normalizeGstin(" 29abcde1234f1z5 "));
        assertEquals("KA -861-249970", SupplierValidation.normalizeLicence(" ka   -861-249970 "));
        assertEquals("ABCDE1234F", SupplierValidation.normalizePan(" abcde1234f "));
    }

    @Test
    void acceptsValidSupplierAndRejectsMalformedGstinAndPhone() {
        SupplierRequest valid = new SupplierRequest("Example Distributor", "29ABCDE1234F1Z5",
                "KA -861-249970", null, "+91 80950 42235", "Bengaluru", false, "abcde1234f");
        assertNull(SupplierValidation.validate(valid));

        SupplierRequest withoutPan = new SupplierRequest("Example Distributor", "29ABCDE1234F1Z5",
                "KA -861-249970", null, "+91 80950 42235", "Bengaluru", false);
        assertNull(SupplierValidation.validate(withoutPan));

        SupplierRequest badPan = new SupplierRequest("Example Distributor", "29ABCDE1234F1Z5",
                "KA -861-249970", null, "+91 80950 42235", "Bengaluru", false, "1234");
        assertEquals("PAN must be 10 characters, e.g. ABCDE1234F.", SupplierValidation.validate(badPan));

        SupplierRequest badGstin = new SupplierRequest("Example Distributor", "234566",
                "KA-WS-0001", null, "8095042235", "Bengaluru", false);
        assertEquals("GSTIN must be 15 characters, e.g. 29ABCDE1234F1Z5.", SupplierValidation.validate(badGstin));

        SupplierRequest badPhone = new SupplierRequest("Example Distributor", "29ABCDE1234F1Z5",
                "KA-WS-0001", null, "1234", "Bengaluru", false);
        assertEquals("Phone must be a 10-digit Indian mobile number, e.g. 8095042235.", SupplierValidation.validate(badPhone));
    }
}
