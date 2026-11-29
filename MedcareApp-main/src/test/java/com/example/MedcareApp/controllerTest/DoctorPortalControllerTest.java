package com.example.MedcareApp.controllerTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.MedcareApp.Controller.DoctorPortalController;
import com.example.MedcareApp.Entity.Appointment;
import com.example.MedcareApp.Entity.Consultation;
import com.example.MedcareApp.Entity.Doctor;
import com.example.MedcareApp.Entity.Patient;
import com.example.MedcareApp.Entity.user;
import com.example.MedcareApp.Interafce.AppointmentRepository;
import com.example.MedcareApp.Interafce.ConsultationRepository;
import com.example.MedcareApp.Interafce.DoctorRepository;
import com.example.MedcareApp.Interafce.MedicalTestRepository;
import com.example.MedcareApp.Interafce.PatientRepository;
import com.example.MedcareApp.services.UserService;
import com.example.MedcareApp.services.PharmacyService;
import java.security.Principal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class DoctorPortalControllerTest {
    @Test
    void openingAssignedAppointmentCreatesAResumableDraft() {
        UserService userService = org.mockito.Mockito.mock(UserService.class);
        AppointmentRepository appointmentRepository = org.mockito.Mockito.mock(AppointmentRepository.class);
        DoctorRepository doctorRepository = org.mockito.Mockito.mock(DoctorRepository.class);
        PatientRepository patientRepository = org.mockito.Mockito.mock(PatientRepository.class);
        ConsultationRepository consultationRepository = org.mockito.Mockito.mock(ConsultationRepository.class);
        MedicalTestRepository medicalTestRepository = org.mockito.Mockito.mock(MedicalTestRepository.class);
        PharmacyService pharmacyService = org.mockito.Mockito.mock(PharmacyService.class);

        user account = new user();
        account.setActive(true);
        account.setDoctorId("doctor-profile-1");
        when(userService.getUserByEmail("doctor@example.test")).thenReturn(account);
        when(userService.hasValidPayrollDoctorLink(account)).thenReturn(true);
        Doctor doctor = new Doctor();
        doctor.setId("doctor-profile-1");
        doctor.setDoctorName("Dr. Example");
        when(doctorRepository.findById("doctor-profile-1")).thenReturn(Optional.of(doctor));
        when(userService.findLinkedPayrollDoctorProfile(account)).thenReturn(doctor);

        Appointment appointment = new Appointment();
        appointment.setId("appointment-1");
        appointment.setPatientId("PT-123");
        appointment.setDoctorId("doctor-profile-1");
        appointment.setAppointmentStatus("confirmed");
        when(appointmentRepository.findById("appointment-1")).thenReturn(Optional.of(appointment));
        when(consultationRepository.save(any(Consultation.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        DoctorPortalController controller = new DoctorPortalController(
                userService,
                appointmentRepository,
                doctorRepository,
                patientRepository,
                consultationRepository,
                medicalTestRepository,
                pharmacyService);

        Consultation draft = controller.openConsultationDraft(
                () -> "doctor@example.test",
                new DoctorPortalController.OpenConsultationDraftRequest("appointment-1"));

        assertEquals("DRAFT", draft.getStatus());
        assertEquals("appointment-1", draft.getAppointmentId());
        assertEquals("PT-123", draft.getPatientId());
        verify(consultationRepository).save(any(Consultation.class));
    }

    @Test
    void doctorConsultationHistoryIsScopedToTheLinkedDoctor() {
        UserService userService = org.mockito.Mockito.mock(UserService.class);
        AppointmentRepository appointmentRepository = org.mockito.Mockito.mock(AppointmentRepository.class);
        DoctorRepository doctorRepository = org.mockito.Mockito.mock(DoctorRepository.class);
        PatientRepository patientRepository = org.mockito.Mockito.mock(PatientRepository.class);
        ConsultationRepository consultationRepository = org.mockito.Mockito.mock(ConsultationRepository.class);
        MedicalTestRepository medicalTestRepository = org.mockito.Mockito.mock(MedicalTestRepository.class);
        PharmacyService pharmacyService = org.mockito.Mockito.mock(PharmacyService.class);

        user account = new user();
        account.setActive(true);
        account.setDoctorId("doctor-profile-1");
        when(userService.getUserByEmail("doctor@example.test")).thenReturn(account);
        when(userService.hasValidPayrollDoctorLink(account)).thenReturn(true);
        Doctor doctor = new Doctor();
        doctor.setId("doctor-profile-1");
        doctor.setEmployeeId("DT-1001");
        doctor.setDoctorName("Dr. Example");
        when(doctorRepository.findById("doctor-profile-1")).thenReturn(Optional.of(doctor));
        when(userService.findLinkedPayrollDoctorProfile(account)).thenReturn(doctor);

        Consultation consultation = new Consultation();
        consultation.setDoctorId("doctor-profile-1");
        consultation.setPatientId("PT-123");
        consultation.setDiagnosis("Tension headache");
        when(consultationRepository.findAllByDoctorIdOrderByCreatedAtDesc("doctor-profile-1"))
                .thenReturn(List.of(consultation));

        DoctorPortalController controller = new DoctorPortalController(
                userService,
                appointmentRepository,
                doctorRepository,
                patientRepository,
                consultationRepository,
                medicalTestRepository,
                pharmacyService);

        assertEquals(List.of(consultation), controller.getDoctorConsultations(() -> "doctor@example.test"));
        verify(consultationRepository).findAllByDoctorIdOrderByCreatedAtDesc("doctor-profile-1");
    }

    @Test
    void dashboardLoadsAppointmentsByLinkedDoctorProfileIdAndLegacyEmployeeCode() {
        UserService userService = org.mockito.Mockito.mock(UserService.class);
        AppointmentRepository appointmentRepository = org.mockito.Mockito.mock(AppointmentRepository.class);
        DoctorRepository doctorRepository = org.mockito.Mockito.mock(DoctorRepository.class);
        PatientRepository patientRepository = org.mockito.Mockito.mock(PatientRepository.class);
        ConsultationRepository consultationRepository = org.mockito.Mockito.mock(ConsultationRepository.class);
        MedicalTestRepository medicalTestRepository = org.mockito.Mockito.mock(MedicalTestRepository.class);
        PharmacyService pharmacyService = org.mockito.Mockito.mock(PharmacyService.class);

        user account = new user();
        account.setActive(true);
        account.setDoctorId("doctor-profile-1");
        when(userService.getUserByEmail("doctor@example.test")).thenReturn(account);
        when(userService.hasValidPayrollDoctorLink(account)).thenReturn(true);
        Doctor doctor = new Doctor();
        doctor.setId("doctor-profile-1");
        doctor.setEmployeeId("DT-1001");
        doctor.setDoctorName("Dr. Example");
        when(doctorRepository.findById("doctor-profile-1")).thenReturn(Optional.of(doctor));
        when(userService.findLinkedPayrollDoctorProfile(account)).thenReturn(doctor);
        Appointment appointment = new Appointment();
        appointment.setDoctorId("doctor-profile-1");
        appointment.setPatientId("PT-123");
        appointment.setDate("2026-10-03");
        appointment.setTime("09:30");
        Appointment legacyAppointment = new Appointment();
        legacyAppointment.setDoctorId("DT-1001");
        legacyAppointment.setDoctor("Dr. Example");
        legacyAppointment.setPatientId("PT-456");
        legacyAppointment.setDate("2026-10-02");
        legacyAppointment.setTime("10:00");
        when(appointmentRepository.findAllByDoctorIdOrderByDateDescTimeDesc("doctor-profile-1"))
                .thenReturn(List.of(appointment));
        when(appointmentRepository.findAllByDoctorOrderByDateDescTimeDesc("Dr. Example"))
                .thenReturn(List.of(appointment, legacyAppointment));

        DoctorPortalController controller = new DoctorPortalController(
                userService,
                appointmentRepository,
                doctorRepository,
                patientRepository,
                consultationRepository,
                medicalTestRepository,
                pharmacyService);
        Principal principal = () -> "doctor@example.test";

        var dashboard = controller.getDashboard(principal);

        assertEquals(List.of(appointment, legacyAppointment), dashboard.get("appointments"));
        verify(appointmentRepository).findAllByDoctorIdOrderByDateDescTimeDesc("doctor-profile-1");
    }

    @Test
    void patientRecordAllowsLegacyEmployeeCodeAssignmentButRejectsUnrelatedUnlinkedAppointment() {
        UserService userService = org.mockito.Mockito.mock(UserService.class);
        AppointmentRepository appointmentRepository = org.mockito.Mockito.mock(AppointmentRepository.class);
        DoctorRepository doctorRepository = org.mockito.Mockito.mock(DoctorRepository.class);
        PatientRepository patientRepository = org.mockito.Mockito.mock(PatientRepository.class);
        ConsultationRepository consultationRepository = org.mockito.Mockito.mock(ConsultationRepository.class);
        MedicalTestRepository medicalTestRepository = org.mockito.Mockito.mock(MedicalTestRepository.class);
        PharmacyService pharmacyService = org.mockito.Mockito.mock(PharmacyService.class);

        user account = new user();
        account.setActive(true);
        account.setDoctorId("doctor-profile-1");
        when(userService.getUserByEmail("doctor@example.test")).thenReturn(account);
        when(userService.hasValidPayrollDoctorLink(account)).thenReturn(true);
        Doctor doctor = new Doctor();
        doctor.setId("doctor-profile-1");
        doctor.setEmployeeId("DT-1001");
        doctor.setDoctorName("Dr. Example");
        when(doctorRepository.findById("doctor-profile-1")).thenReturn(Optional.of(doctor));
        when(userService.findLinkedPayrollDoctorProfile(account)).thenReturn(doctor);
        when(doctorRepository.findAllByDoctorName("Dr. Example")).thenReturn(List.of(doctor));

        Patient assignedPatient = new Patient();
        assignedPatient.setPatientId("PT-ASSIGNED");
        Appointment legacyAppointment = new Appointment();
        legacyAppointment.setPatientId("PT-ASSIGNED");
        legacyAppointment.setDoctorId("DT-1001");
        when(patientRepository.findAllByPatientId("PT-ASSIGNED")).thenReturn(List.of(assignedPatient));
        when(appointmentRepository.findAllByPatientIdOrderByDateDescTimeDesc("PT-ASSIGNED"))
                .thenReturn(List.of(legacyAppointment));
        when(consultationRepository.findAllByPatientIdOrderByCreatedAtDesc("PT-ASSIGNED")).thenReturn(List.of());
        when(pharmacyService.getMedicationPrescriptionsForPatient("PT-ASSIGNED")).thenReturn(List.of());

        Patient unrelatedPatient = new Patient();
        unrelatedPatient.setPatientId("PT-UNASSIGNED");
        Appointment unrelatedAppointment = new Appointment();
        unrelatedAppointment.setPatientId("PT-UNASSIGNED");
        unrelatedAppointment.setDoctor("Dr. Someone Else");
        when(patientRepository.findAllByPatientId("PT-UNASSIGNED")).thenReturn(List.of(unrelatedPatient));
        when(appointmentRepository.findAllByPatientIdOrderByDateDescTimeDesc("PT-UNASSIGNED"))
                .thenReturn(List.of(unrelatedAppointment));

        DoctorPortalController controller = new DoctorPortalController(
                userService,
                appointmentRepository,
                doctorRepository,
                patientRepository,
                consultationRepository,
                medicalTestRepository,
                pharmacyService);
        Principal principal = () -> "doctor@example.test";

        assertEquals(assignedPatient, controller.getPatient360(principal, "PT-ASSIGNED").get("patient"));
        assertThrows(ResponseStatusException.class,
                () -> controller.getPatient360(principal, "PT-UNASSIGNED"));
    }
}
