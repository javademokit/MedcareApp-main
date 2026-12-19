package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Supplier;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.SupplierRequest;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SupplierService {
    private final SupplierRepository suppliers;
    private final AuditService audit;

    public List<Supplier> list() {
        return suppliers.findAll().stream().map(this::withValidation).toList();
    }

    public Supplier create(SupplierRequest request, boolean admin) {
        validateRequest(request, null, admin);
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        Supplier supplier = apply(new Supplier(), request);
        supplier.setActive(true);
        supplier.setCreatedAt(now);
        supplier.setUpdatedAt(now);
        supplier = suppliers.save(supplier);
        audit.log("CREATE", "Supplier", supplier.getId(), supplier.getName());
        return withValidation(supplier);
    }

    public Supplier update(String id, SupplierRequest request, boolean admin) {
        Supplier supplier = suppliers.findById(id)
                .orElseThrow(() -> ApiException.notFound("Supplier not found"));
        validateRequest(request, id, admin);
        String before = supplier.getName() + " / " + supplier.getGstin() + " / " + supplier.getPhone();
        supplier = apply(supplier, request);
        supplier.setUpdatedAt(LocalDateTime.now(InventoryService.IST));
        supplier = suppliers.save(supplier);
        audit.log("UPDATE", "Supplier", supplier.getId(), before + " -> "
                + supplier.getName() + " / " + supplier.getGstin() + " / " + supplier.getPhone());
        return withValidation(supplier);
    }

    public Supplier deactivate(String id) {
        Supplier supplier = suppliers.findById(id)
                .orElseThrow(() -> ApiException.notFound("Supplier not found"));
        supplier.setActive(false);
        supplier.setUpdatedAt(LocalDateTime.now(InventoryService.IST));
        supplier = suppliers.save(supplier);
        audit.log("DEACTIVATE", "Supplier", id, supplier.getName());
        return withValidation(supplier);
    }

    public Supplier activate(String id) {
        Supplier supplier = suppliers.findById(id)
                .orElseThrow(() -> ApiException.notFound("Supplier not found"));
        supplier.setActive(true);
        supplier.setUpdatedAt(LocalDateTime.now(InventoryService.IST));
        supplier = suppliers.save(supplier);
        audit.log("ACTIVATE", "Supplier", id, supplier.getName());
        return withValidation(supplier);
    }

    public List<Supplier> validationReport() {
        return suppliers.findAll().stream().map(this::withValidation)
                .filter(supplier -> !supplier.getInvalidDetails().isEmpty()).toList();
    }

    private void validateRequest(SupplierRequest request, String supplierId, boolean admin) {
        String error = SupplierValidation.validate(request);
        if (error != null) throw ApiException.bad(error);
        String gstin = SupplierValidation.normalizeGstin(request.gstin());
        String phone = SupplierValidation.normalizePhone(request.phone());
        String normalizedName = SupplierValidation.normalizeName(request.name());
        List<Supplier> others = suppliers.findAll().stream()
                .filter(supplier -> !supplier.getId().equals(supplierId)).toList();

        if (others.stream().anyMatch(supplier -> gstin.equals(SupplierValidation.normalizeGstin(supplier.getGstin()))))
            throw ApiException.conflict("A supplier with this GSTIN already exists.");
        if (others.stream().anyMatch(supplier -> normalizedName.equals(SupplierValidation.normalizeName(supplier.getName()))))
            throw ApiException.conflict("A supplier with this name already exists.");

        List<String> duplicateWarnings = others.stream().filter(supplier -> {
            String existingPhone = SupplierValidation.normalizePhone(supplier.getPhone());
            String existingName = SupplierValidation.normalizeName(supplier.getName());
            boolean sharedPhone = !phone.isBlank() && phone.equals(existingPhone);
            boolean similarName = !normalizedName.isBlank() && !existingName.isBlank()
                    && (normalizedName.contains(existingName) || existingName.contains(normalizedName)
                    || SupplierValidation.editDistance(normalizedName, existingName) <= 2);
            return sharedPhone || similarName;
        }).map(Supplier::getName).distinct().toList();
        if (!duplicateWarnings.isEmpty() && !request.allowDuplicate())
            throw ApiException.conflict("Possible duplicate supplier: " + String.join(", ", duplicateWarnings)
                    + ". Confirm Save anyway only if this is a separate supplier.");
        if (!duplicateWarnings.isEmpty() && !admin)
            throw new AccessDeniedException("Only an administrator can save a possible duplicate supplier.");
    }

    private static Supplier apply(Supplier supplier, SupplierRequest request) {
        String gstin = SupplierValidation.normalizeGstin(request.gstin());
        supplier.setName(request.name().trim().replaceAll("\\s+", " "));
        supplier.setNameNormalized(SupplierValidation.normalizeName(request.name()));
        supplier.setGstin(gstin);
        supplier.setStateCode(gstin.substring(0, 2));
        supplier.setDrugLicenceNo(SupplierValidation.normalizeLicence(request.drugLicenceNo()));
        String panCardNo = SupplierValidation.normalizePan(request.panCardNo());
        supplier.setPanCardNo(panCardNo.isBlank() ? null : panCardNo);
        supplier.setEmail(request.email() == null || request.email().isBlank() ? null : request.email().trim());
        supplier.setPhone(SupplierValidation.normalizePhone(request.phone()));
        supplier.setAddress(request.address().trim());
        if (supplier.getActive() == null) supplier.setActive(true);
        return supplier;
    }

    private Supplier withValidation(Supplier supplier) {
        supplier.setInvalidDetails(SupplierValidation.issues(supplier));
        if (supplier.getActive() == null) supplier.setActive(true);
        if (supplier.getNameNormalized() == null)
            supplier.setNameNormalized(SupplierValidation.normalizeName(supplier.getName()));
        if (supplier.getStateCode() == null && supplier.getGstin() != null && supplier.getGstin().length() >= 2)
            supplier.setStateCode(supplier.getGstin().substring(0, 2).toUpperCase(Locale.ROOT));
        return supplier;
    }
}
