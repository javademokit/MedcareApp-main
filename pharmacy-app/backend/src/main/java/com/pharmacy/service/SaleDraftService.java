package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.SaleDraft;
import com.pharmacy.repo.Repos.SaleDraftRepository;
import com.pharmacy.web.Dto.SaleDraftItemRequest;
import com.pharmacy.web.Dto.SaleDraftRequest;
import com.pharmacy.web.Dto.SaleDraftResponse;
import com.pharmacy.web.Dto.SaleDraftSummary;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SaleDraftService {
    private final SaleDraftRepository drafts;

    public List<SaleDraftSummary> list(String username) {
        String branchId = BranchContext.requireBranchId();
        return drafts.findAllByBranchIdAndCreatedByOrderByUpdatedAtDesc(branchId, username).stream()
                .map(draft -> new SaleDraftSummary(draft.getId(), draft.getUpdatedAt(), draft.getCustomerName(),
                        draft.getCustomerPhone(), draft.getItems().size()))
                .toList();
    }

    public SaleDraftResponse get(String id, String username) {
        return toResponse(findOwned(id, username));
    }

    public SaleDraftResponse create(SaleDraftRequest request, String username) {
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        SaleDraft draft = new SaleDraft();
        draft.setBranchId(BranchContext.requireBranchId());
        draft.setCreatedBy(username);
        draft.setCreatedAt(now);
        return toResponse(saveRequest(draft, request, now));
    }

    public SaleDraftResponse update(String id, SaleDraftRequest request, String username) {
        SaleDraft draft = findOwned(id, username);
        return toResponse(saveRequest(draft, request, LocalDateTime.now(InventoryService.IST)));
    }

    public void delete(String id, String username) {
        drafts.delete(findOwned(id, username));
    }

    private SaleDraft findOwned(String id, String username) {
        return drafts.findByIdAndBranchIdAndCreatedBy(id, BranchContext.requireBranchId(), username)
                .orElseThrow(() -> ApiException.notFound("Saved invoice draft not found"));
    }

    private SaleDraft saveRequest(SaleDraft draft, SaleDraftRequest request, LocalDateTime now) {
        draft.setCustomerName(request.customerName());
        draft.setCustomerPhone(request.customerPhone());
        draft.setCustomerAddress(request.customerAddress());
        draft.setPatientType(request.patientType());
        draft.setPatientAge(request.patientAge());
        draft.setDoctorName(request.doctorName());
        draft.setDoctorRegNo(request.doctorRegNo());
        draft.setDispensingPharmacistUsername(request.dispensingPharmacistUsername());
        draft.setInterState(request.interState());
        draft.setPaymentMode(request.paymentMode());
        draft.setItems(request.items().stream().map(this::toItem).toList());
        draft.setUpdatedAt(now);
        return drafts.save(draft);
    }

    private SaleDraft.Item toItem(SaleDraftItemRequest item) {
        return SaleDraft.Item.builder()
                .medicineId(item.medicineId())
                .qty(item.qty())
                .saleUnit(item.saleUnit())
                .discountAmountPerPack(item.discountAmountPerPack())
                .discountDraft(item.discountDraft())
                .appliedDiscountPercent(item.appliedDiscountPercent())
                .brandName(item.brandName())
                .genericName(item.genericName())
                .dosageForm(item.dosageForm())
                .schedule(item.schedule())
                .gstPercent(item.gstPercent())
                .unitsPerPack(item.unitsPerPack())
                .stock(item.stock())
                .mrp(item.mrp())
                .nearestExpiry(item.nearestExpiry())
                .patientGroup(item.patientGroup())
                .build();
    }

    private SaleDraftResponse toResponse(SaleDraft draft) {
        List<SaleDraftItemRequest> items = draft.getItems().stream()
                .map(item -> new SaleDraftItemRequest(item.getMedicineId(), item.getQty(), item.getSaleUnit(),
                        item.getDiscountAmountPerPack(), item.getDiscountDraft(), item.getAppliedDiscountPercent(),
                        item.getBrandName(), item.getGenericName(), item.getDosageForm(), item.getSchedule(),
                        item.getGstPercent(), item.getUnitsPerPack(), item.getStock(), item.getMrp(),
                        item.getNearestExpiry(), item.getPatientGroup()))
                .toList();
        return new SaleDraftResponse(draft.getId(), draft.getCreatedAt(), draft.getUpdatedAt(),
                draft.getCustomerName(), draft.getCustomerPhone(), draft.getCustomerAddress(),
                draft.getPatientType(), draft.getPatientAge(), draft.getDoctorName(), draft.getDoctorRegNo(),
                draft.getDispensingPharmacistUsername(), draft.isInterState(), draft.getPaymentMode(), items);
    }
}
