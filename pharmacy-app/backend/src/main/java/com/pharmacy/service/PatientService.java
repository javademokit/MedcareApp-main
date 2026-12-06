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
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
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
        mongo.indexOps(Patient.class).ensureIndex(new Index().on("phone", Sort.Direction.ASC).unique().named("patient_phone_unique"));
        mongo.indexOps(Patient.class).ensureIndex(new Index().on("patientRegNo", Sort.Direction.ASC).unique().named("patient_reg_no_unique"));
    }

    public PatientLookupResponse lookupByPhone(String phone) {
        return patients.findByPhone(normalizePhone(phone))
                .map(p -> new PatientLookupResponse(true, p.getPatientRegNo(), p.getName(), p.getPhone(),
                        p.getPatientType(), p.getPatientAge()))
                .orElseGet(() -> new PatientLookupResponse(false, null, null, null, null, null));
    }

    public Patient resolveOrRegister(String name, String phone, PatientType patientType, Integer patientAge) {
        if (phone == null || phone.isBlank()) return null;
        String normalizedPhone = normalizePhone(phone);
        Patient existing = patients.findByPhone(normalizedPhone).orElse(null);
        if (existing != null) {
            boolean changed = false;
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
        if (name == null || name.isBlank()) return null;

        Patient patient = Patient.builder()
                .patientRegNo(nextRegistrationNo())
                .phone(normalizedPhone)
                .name(name.trim())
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

    private String nextRegistrationNo() {
        Counter counter = mongo.findAndModify(
                query(where("id").is("patient-registration")),
                new Update().inc("seq", 1),
                FindAndModifyOptions.options().upsert(true).returnNew(true),
                Counter.class);
        if (counter == null) throw new IllegalStateException("Could not allocate a patient registration number");
        return String.format(Locale.ROOT, "PT-%06d", counter.getSeq());
    }

    private static String normalizePhone(String phone) {
        String digits = phone == null ? "" : phone.replaceAll("\\D", "");
        if (digits.length() == 12 && digits.startsWith("91")) digits = digits.substring(2);
        if (digits.length() == 11 && digits.startsWith("0")) digits = digits.substring(1);
        if (digits.length() != 10)
            throw ApiException.bad("Enter a valid 10-digit Indian mobile number");
        return digits;
    }
}
