package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Batch;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.PatientType;
import com.pharmacy.model.Sale;
import com.pharmacy.model.User;
import com.pharmacy.repo.Repos.UserRepository;
import com.pharmacy.web.Dto.PharmacyProfileResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;

class SalesServicePricingTest {
    @Test
    void onePackOf118WithTenRupeesOffTotals108() {
        BigDecimal discount = SalesService.discountAmountForUnits(new BigDecimal("10"), 5, 5);
        BigDecimal discounted = SalesService.discountedLineTotal(new BigDecimal("118.00"), discount);

        assertEquals(new BigDecimal("10.00"), discount);
        assertEquals(new BigDecimal("108.00"), discounted);
        assertEquals(new BigDecimal("108.00"), SalesService.roundGrandTotal(discounted));
    }

    @Test
    void appliesPackDiscountProportionallyToLooseUnits() {
        BigDecimal discount = SalesService.discountAmountForUnits(new BigDecimal("10"), 1, 5);
        BigDecimal discounted = SalesService.discountedLineTotal(new BigDecimal("23.60"), discount);

        assertEquals(new BigDecimal("2.00"), discount);
        assertEquals(new BigDecimal("21.60"), discounted);
    }

    @Test
    void tabletPacksCanBeSplitIntoIndividualTablets() {
        Medicine medicine = Medicine.builder().brandName("Test tablets").dosageForm("Tablet").unitsPerPack(10).build();

        assertDoesNotThrow(() -> SalesService.validateSaleQuantity(medicine, 5));
        assertEquals(15, SalesService.sellableUnitsForBatch(medicine, Batch.builder().qtyAvailable(15).build()));
    }

    @Test
    void syrupMustBeSoldAsWholeBottlesAndPartialStockIsNotSellable() {
        Medicine medicine = Medicine.builder().brandName("Test syrup").dosageForm("Syrup").unitsPerPack(100).build();
        Medicine existingMisspelling = Medicine.builder().brandName("Legacy syrup")
                .dosageForm("sysroup").unitsPerPack(100).build();

        assertThrows(ApiException.class, () -> SalesService.validateSaleQuantity(medicine, 5));
        assertThrows(ApiException.class, () -> SalesService.validateSaleQuantity(existingMisspelling, 5));
        assertDoesNotThrow(() -> SalesService.validateSaleQuantity(medicine, 100));
        assertEquals(100, SalesService.sellableUnitsForBatch(medicine, Batch.builder().qtyAvailable(150).build()));
    }

    @Test
    void acceptsPatientAgeAtPediatricAndAdultBoundary() {
        assertDoesNotThrow(() -> SalesService.validatePatientDetails(PatientType.PEDIATRIC, 17));
        assertDoesNotThrow(() -> SalesService.validatePatientDetails(PatientType.ADULT, 18));
    }

    @Test
    void patientTypeAndAgeAreOptionalIndependently() {
        assertDoesNotThrow(() -> SalesService.validatePatientDetails(PatientType.PEDIATRIC, null));
        assertDoesNotThrow(() -> SalesService.validatePatientDetails(null, 8));
    }

    @Test
    void patientAndDoctorNamesAreRequiredOnlyForStatutorySchedules() {
        assertFalse(SalesService.requiresStatutoryDetails("H"));
        assertTrue(SalesService.requiresStatutoryDetails("H1"));
        assertTrue(SalesService.requiresStatutoryDetails("X"));
        assertTrue(SalesService.requiresStatutoryDetails("NDPS"));
        assertDoesNotThrow(() -> SalesService.validateStatutoryRegisterDetails(false, null, null));
        assertThrows(ApiException.class, () -> SalesService.validateStatutoryRegisterDetails(true, null, "Doctor"));
        assertDoesNotThrow(() -> SalesService.validateStatutoryRegisterDetails(true, "Patient", "Doctor"));
    }

    @Test
    void validatesRequiredIndianMobileNumber() {
        assertEquals("9876543210", PatientService.normalizePhone("+91 9876543210"));
        assertThrows(ApiException.class, () -> PatientService.normalizePhone(""));
        assertThrows(ApiException.class, () -> PatientService.normalizePhone("123"));
    }

    @Test
    void rejectsAgeThatConflictsWithPatientType() {
        assertThrows(ApiException.class, () -> SalesService.validatePatientDetails(PatientType.PEDIATRIC, 18));
        assertThrows(ApiException.class, () -> SalesService.validatePatientDetails(PatientType.ADULT, 17));
    }

    @Test
    void rejectsAgeOutsideSupportedRange() {
        assertThrows(ApiException.class, () -> SalesService.validatePatientDetails(PatientType.PEDIATRIC, -1));
        assertThrows(ApiException.class, () -> SalesService.validatePatientDetails(PatientType.ADULT, 121));
    }

