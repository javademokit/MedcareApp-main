package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.*;
import com.pharmacy.repo.Repos.*;
import com.pharmacy.web.Dto.BranchRequest;
import com.pharmacy.web.Dto.BranchResponse;
import jakarta.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.CompoundIndexDefinition;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.bson.Document;

@Service
@RequiredArgsConstructor
public class BranchService {
    private static final String PROFILE_ID = "pharmacy-profile";

    private final BranchRepository branches;
    private final PharmacySettingsRepository settings;
    private final UserRepository users;
    private final MongoTemplate mongo;
    private final AuditService audit;

    @PostConstruct
    void initialize() {
        dropLegacyIndex(Batch.class, "med_batch");
        dropLegacyIndex(Grn.class, "supplier_invoice");
        if (branches.count() == 0) {
            PharmacySettings profile = settings.findById(PROFILE_ID).orElse(null);
            LocalDateTime now = LocalDateTime.now(InventoryService.IST);
            Branch branch = branches.save(Branch.builder().branchName("Main Branch")
                    .pharmacyName(profile == null ? "" : value(profile.getPharmacyName()))
                    .pharmacyAddress(profile == null ? "" : value(profile.getPharmacyAddress()))
                    .drugLicenceNo(profile == null ? "" : value(profile.getDrugLicenceNo()))
                    .gstin(profile == null ? "" : value(profile.getGstin()))
                    .active(true).createdBy("system").createdAt(now)
                    .updatedBy(profile == null ? null : profile.getUpdatedBy())
                    .updatedAt(profile == null ? now : profile.getUpdatedAt()).build());
            migrateLegacyData(branch.getId());
        }
        ensureCompoundIndex(Batch.class, "branch_med_batch",
                new Document("branchId", 1).append("medicineId", 1).append("batchNo", 1));
        ensureCompoundIndex(Grn.class, "branch_supplier_invoice",
                new Document("branchId", 1).append("supplierId", 1).append("supplierInvoiceNo", 1));
        migrateExistingPharmacistRegistrations();
    }

    public List<BranchResponse> list() {
        return branches.findAll().stream()
                .filter(Branch::isActive)
                .sorted(Comparator.comparing(Branch::getBranchName, String.CASE_INSENSITIVE_ORDER))
                .map(BranchService::response).toList();
    }

    public BranchResponse create(BranchRequest request, String actor) {
        Branch branch = validatedBranch(request, null, actor);
        branch.setCreatedBy(actor);
        branch.setCreatedAt(LocalDateTime.now(InventoryService.IST));
        branch.setActive(true);
        Branch saved = branches.save(branch);
        if (branches.count() == 1) migrateLegacyData(saved.getId());
        audit.log("BRANCH_CREATED", "Branch", saved.getId(), saved.getBranchName());
        return response(saved);
    }

    public BranchResponse update(String id, BranchRequest request, String actor) {
        Branch existing = branches.findById(id).filter(Branch::isActive)
                .orElseThrow(() -> ApiException.notFound("Branch not found"));
        Branch updated = validatedBranch(request, id, actor);
        if (updated.getPharmacistRegNo() == null) {
            updated.setPharmacistRegNo(existing.getPharmacistRegNo());
        }
        if (updated.getPanCardNo() == null) {
            updated.setPanCardNo(existing.getPanCardNo());
        }
        updated.setId(existing.getId());
        updated.setCreatedBy(existing.getCreatedBy());
        updated.setCreatedAt(existing.getCreatedAt());
        updated.setActive(existing.isActive());
        Branch saved = branches.save(updated);
        audit.log("BRANCH_UPDATED", "Branch", saved.getId(), saved.getBranchName());
        return response(saved);
    }

    public BranchResponse getCurrent() {
        return branches.findById(BranchContext.requireBranchId()).filter(Branch::isActive)
                .map(BranchService::response)
                .orElseThrow(() -> ApiException.notFound("Branch not found"));
    }

    public BranchResponse updateCurrent(BranchRequest request, String actor) {
        return update(BranchContext.requireBranchId(), request, actor);
    }

