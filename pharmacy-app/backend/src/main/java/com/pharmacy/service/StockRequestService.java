package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.PatientGroup;
import com.pharmacy.model.StockRequest;
import com.pharmacy.repo.Repos.BatchRepository;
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
    private final BatchRepository batches;
    private final AuditService audit;
    private final StockAvailabilitySmsService sms;

    public StockRequest create(StockRequestCreate body, String username) {
        validatePatientRange(body.patientGroup(), body.minAgeYears(), body.maxAgeYears());
        String mobileNo = normalizeMobileNo(body.mobileNo());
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
                .medicineId(medicineId).medicineName(medicineName).mobileNo(mobileNo)
                .requestedUnits(body.requestedUnits()).patientGroup(body.patientGroup())
                .minAgeYears(body.minAgeYears()).maxAgeYears(body.maxAgeYears())
                .notes(body.notes()).status("OPEN").requestedBy(username)
                .requestedAt(now).updatedBy(username).updatedAt(now).build());
        audit.log("STOCK_REQUEST", "StockRequest", request.getId(),
                medicineName + ": " + body.requestedUnits() + " units");
        return request;
    }

    static String normalizeMobileNo(String mobileNo) {
        if (mobileNo == null) throw ApiException.bad("Enter a valid mobile number");
        String normalized = mobileNo.trim().replaceAll("[\\s().-]", "");
        if (normalized.startsWith("00")) normalized = "+" + normalized.substring(2);
        if (normalized.matches("[6-9]\\d{9}")) normalized = "+91" + normalized;
        else if (normalized.matches("0[6-9]\\d{9}")) normalized = "+91" + normalized.substring(1);
        else if (normalized.matches("91[6-9]\\d{9}")) normalized = "+" + normalized;
        if (!normalized.matches("\\+[1-9]\\d{7,14}"))
            throw ApiException.bad("Enter a valid mobile number with country code");
        return normalized;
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
        boolean retrySms = "FULFILLED".equals(current) && "FULFILLED".equals(next)
                && !StockAvailabilitySmsService.DeliveryStatus.SUBMITTED.name()
                .equals(request.getSmsNotificationStatus());
        boolean validTransition = switch (next) {
            case "ORDERED" -> "OPEN".equals(current);
            case "FULFILLED" -> "ORDERED".equals(current) || retrySms;
            case "REJECTED" -> "OPEN".equals(current) || "ORDERED".equals(current);
            default -> false;
        };
        if (!validTransition) throw ApiException.conflict("Stock request cannot move from " + current + " to " + next);

        if ("FULFILLED".equals(next) && !retrySms) {
            String medicineId = body.medicineId() == null || body.medicineId().isBlank()
                    ? request.getMedicineId() : body.medicineId().trim();
            if (medicineId == null || medicineId.isBlank())
                throw ApiException.bad("Add this medicine to the catalogue and record stock under Purchases before marking it received.");
            if (request.getMedicineId() != null && !request.getMedicineId().equals(medicineId))
                throw ApiException.bad("Only the medicine on this stock request can be received.");

            Medicine medicine = medicines.findById(medicineId).filter(Medicine::isActive)
                    .orElseThrow(() -> ApiException.notFound("Medicine not found"));
            if (request.getMedicineId() == null
                    && !request.getMedicineName().trim().equalsIgnoreCase(medicine.getBrandName())
                    && (medicine.getGenericName() == null
                    || !request.getMedicineName().trim().equalsIgnoreCase(medicine.getGenericName())))
                throw ApiException.bad("The selected medicine does not match this stock request.");
            if (!batches.existsByBranchIdAndMedicineIdAndStatusAndExpiryDateGreaterThanAndQtyAvailableGreaterThan(
                    branchId, medicine.getId(), "ACTIVE", java.time.LocalDate.now(InventoryService.IST), 0))
                throw ApiException.bad("Record an active, unexpired batch under Purchases before marking this request received.");

            request.setMedicineId(medicine.getId());
            request.setMedicineName(medicine.getBrandName());
        }

        if (!retrySms) request.setStatus(next);
        if (body.adminNote() != null) request.setAdminNote(body.adminNote().trim());
        request.setUpdatedBy(username);
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        request.setUpdatedAt(now);
        StockRequest saved = requests.save(request);
        if (!retrySms) audit.log("STOCK_REQUEST_" + next, "StockRequest", saved.getId(), saved.getMedicineName());
        if ("FULFILLED".equals(next)) {
            saved.setSmsNotificationStatus(sms.sendAvailabilityNotification(saved).name());
            saved.setSmsNotificationUpdatedAt(now);
            saved = requests.save(saved);
        }
        return saved;
    }
}
