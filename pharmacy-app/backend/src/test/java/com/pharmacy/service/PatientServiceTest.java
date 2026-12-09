package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Counter;
import com.pharmacy.model.Patient;
import com.pharmacy.model.PatientType;
import com.pharmacy.repo.Repos.PatientRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
class PatientServiceTest {
    @Mock private PatientRepository patients;
    @Mock private MongoTemplate mongo;
    @Mock private AuditService audit;
    private PatientService service;

    @BeforeEach
    void setUp() {
        service = new PatientService(patients, mongo, audit);
        BranchContextTestSupport.setBranch("branch-1");
    }

    @AfterEach
    void clearBranch() {
        BranchContextTestSupport.clear();
    }

    @Test
    void lookupFindsPatientByNormalizedIndianMobile() {
        Patient patient = Patient.builder().patientRegNo("PT-000007").name("Asha").phone("9876543210")
                .address("Whitefield")
                .patientType(PatientType.PEDIATRIC).patientAge(8).build();
        when(patients.findByBranchIdAndPhone("branch-1", "9876543210")).thenReturn(Optional.of(patient));

        var result = service.lookupByPhone("+91 98765-43210");

        assertTrue(result.registered());
        assertEquals("PT-000007", result.patientRegNo());
        assertEquals("Asha", result.name());
        assertEquals("Whitefield", result.address());
        assertEquals(PatientType.PEDIATRIC, result.patientType());
        assertEquals(8, result.patientAge());
    }

    @Test
    void newPatientRegistrationNumberIsGeneratedByBackendCounter() {
        when(patients.findByBranchIdAndPhone("branch-1", "9876543210")).thenReturn(Optional.empty());
        when(mongo.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Counter.class)))
                .thenReturn(new Counter("patient-registration-branch-1", 8));
        when(patients.save(any(Patient.class))).thenAnswer(call -> call.getArgument(0));

        Patient patient = service.resolveOrRegister("Asha", "9876543210", "Whitefield",
                PatientType.PEDIATRIC, 8);

        assertEquals("PT-000008", patient.getPatientRegNo());
        assertEquals("9876543210", patient.getPhone());
        assertEquals("Asha", patient.getName());
        assertEquals("Whitefield", patient.getAddress());
        assertEquals(PatientType.PEDIATRIC, patient.getPatientType());
        assertEquals(8, patient.getPatientAge());
    }

    @Test
    void existingPatientIsNotRegisteredAgain() {
        Patient patient = Patient.builder().patientRegNo("PT-000007").name("Asha").phone("9876543210").build();
        when(patients.findByBranchIdAndPhone("branch-1", "9876543210")).thenReturn(Optional.of(patient));

        assertEquals(patient, service.resolveOrRegister("Other name", "09876543210", null, null, null));
        verify(patients, never()).save(any(Patient.class));
    }

    @Test
    void existingPatientCanUpdateTypeAndAge() {
        Patient patient = Patient.builder().patientRegNo("PT-000007").name("Asha").phone("9876543210").build();
        when(patients.findByBranchIdAndPhone("branch-1", "9876543210")).thenReturn(Optional.of(patient));
        when(patients.save(patient)).thenReturn(patient);

        Patient updated = service.resolveOrRegister("Asha", "9876543210", "Whitefield",
                PatientType.PEDIATRIC, 8);

        assertEquals(PatientType.PEDIATRIC, updated.getPatientType());
        assertEquals(8, updated.getPatientAge());
        assertEquals("Whitefield", updated.getAddress());
        verify(patients).save(patient);
    }

    @Test
    void missingContactDoesNotCreateAPatientRecord() {
        assertEquals(null, service.resolveOrRegister("Walk-in", null, "Whitefield", null, null));
        verify(patients, never()).save(any(Patient.class));
    }

    @Test
    void invalidMobileIsRejected() {
        assertThrows(ApiException.class, () -> service.lookupByPhone("123"));
    }
}
