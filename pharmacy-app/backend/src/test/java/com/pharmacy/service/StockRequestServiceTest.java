package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.PatientGroup;
import com.pharmacy.model.StockRequest;
import com.pharmacy.repo.Repos.BatchRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.StockRequestRepository;
import com.pharmacy.web.Dto.StockRequestCreate;
import com.pharmacy.web.Dto.StockRequestUpdate;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StockRequestServiceTest {
    @Mock private StockRequestRepository requests;
    @Mock private MedicineRepository medicines;
    @Mock private BatchRepository batches;
    @Mock private AuditService audit;
    @Mock private StockAvailabilitySmsService sms;
    private StockRequestService service;

    @BeforeEach
    void setUp() {
        service = new StockRequestService(requests, medicines, batches, audit, sms);
        BranchContextTestSupport.setBranch("branch-1");
    }

    @AfterEach
    void clearBranch() {
        BranchContextTestSupport.clear();
    }

    @Test
    void requestUsesCanonicalMedicineNameAndRecordsRequester() {
        Medicine medicine = Medicine.builder().id("m-1").brandName("Crocin Advance").active(true).build();
        when(medicines.findById("m-1")).thenReturn(Optional.of(medicine));
        when(requests.existsByBranchIdAndMedicineIdAndStatusIn(eq("branch-1"), eq("m-1"), anyCollection())).thenReturn(false);
        when(requests.existsByBranchIdAndMedicineNameIgnoreCaseAndStatusIn(
                eq("branch-1"), eq("Crocin Advance"), anyCollection())).thenReturn(false);
        when(requests.save(any(StockRequest.class))).thenAnswer(call -> call.getArgument(0));

        StockRequest result = service.create(new StockRequestCreate(
                "m-1", "wrong label", "98765 43210", 40, "Out of stock",
                PatientGroup.PEDIATRIC, 2, 12), "cashier");

        assertEquals("Crocin Advance", result.getMedicineName());
        assertEquals("m-1", result.getMedicineId());
        assertEquals("+919876543210", result.getMobileNo());
        assertEquals(40, result.getRequestedUnits());
        assertEquals("OPEN", result.getStatus());
        assertEquals("cashier", result.getRequestedBy());
        assertEquals(PatientGroup.PEDIATRIC, result.getPatientGroup());
        assertEquals(2, result.getMinAgeYears());
        assertEquals(12, result.getMaxAgeYears());
    }

    @Test
    void activeRequestCannotBeSubmittedTwice() {
        Medicine medicine = Medicine.builder().id("m-1").brandName("Crocin Advance").active(true).build();
        when(medicines.findById("m-1")).thenReturn(Optional.of(medicine));
        when(requests.existsByBranchIdAndMedicineIdAndStatusIn(
                eq("branch-1"), eq("m-1"), anyCollection())).thenReturn(true);

        assertThrows(ApiException.class,
                () -> service.create(new StockRequestCreate(
                        "m-1", "Crocin Advance", "9876543210", 40, null, null, null, null), "cashier"));
    }

    @Test
    void rejectsInvalidMobileNumber() {
        assertEquals("+919876543210", StockRequestService.normalizeMobileNo("09876543210"));
        assertThrows(ApiException.class, () -> service.create(new StockRequestCreate(
                null, "New medicine", "123", 1, null, null, null, null), "cashier"));
    }

    @Test
    void rejectsAgeRangeWithoutPatientGroup() {
        assertThrows(ApiException.class,
                () -> StockRequestService.validatePatientRange(null, 2, 12));
    }

    @Test
    void rejectsInvalidAgeRangesForSelectedGroup() {
        assertThrows(ApiException.class,
                () -> StockRequestService.validatePatientRange(PatientGroup.PEDIATRIC, 2, 18));
        assertThrows(ApiException.class,
                () -> StockRequestService.validatePatientRange(PatientGroup.ADULT, 0, 40));
        assertThrows(ApiException.class,
                () -> StockRequestService.validatePatientRange(PatientGroup.ADULT, 50, 20));
    }

    @Test
    void requestMustBeOrderedBeforeItCanBeFulfilled() {
        StockRequest request = StockRequest.builder().id("request-1").branchId("branch-1")
                .medicineName("Crocin").status("OPEN").build();
        when(requests.findById("request-1")).thenReturn(Optional.of(request));
        when(requests.save(any(StockRequest.class))).thenAnswer(call -> call.getArgument(0));

        assertThrows(ApiException.class,
                () -> service.update("request-1", new StockRequestUpdate("FULFILLED", null, null), "admin"));
        StockRequest updated = service.update("request-1", new StockRequestUpdate("ORDERED", "PO-123", null), "admin");

        assertEquals("ORDERED", updated.getStatus());
        assertEquals("PO-123", updated.getAdminNote());
        assertEquals("admin", updated.getUpdatedBy());
    }

    @Test
    void fulfillmentSubmitsAvailabilitySmsAndRecordsItsStatus() {
        StockRequest request = StockRequest.builder().id("request-1").branchId("branch-1")
                .medicineId("m-1").medicineName("Crocin").mobileNo("+919876543210").status("ORDERED").build();
        when(requests.findById("request-1")).thenReturn(Optional.of(request));
        when(medicines.findById("m-1"))
                .thenReturn(Optional.of(Medicine.builder().id("m-1").brandName("Crocin").active(true).build()));
        when(batches.existsByBranchIdAndMedicineIdAndStatusAndExpiryDateGreaterThanAndQtyAvailableGreaterThan(
                eq("branch-1"), eq("m-1"), eq("ACTIVE"), any(LocalDate.class), eq(0))).thenReturn(true);
        when(requests.save(any(StockRequest.class))).thenAnswer(call -> call.getArgument(0));
        when(sms.sendAvailabilityNotification(request))
                .thenReturn(StockAvailabilitySmsService.DeliveryStatus.SUBMITTED);

        StockRequest updated = service.update("request-1", new StockRequestUpdate("FULFILLED", null, null), "admin");

        assertEquals("FULFILLED", updated.getStatus());
        assertEquals("SUBMITTED", updated.getSmsNotificationStatus());
    }

    @Test
    void cannotFulfillUntilActiveUnexpiredStockIsRecorded() {
        StockRequest request = StockRequest.builder().id("request-1").branchId("branch-1")
                .medicineId("m-1").medicineName("Crocin").status("ORDERED").build();
        when(requests.findById("request-1")).thenReturn(Optional.of(request));
        when(medicines.findById("m-1"))
                .thenReturn(Optional.of(Medicine.builder().id("m-1").brandName("Crocin").active(true).build()));
        when(batches.existsByBranchIdAndMedicineIdAndStatusAndExpiryDateGreaterThanAndQtyAvailableGreaterThan(
                eq("branch-1"), eq("m-1"), eq("ACTIVE"), any(LocalDate.class), eq(0))).thenReturn(false);

        assertThrows(ApiException.class,
                () -> service.update("request-1", new StockRequestUpdate("FULFILLED", null, null), "admin"));
    }

    @Test
    void fulfillmentLinksNewCatalogMedicineToRequest() {
        StockRequest request = StockRequest.builder().id("request-1").branchId("branch-1")
                .medicineName("New medicine").status("ORDERED").build();
        Medicine medicine = Medicine.builder().id("m-2").brandName("New medicine").active(true).build();
        when(requests.findById("request-1")).thenReturn(Optional.of(request));
        when(medicines.findById("m-2")).thenReturn(Optional.of(medicine));
        when(batches.existsByBranchIdAndMedicineIdAndStatusAndExpiryDateGreaterThanAndQtyAvailableGreaterThan(
                eq("branch-1"), eq("m-2"), eq("ACTIVE"), any(LocalDate.class), eq(0))).thenReturn(true);
        when(requests.save(any(StockRequest.class))).thenAnswer(call -> call.getArgument(0));
        when(sms.sendAvailabilityNotification(request))
                .thenReturn(StockAvailabilitySmsService.DeliveryStatus.NOT_CONFIGURED);

        StockRequest updated = service.update("request-1",
                new StockRequestUpdate("FULFILLED", null, "m-2"), "admin");

        assertEquals("m-2", updated.getMedicineId());
        assertEquals("New medicine", updated.getMedicineName());
        assertEquals("FULFILLED", updated.getStatus());
    }

    @Test
    void fulfillmentCanRetrySmsWhenPreviousAttemptWasNotSubmitted() {
        StockRequest request = StockRequest.builder().id("request-1").branchId("branch-1")
                .medicineName("Crocin").mobileNo("+919876543210").status("FULFILLED")
                .smsNotificationStatus("NOT_CONFIGURED").build();
        when(requests.findById("request-1")).thenReturn(Optional.of(request));
        when(requests.save(any(StockRequest.class))).thenAnswer(call -> call.getArgument(0));
        when(sms.sendAvailabilityNotification(request))
                .thenReturn(StockAvailabilitySmsService.DeliveryStatus.SUBMITTED);

        StockRequest updated = service.update("request-1", new StockRequestUpdate("FULFILLED", null, null), "admin");

        assertEquals("SUBMITTED", updated.getSmsNotificationStatus());
    }
}
