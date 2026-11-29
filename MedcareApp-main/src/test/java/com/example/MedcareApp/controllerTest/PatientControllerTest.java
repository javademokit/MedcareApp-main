package com.example.MedcareApp.controllerTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doThrow;

import com.example.MedcareApp.Controller.PatientController;
import com.example.MedcareApp.Entity.Patient;
import com.example.MedcareApp.Interafce.PatientRepository;
import com.example.MedcareApp.services.NursingService;
import com.example.MedcareApp.web.PatientAdmissionRequest;
import com.example.MedcareApp.web.PatientRegistrationRequest;
import java.time.LocalDate;
import java.util.List;
import java.security.Principal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class PatientControllerTest {
    @Mock private PatientRepository patientRepository;
    @Mock private NursingService nursingService;
    @InjectMocks private PatientController controller;

    @Test
    void registersHospitalPatientWithGeneratedPatientId() {
        PatientRegistrationRequest request = new PatientRegistrationRequest(
                "A Patient", "34", LocalDate.of(1992, 1, 1), "Female",
                "patient@example.test", "555-123-4567", "12 Main Street");
        when(patientRepository.findAllByPatientEmailIdIgnoreCase("patient@example.test")).thenReturn(List.of());
        when(patientRepository.findAllByPatientId(any())).thenReturn(List.of());
        when(patientRepository.save(any(Patient.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var response = controller.registerPatient(request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals("A Patient", response.getBody().getPatientName());
        assertEquals("patient@example.test", response.getBody().getPatientEmailId());
        assertEquals("555-123-4567", response.getBody().getPatientmobileNo());
        org.junit.jupiter.api.Assertions.assertTrue(response.getBody().getPatientId().matches("PT-\\d{6}"));
    }

    @Test
    void rejectsRegistrationWhenEmailAlreadyBelongsToPatientRecord() {
        PatientRegistrationRequest request = new PatientRegistrationRequest(
                "A Patient", "", null, null, "patient@example.test", "5551234567", null);
        when(patientRepository.findAllByPatientEmailIdIgnoreCase("patient@example.test"))
                .thenReturn(List.of(new Patient()));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class, () -> controller.registerPatient(request));

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
    }

    @Test
    void rejectsInvalidMobileNumberDuringRegistration() {
        PatientRegistrationRequest request = new PatientRegistrationRequest(
                "A Patient", "", null, null, null, "invalid5551234", null);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class, () -> controller.registerPatient(request));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
    }

    @Test
    void admissionUpdatesTheExistingPatientInsteadOfCreatingAnotherRecord() {
        Patient patient = new Patient();
        patient.setPatientId("PT-1");
        patient.setPatientName("A Patient");
        PatientAdmissionRequest request = new PatientAdmissionRequest();
        request.setWardId("ward-1");
        request.setBedId("bed-1");
        when(nursingService.admitPatient("PT-1", "ward-1", "bed-1", "admin@example.test"))
                .thenAnswer(invocation -> {
                    patient.setPatientAdmitdate(LocalDate.now().toString());
                    patient.setPatientWardnum("Ward A");
                    return patient;
                });

        var response = controller.admitPatient("PT-1", request, (Principal) () -> "admin@example.test");

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals("PT-1", response.getBody().getPatientId());
        assertEquals(LocalDate.now().toString(), response.getBody().getPatientAdmitdate());
        assertEquals("Ward A", response.getBody().getPatientWardnum());
        verify(nursingService).admitPatient("PT-1", "ward-1", "bed-1", "admin@example.test");
    }

    @Test
    void admissionCannotCreateASecondActiveStay() {
        Patient patient = new Patient();
        patient.setPatientId("PT-1");
        patient.setPatientAdmitdate(LocalDate.now().toString());
        PatientAdmissionRequest request = new PatientAdmissionRequest();
        request.setWardId("ward-1");
        request.setBedId("bed-1");
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Patient is already admitted"))
                .when(nursingService).admitPatient("PT-1", "ward-1", "bed-1", "admin@example.test");

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class, () -> controller.admitPatient(
                        "PT-1", request, (Principal) () -> "admin@example.test"));

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
    }
}