    @Test
    void appliesConfiguredDiscountCapsByRole() {
        var cashier = new TestingAuthenticationToken("cashier", "", "ROLE_CASHIER");
        var pharmacist = new TestingAuthenticationToken("pharmacist", "", "ROLE_PHARMACIST");
        var manager = new TestingAuthenticationToken("manager", "", "ROLE_MANAGER");
        var admin = new TestingAuthenticationToken("admin", "", "ROLE_ADMIN");

        assertEquals(30, SalesService.discountCap(cashier, 30, 50, 50));
        assertEquals(50, SalesService.discountCap(pharmacist, 30, 50, 50));
        assertEquals(30, SalesService.discountCap(manager, 30, 50, 50));
        assertEquals(50, SalesService.discountCap(admin, 30, 50, 50));
    }

    @Test
    void interStateSaleUsesIgstWhileLocalSaleUsesCgstAndSgst() {
        Medicine medicine = Medicine.builder().brandName("Test").unitsPerPack(1).gstPercent(new BigDecimal("18")).build();
        Batch batch = Batch.builder().batchNo("TEST-1").expiryDate(LocalDate.of(2030, 1, 1))
                .mrp(new BigDecimal("118.00")).build();

        var local = SalesService.buildLine(medicine, batch, 1, BigDecimal.ZERO, false);
        var interState = SalesService.buildLine(medicine, batch, 1, BigDecimal.ZERO, true);

        assertEquals(new BigDecimal("9.00"), local.getCgst());
        assertEquals(new BigDecimal("9.00"), local.getSgst());
        assertEquals(new BigDecimal("0.00"), local.getIgst());
        assertEquals(new BigDecimal("0.00"), interState.getCgst());
        assertEquals(new BigDecimal("0.00"), interState.getSgst());
        assertEquals(new BigDecimal("18.00"), interState.getIgst());
        assertEquals(new BigDecimal("118.00"), local.getTotal());
        assertEquals(new BigDecimal("118.00"), interState.getTotal());
        assertEquals(local.getTotal(), interState.getTotal());
    }

    @Test
    void legacyInvoicesUseCurrentPharmacyDetailsWithoutReplacingExistingSnapshots() {
        var profile = new PharmacyProfileResponse(
                "SRI SAI PHARMA", "Whitefield 560049", "KA-861-249970", "29BXBPR6933E1Z2", "admin", null);
        Sale legacySale = SalesService.applyPharmacyProfileFallback(Sale.builder().build(), profile);

        assertEquals("SRI SAI PHARMA", legacySale.getPharmacyName());
        assertEquals("Whitefield 560049", legacySale.getPharmacyAddress());
        assertEquals("KA-861-249970", legacySale.getPharmacyDrugLicenceNo());
        assertEquals("29BXBPR6933E1Z2", legacySale.getPharmacyGstin());

        Sale snapshottedSale = SalesService.applyPharmacyProfileFallback(
                Sale.builder().pharmacyName("Previous Pharmacy").pharmacyAddress("Previous address")
                        .pharmacyDrugLicenceNo("OLD-DL").pharmacyGstin("OLD-GSTIN").build(),
                profile);
        assertEquals("Previous Pharmacy", snapshottedSale.getPharmacyName());
        assertEquals("Previous address", snapshottedSale.getPharmacyAddress());
        assertEquals("OLD-DL", snapshottedSale.getPharmacyDrugLicenceNo());
        assertEquals("OLD-GSTIN", snapshottedSale.getPharmacyGstin());
    }

    @Test
    void requiresARealPharmacistRegistrationNumberForPrescriptionSales() {
        assertThrows(ApiException.class, () -> SalesService.validatePharmacistRegistration(null));
        assertThrows(ApiException.class, () -> SalesService.validatePharmacistRegistration("  "));
        assertDoesNotThrow(() -> SalesService.validatePharmacistRegistration("KA-861-249970"));
    }

    @Test
    void adminCanSelectOnlyAnActivePharmacistFromTheSameBranchForDispensing() {
        var admin = new TestingAuthenticationToken("admin", "", "ROLE_ADMIN");
        User currentUser = User.builder().username("admin").roles(Set.of("ADMIN")).build();
        User pharmacist = User.builder().username("pharmacist1").roles(Set.of("PHARMACIST"))
                .branchId("branch-1").pharmacistRegNo("KA-861-249970").active(true).build();
        UserRepository users = mock(UserRepository.class);
        when(users.findByUsername("pharmacist1")).thenReturn(Optional.of(pharmacist));

        assertSame(pharmacist, SalesService.resolveDispensingPharmacist(
                admin, currentUser, "branch-1", "pharmacist1", users));
        assertThrows(ApiException.class, () -> SalesService.resolveDispensingPharmacist(
                admin, currentUser, "branch-2", "pharmacist1", users));
    }

    @Test
    void adminCannotBillRestrictedMedicineWithoutSelectingRegisteredPharmacist() {
        var admin = new TestingAuthenticationToken("admin", "", "ROLE_ADMIN");
        User currentUser = User.builder().username("admin").roles(Set.of("ADMIN")).build();
        UserRepository users = mock(UserRepository.class);

        assertNull(SalesService.resolveDispensingPharmacist(
                admin, currentUser, "branch-1", "", users));
    }
}
