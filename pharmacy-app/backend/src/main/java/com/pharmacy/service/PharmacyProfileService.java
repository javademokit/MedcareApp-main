package com.pharmacy.service;

import com.pharmacy.web.Dto.BranchRequest;
import com.pharmacy.web.Dto.BranchResponse;
import com.pharmacy.web.Dto.PharmacyProfileResponse;
import com.pharmacy.web.Dto.PharmacyProfileUpdateRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PharmacyProfileService {
    private final BranchService branches;
    private final AuditService audit;

    public PharmacyProfileResponse get() {
        return response(branches.getCurrent());
    }

    public PharmacyProfileResponse update(PharmacyProfileUpdateRequest request, String admin) {
        BranchResponse current = branches.getCurrent();
        BranchResponse updated = branches.updateCurrent(new BranchRequest(current.branchName(),
                request.pharmacyName(), request.pharmacyAddress(), request.drugLicenceNo(), request.gstin(),
                current.email(), current.pharmacistRegNo(), current.panCardNo()), admin);
        audit.log("PHARMACY_PROFILE_UPDATED", "Branch", updated.id(), "Pharmacy identity details updated");
        return response(updated);
    }

    private static PharmacyProfileResponse response(BranchResponse branch) {
        return new PharmacyProfileResponse(branch.pharmacyName(), branch.pharmacyAddress(),
                branch.drugLicenceNo(), branch.gstin(), branch.updatedBy(), branch.updatedAt());
    }
}
