package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.PatientGroup;
import com.pharmacy.model.StockRequest;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.StockRequestRepository;
import com.pharmacy.web.Dto.StockRequestCreate;
import com.pharmacy.web.Dto.StockRequestUpdate;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class StockRequestService {
    private static final List<String> ACTIVE_STATUSES = List.of("OPEN", "ORDERED");

    private final StockRequestRepository requests;
    private final MedicineRepository medicines;
    private final AuditService audit;

    public StockRequest create(StockRequestCreate body, String username) {
        validatePatientRange(body.patientGroup(), body.minAgeYears(), body.maxAgeYears());
        String branchId = BranchContext.requireBranchId();
        String medicineName = body.medicineName().trim();
        String medicineId = body.medicineId();
        if (medicineId != null && !medicineId.isBlank()) {
            Medicine medicine = medicines.findById(medicineId).filter(Medicine::isActive)
                    .orElseThrow(() -> ApiException.notFound("Medicine not found"));
            medicineId = medicine.getId();
            medicineName = medicine.getBrandName();
            if (requests.existsByBranchIdAndMedicineIdAndStatusIn(branchId, medicineId, ACTIVE_STATUSES)
                    || requests.existsByBranchIdAndMedicineNameIgnoreCaseAndStatusIn(branchId, medicineName, ACTIVE_STATUSES))
                throw ApiException.conflict("An active restock request already exists for " + medicineName);
        } else if (requests.existsByBranchIdAndMedicineNameIgnoreCaseAndStatusIn(branchId, medicineName, ACTIVE_STATUSES)) {
            throw ApiException.conflict("An active request already exists for " + medicineName);
        }

        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        StockRequest request = requests.save(StockRequest.builder().branchId(branchId)
                .medicineId(medicineId).medicineName(medicineName)
                .requestedUnits(body.requestedUnits()).patientGroup(body.patientGroup())
                .minAgeYears(body.minAgeYears()).maxAgeYears(body.maxAgeYears())
                .notes(body.notes()).status("OPEN").requestedBy(username)
                .requestedAt(now).updatedBy(username).updatedAt(now).build());
        audit.log("STOCK_REQUEST", "StockRequest", request.getId(),
                medicineName + ": " + body.requestedUnits() + " units");
        return request;
    }

    static void validatePatientRange(PatientGroup patientGroup, Integer minAgeYears, Integer maxAgeYears) {
        if ((minAgeYears != null || maxAgeYears != null) && patientGroup == null)
            throw ApiException.bad("Choose a patient group when specifying an age range");
        if (minAgeYears != null && maxAgeYears != null && minAgeYears > maxAgeYears)
            throw ApiException.bad("Minimum age cannot be greater than maximum age");
        if (patientGroup == PatientGroup.PEDIATRIC && (minAgeYears != null && minAgeYears >= 18
                || maxAgeYears != null && maxAgeYears >= 18))
            throw ApiException.bad("Pediatric age range must be under 18 years");
        if (patientGroup == PatientGroup.ADULT && (minAgeYears != null && minAgeYears < 18
                || maxAgeYears != null && maxAgeYears < 18))
            throw ApiException.bad("Adult age range must be 18 years or older");
    }

    public List<StockRequest> mine(String username) {
        return requests.findAllByBranchIdAndRequestedByOrderByRequestedAtDesc(
                BranchContext.requireBranchId(), username);
    }

    public List<StockRequest> all() {
        return requests.findAllByBranchIdOrderByRequestedAtDesc(BranchContext.requireBranchId());
    }

    public StockRequest update(String id, StockRequestUpdate body, String username) {
        String branchId = BranchContext.requireBranchId();
        StockRequest request = requests.findById(id).filter(item -> branchId.equals(item.getBranchId()))
                .orElseThrow(() -> ApiException.notFound("Stock request not found"));
        String current = request.getStatus();
        String next = body.status();
        boolean validTransition = switch (next) {
            case "ORDERED" -> "OPEN".equals(current);
            case "FULFILLED" -> "ORDERED".equals(current);
            case "REJECTED" -> "OPEN".equals(current) || "ORDERED".equals(current);
            default -> false;
        };
        if (!validTransition) throw ApiException.conflict("Stock request cannot move from " + current + " to " + next);

        request.setStatus(next);
        if (body.adminNote() != null) request.setAdminNote(body.adminNote().trim());
        request.setUpdatedBy(username);
        request.setUpdatedAt(LocalDateTime.now(InventoryService.IST));
        StockRequest saved = requests.save(request);
        audit.log("STOCK_REQUEST_" + next, "StockRequest", saved.getId(), saved.getMedicineName());
        return saved;
    }
}
