package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Medicine;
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
        String medicineName = body.medicineName().trim();
        String medicineId = body.medicineId();
        if (medicineId != null && !medicineId.isBlank()) {
            Medicine medicine = medicines.findById(medicineId).filter(Medicine::isActive)
                    .orElseThrow(() -> ApiException.notFound("Medicine not found"));
            medicineId = medicine.getId();
            medicineName = medicine.getBrandName();
            if (requests.existsByMedicineIdAndStatusIn(medicineId, ACTIVE_STATUSES)
                    || requests.existsByMedicineNameIgnoreCaseAndStatusIn(medicineName, ACTIVE_STATUSES))
                throw ApiException.conflict("An active restock request already exists for " + medicineName);
        } else if (requests.existsByMedicineNameIgnoreCaseAndStatusIn(medicineName, ACTIVE_STATUSES)) {
            throw ApiException.conflict("An active request already exists for " + medicineName);
        }

        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        StockRequest request = requests.save(StockRequest.builder().medicineId(medicineId).medicineName(medicineName)
                .requestedUnits(body.requestedUnits()).notes(body.notes()).status("OPEN").requestedBy(username)
                .requestedAt(now).updatedBy(username).updatedAt(now).build());
        audit.log("STOCK_REQUEST", "StockRequest", request.getId(),
                medicineName + ": " + body.requestedUnits() + " units");
        return request;
    }

    public List<StockRequest> mine(String username) {
        return requests.findAllByRequestedByOrderByRequestedAtDesc(username);
    }

    public List<StockRequest> all() {
        return requests.findAllByOrderByRequestedAtDesc();
    }

    public StockRequest update(String id, StockRequestUpdate body, String username) {
        StockRequest request = requests.findById(id).orElseThrow(() -> ApiException.notFound("Stock request not found"));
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