    private Branch validatedBranch(BranchRequest request, String existingId, String actor) {
        String branchName = clean(request.branchName());
        String name = clean(request.pharmacyName());
        String address = request.pharmacyAddress().trim();
        String licence = SupplierValidation.normalizeLicence(request.drugLicenceNo());
        String pharmacistRegNo = request.pharmacistRegNo() == null ? "" : request.pharmacistRegNo().trim();
        String gstin = SupplierValidation.normalizeGstin(request.gstin());
        String panCardNo = SupplierValidation.normalizePan(request.panCardNo());
        String email = clean(request.email());
        if (branchName.isBlank()) throw ApiException.bad("Branch name is required.");
        if (name.isBlank()) throw ApiException.bad("Pharmacy name is required.");
        if (address.isBlank()) throw ApiException.bad("Pharmacy address is required.");
        if (existingId == null && pharmacistRegNo.isBlank())
            throw ApiException.bad("Pharmacist registration number is required.");
        String licenceError = SupplierValidation.licenceError(licence);
        if (licenceError != null) throw ApiException.bad(licenceError);
        String gstinError = SupplierValidation.gstinError(gstin);
        if (gstinError != null) throw ApiException.bad(gstinError);
        String panError = SupplierValidation.panError(panCardNo);
        if (panError != null) throw ApiException.bad(panError);
        boolean duplicate = branches.findAll().stream().anyMatch(branch ->
                !branch.getId().equals(existingId) && branch.isActive()
                        && branchName.equalsIgnoreCase(branch.getBranchName()));
        if (duplicate) throw ApiException.conflict("A branch with this name already exists.");
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        return Branch.builder().branchName(branchName).pharmacyName(name).pharmacyAddress(address)
                .email(email.isBlank() ? null : email).drugLicenceNo(licence)
                .pharmacistRegNo(pharmacistRegNo.isBlank() ? null : pharmacistRegNo).gstin(gstin)
                .panCardNo(panCardNo.isBlank() ? null : panCardNo)
                .updatedBy(actor).updatedAt(now).build();
    }

    private void migrateLegacyData(String branchId) {
        users.findAll().stream().filter(user -> user.getBranchId() == null || user.getBranchId().isBlank())
                .forEach(user -> {
                    user.setBranchId(branchId);
                    users.save(user);
                });
        migrateCollection(Batch.class, branchId);
        migrateCollection(Sale.class, branchId);
        migrateCollection(Grn.class, branchId);
        migrateCollection(SupplierPayment.class, branchId);
        migrateCollection(Patient.class, branchId);
        migrateCollection(StockRequest.class, branchId);
        migrateCollection(RegisterEntry.class, branchId);
        migrateCollection(StockMovement.class, branchId);
    }

    void migrateExistingPharmacistRegistrations() {
        List<User> pharmacists = users.findAll().stream()
                .filter(User::isActive)
                .filter(user -> user.getRoles() != null && user.getRoles().contains("PHARMACIST"))
                .filter(user -> user.getBranchId() != null && !user.getBranchId().isBlank())
                .filter(user -> user.getPharmacistRegNo() != null && !user.getPharmacistRegNo().isBlank())
                .toList();

        branches.findAll().stream()
                .filter(branch -> branch.getPharmacistRegNo() == null || branch.getPharmacistRegNo().isBlank())
                .forEach(branch -> {
                    List<String> registrations = pharmacists.stream()
                            .filter(user -> branch.getId().equals(user.getBranchId()))
                            .map(User::getPharmacistRegNo)
                            .distinct()
                            .toList();
                    if (registrations.size() == 1) {
                        branch.setPharmacistRegNo(registrations.get(0));
                        branches.save(branch);
                    }
                });
    }

    private void dropLegacyIndex(Class<?> type, String name) {
        mongo.indexOps(type).getIndexInfo().stream().filter(index -> name.equals(index.getName()))
                .findFirst().ifPresent(index -> mongo.indexOps(type).dropIndex(name));
    }

    private void ensureCompoundIndex(Class<?> type, String name, Document keys) {
        boolean exists = mongo.indexOps(type).getIndexInfo().stream().anyMatch(index -> name.equals(index.getName()));
        if (!exists) mongo.indexOps(type).ensureIndex(
                new CompoundIndexDefinition(keys).unique().named(name));
    }

    private void migrateCollection(Class<?> type, String branchId) {
        mongo.updateMulti(query(where("branchId").is(null)),
                new Update().set("branchId", branchId), type);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static BranchResponse response(Branch branch) {
        return new BranchResponse(branch.getId(), branch.getBranchName(), branch.getPharmacyName(),
                branch.getPharmacyAddress(), branch.getDrugLicenceNo(), branch.getGstin(),
                branch.isActive(), branch.getUpdatedBy(), branch.getUpdatedAt(), branch.getEmail(),
                branch.getPharmacistRegNo(), branch.getPanCardNo());
    }
}
