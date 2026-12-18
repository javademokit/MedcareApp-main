package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Counter;
import com.pharmacy.model.Patient;
import com.pharmacy.model.PatientType;
import com.pharmacy.repo.Repos.PatientRepository;
import com.pharmacy.web.Dto.PatientLookupResponse;
import jakarta.annotation.PostConstruct;
import org.bson.Document;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.CompoundIndexDefinition;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PatientService {
    private final PatientRepository patients;
    private final MongoTemplate mongo;
    private final AuditService audit;

    @PostConstruct
    void ensureIndexes() {
        mongo.indexOps(Patient.class).getIndexInfo().stream()
                .filter(index -> "patient_phone_unique".equals(index.getName())
                        || "patient_reg_no_unique".equals(index.getName()))
                .map(org.springframework.data.mongodb.core.index.IndexInfo::getName)
                .forEach(name -> mongo.indexOps(Patient.class).dropIndex(name));
        mongo.indexOps(Patient.class).ensureIndex(new CompoundIndexDefinition(
                new Document("branchId", 1).append("phone", 1)).unique().named("branch_patient_phone"));
        mongo.indexOps(Patient.class).ensureIndex(new CompoundIndexDefinition(
                new Document("branchId", 1).append("patientRegNo", 1)).unique().named("branch_patient_reg_no"));
    }

    /** One-time tidy: PT-xxxxxx ids become CUST-xxxxxx and a mobile number used as a name is cleared. */
    @PostConstruct
    void migrateCustomerIds() {
        try {
            for (Patient p : mongo.find(query(where("patientRegNo").regex("^PT-")), Patient.class)) {
                String oldNo = p.getPatientRegNo();
                String newNo = "CUST-" + oldNo.substring(3);
                mongo.updateMulti(query(where("patientRegNo").is(oldNo).and("branchId").is(p.getBranchId())),
                        new Update().set("patientRegNo", newNo), com.pharmacy.model.Sale.class);
                p.setPatientRegNo(newNo);
                if (p.getName() != null && p.getName().equals(p.getPhone())) p.setName(null);
                patients.save(p);
            }
            for (Patient p : mongo.find(query(where("name").exists(true)), Patient.class)) {
                if (p.getName() != null && p.getName().equals(p.getPhone())) { p.setName(null); patients.save(p); }
            }
        } catch (RuntimeException e) {
            java.util.logging.Logger.getLogger(PatientService.class.getName()).warning("Customer id migration skipped: " + e.getMessage());
        }
    }

    public PatientLookupResponse lookupByPhone(String phone) {
        String branchId = BranchContext.requireBranchId();
        String normalized = normalizePhone(phone);
        Patient found = patients.findByBranchIdAndPhone(branchId, normalized).orElse(null);
        if (found == null) {
            // Customer billed earlier without being registered: register now from their latest bill.
            com.pharmacy.model.Sale past = mongo.findOne(
                    query(where("branchId").is(branchId).and("customerPhone").is(normalized))
                            .with(org.springframework.data.domain.Sort.by(
                                    org.springframework.data.domain.Sort.Direction.DESC, "invoiceDate")),
                    com.pharmacy.model.Sale.class);
            if (past != null) {
                try {
                    found = resolveOrRegister(past.getCustomerName(), normalized, past.getCustomerAddress(),
                            past.getPatientType(), past.getPatientAge());
                } catch (RuntimeException e) {
                    found = patients.findByBranchIdAndPhone(branchId, normalized).orElse(null);
                }
            }
        }
        if (found == null) return new PatientLookupResponse(false, null, null, null, null, null, null);
        return new PatientLookupResponse(true, found.getPatientRegNo(), found.getName(), found.getPhone(),
                found.getAddress(), found.getPatientType(), found.getPatientAge());
    }

    public Patient resolveOrRegister(String name, String phone, String address,
                                     PatientType patientType, Integer patientAge) {
        if (phone == null || phone.isBlank()) return null;
        String branchId = BranchContext.requireBranchId();
        String normalizedPhone = normalizePhone(phone);
        Patient existing = patients.findByBranchIdAndPhone(branchId, normalizedPhone).orElse(null);
        if (existing != null) {
            boolean changed = false;
            if (name != null && !name.isBlank() && (existing.getName() == null || existing.getName().isBlank())) {
                existing.setName(name.trim());
                changed = true;
            }
            if (address != null && !address.isBlank() && !Objects.equals(existing.getAddress(), address.trim())) {
                existing.setAddress(address.trim());
                changed = true;
            }
            if (patientType != null && existing.getPatientType() != patientType) {
                existing.setPatientType(patientType);
                changed = true;
            }
            if (patientAge != null && !Objects.equals(existing.getPatientAge(), patientAge)) {
                existing.setPatientAge(patientAge);
                changed = true;
            }
            return changed ? patients.save(existing) : existing;
        }
        // A mobile number alone is enough to register a customer; the number is used as the name until one is added.
        String registeredName = name == null || name.isBlank() ? null : name.trim();

        Patient patient = Patient.builder()
                .branchId(branchId)
                .patientRegNo(nextRegistrationNo(branchId))
                .phone(normalizedPhone)
                .name(registeredName)
                .address(address == null || address.isBlank() ? null : address.trim())
                .patientType(patientType)
                .patientAge(patientAge)
                .createdAt(LocalDateTime.now())
                .createdBy(AuditService.currentUser())
                .build();
        try {
            Patient saved = patients.save(patient);
            audit.log("CREATE", "Patient", saved.getId(), saved.getPatientRegNo());
            return saved;
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("A patient with this mobile number was registered at the same time. Please retry the bill.");
        }
    }

    private String nextRegistrationNo(String branchId) {
        Counter counter = mongo.findAndModify(
                query(where("id").is("patient-registration-" + branchId)),
                new Update().inc("seq", 1),
                FindAndModifyOptions.options().upsert(true).returnNew(true),
                Counter.class);
        if (counter == null) throw new IllegalStateException("Could not allocate a patient registration number");
        return String.format(Locale.ROOT, "CUST-%06d", counter.getSeq());
    }

    static String normalizePhone(String phone) {
        String digits = phone == null ? "" : phone.replaceAll("\\D", "");
        if (digits.length() == 12 && digits.startsWith("91")) digits = digits.substring(2);
        if (digits.length() == 11 && digits.startsWith("0")) digits = digits.substring(1);
        if (digits.length() != 10)
            throw ApiException.bad("Enter a valid 10-digit Indian mobile number");
        return digits;
    }
}
