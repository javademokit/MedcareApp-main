package com.example.MedcareApp.controllerTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.MedcareApp.Controller.PatientPortalController;
import com.example.MedcareApp.Entity.Appointment;
import com.example.MedcareApp.Entity.Consultation;
import com.example.MedcareApp.Entity.Patient;
import com.example.MedcareApp.Entity.pharmacy.MedicationPrescription;
import com.example.MedcareApp.Entity.user;
import com.example.MedcareApp.Interafce.ConsultationRepository;
import com.example.MedcareApp.Interafce.PatientRepository;
import com.example.MedcareApp.services.AppointmentService;
import com.example.MedcareApp.services.PatientIdentifierService;
import com.example.MedcareApp.services.PharmacyService;
import com.example.MedcareApp.services.PaymentGatewayService;
import com.example.MedcareApp.services.UserService;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class PatientPortalControllerTest {
    @Mock private PatientRepository patientRepository;
    @Mock private ConsultationRepository consultationRepository;
    @Mock private UserService userService;
    @Mock private AppointmentService appointmentService;
    @Mock private PharmacyService pharmacyService;
    @Mock private PatientIdentifierService patientIdentifierService;
    @Mock private PaymentGatewayService paymentGatewayService;
    @InjectMocks private PatientPortalController controller;

    @Test
    void doesNotCreatePatientProfileWhenAccountHasNoHospitalRegistration() {
        Principal principal = () -> "patient@example.test";
        user account = patientAccount();
        when(userService.getUserByEmail(principal.getName())).thenReturn(account);
        when(patientRepository.findAllByPatientEmailIdIgnoreCase(account.getEmailId())).thenReturn(List.of());

        ResponseStatusException exception = org.junit.jupiter.api.Assertions.assertThrows(
                ResponseStatusException.class, () -> controller.getProfile(principal));

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        verify(patientRepository, never()).save(org.mockito.ArgumentMatchers.any(Patient.class));
    }

    @Test
    void patientPortalCannotCreateAnotherPatientRecordDuringAppointmentBooking() {
        Principal principal = () -> "patient@example.test";
        user account = patientAccount();
        Patient existing = new Patient();
        existing.setPatientId("PT-123456");
        existing.setPatientEmailId(account.getEmailId());
        Appointment request = new Appointment();
        request.setRegisterNewPatient(true);
        when(userService.getUserByEmail(principal.getName())).thenReturn(account);
        when(patientRepository.findAllByPatientEmailIdIgnoreCase(account.getEmailId())).thenReturn(List.of(existing));

        ResponseEntity<?> response = controller.bookAppointment(principal, request);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(appointmentService, never()).bookForPatient(
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any(Appointment.class));
    }

    @Test
    void patientCanOnlyReadConsultationsAndPrescriptionsForTheirLinkedRecord() {
        Principal principal = () -> "patient@example.test";
        user account = patientAccount();
        Patient linkedPatient = new Patient();
        linkedPatient.setPatientId("PT-123456");
        Consultation consultation = new Consultation();
        consultation.setPatientId(linkedPatient.getPatientId());
        MedicationPrescription prescription = new MedicationPrescription();
        prescription.setPatientId(linkedPatient.getPatientId());
        when(userService.getUserByEmail(principal.getName())).thenReturn(account);
        when(patientRepository.findAllByPatientEmailIdIgnoreCase(account.getEmailId()))
                .thenReturn(List.of(linkedPatient));
        when(consultationRepository.findAllByPatientIdOrderByCreatedAtDesc(linkedPatient.getPatientId()))
                .thenReturn(List.of(consultation));
        when(pharmacyService.getMedicationPrescriptionsForPatient(linkedPatient.getPatientId()))
                .thenReturn(List.of(prescription));

        Map<String, Object> records = controller.getMedicalRecords(principal);

        assertEquals(List.of(consultation), records.get("consultations"));
        assertEquals(List.of(prescription), records.get("prescriptions"));
    }

    private user patientAccount() {
        user account = new user();
        account.setEmailId("patient@example.test");
        account.setActive(true);
        return account;
    }
}
