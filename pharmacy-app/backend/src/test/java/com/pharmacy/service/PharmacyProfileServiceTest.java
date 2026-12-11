package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.web.Dto.BranchRequest;
import com.pharmacy.web.Dto.BranchResponse;
import com.pharmacy.web.Dto.PharmacyProfileUpdateRequest;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PharmacyProfileServiceTest {
    @Mock private BranchService branches;
    @Mock private AuditService audit;
    private PharmacyProfileService service;

    @BeforeEach
    void setUp() {
        service = new PharmacyProfileService(branches, audit);
    }

    @Test
    void returnsAnEmptyProfileUntilTheAdminConfiguresIt() {
        when(branches.getCurrent()).thenReturn(new BranchResponse(
                "branch-1", "Main", "", "", "", "", true, null, null, null, ""));

        var profile = service.get();

        assertEquals("", profile.pharmacyName());
        assertEquals("", profile.pharmacyAddress());
        assertEquals("", profile.drugLicenceNo());
        assertEquals("", profile.gstin());
    }

    @Test
    void savesNormalizedPharmacyIdentityAndAuditMetadata() {
        when(branches.getCurrent()).thenReturn(new BranchResponse(
                "branch-1", "Main", "Old Name", "Old Address", "KA-12345", "29ABCDE1234F1Z5",
                true, "admin", LocalDateTime.now(), "shop@example.com", "KA-861-249970"));
        when(branches.updateCurrent(any(BranchRequest.class), eq("admin"))).thenReturn(new BranchResponse(
                "branch-1", "Main", "Sunrise Pharmacy", "12 Main Road\nBengaluru",
                "KA -861-249970", "29ABCDE1234F1Z5", true, "admin", LocalDateTime.now(), "shop@example.com",
                "KA-861-249970"));
        var request = new PharmacyProfileUpdateRequest(
                "  Sunrise   Pharmacy ", "  12 Main Road\nBengaluru  ", "ka -861-249970", "29abcde1234f1z5");

        var profile = service.update(request, "admin");

        assertEquals("Sunrise Pharmacy", profile.pharmacyName());
        assertEquals("12 Main Road\nBengaluru", profile.pharmacyAddress());
        assertEquals("KA -861-249970", profile.drugLicenceNo());
        assertEquals("29ABCDE1234F1Z5", profile.gstin());
        var branchRequest = org.mockito.ArgumentCaptor.forClass(BranchRequest.class);
        verify(branches).updateCurrent(branchRequest.capture(), eq("admin"));
        assertEquals("shop@example.com", branchRequest.getValue().email());
        assertEquals("KA-861-249970", branchRequest.getValue().pharmacistRegNo());
        verify(audit).log("PHARMACY_PROFILE_UPDATED", "Branch", "branch-1",
                "Pharmacy identity details updated");
    }

    @Test
    void requiresAnActiveBranchForProfileUpdates() {
        when(branches.getCurrent()).thenThrow(ApiException.bad("Branch not selected"));
        var update = new PharmacyProfileUpdateRequest(
                "Sunrise Pharmacy", "12 Main Road", "invalid", "invalid");
        assertThrows(ApiException.class, () -> service.update(update, "admin"));
    }
}
