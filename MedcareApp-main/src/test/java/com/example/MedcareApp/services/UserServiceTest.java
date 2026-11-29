package com.example.MedcareApp.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

import com.example.MedcareApp.Entity.user;
import com.example.MedcareApp.Entity.Doctor;
import com.example.MedcareApp.Entity.Patient;
import com.example.MedcareApp.Interafce.DoctorRepository;
import com.example.MedcareApp.Interafce.PatientRepository;
import com.example.MedcareApp.Interafce.UserRepository;
import com.example.MedcareApp.web.DoctorProfileRequest;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {
    @Mock private UserRepository userRepository;
    @Mock private PatientRepository patientRepository;
    @Mock private DoctorRepository doctorRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @InjectMocks private UserService userService;

    @Test
    void promotesOnlyTheUniqueAccountMatchingTheConfiguredEmail() {
        user account = new user();
        account.setUserId("demo-admin");
        account.setEmailId("demo@medcare.local");
        account.setRoles(java.util.Set.of("PATIENT"));
        when(userRepository.findAllByEmailIdIgnoreCase("demo@medcare.local")).thenReturn(List.of(account));
        when(userRepository.save(account)).thenReturn(account);

        user promoted = userService.promoteExistingAccountToSuperAdmin(" DEMO@MEDCARE.LOCAL ");

        assertEquals(java.util.Set.of("PATIENT", "SUPER_ADMIN"), promoted.getRoles());
        verify(userRepository).save(account);
    }

    @Test
    void refusesPromotionWhenTheConfiguredEmailIsNotUnique() {
        when(userRepository.findAllByEmailIdIgnoreCase("demo@medcare.local"))
                .thenReturn(List.of(new user(), new user()));

        assertThrows(IllegalStateException.class,
                () -> userService.promoteExistingAccountToSuperAdmin("demo@medcare.local"));
    }

    @Test
    void publicPatientSignupDoesNotCreateAnUnverifiedPatientProfile() {
        user request = new user("StrongPatientPass2026", "patient-one", "patient@example.test", "5557654321");
        when(userRepository.findAllByEmailIdIgnoreCase("patient@example.test")).thenReturn(List.of());
        when(passwordEncoder.encode("StrongPatientPass2026")).thenReturn("encoded-password");
        when(userRepository.save(request)).thenReturn(request);

        user created = userService.createUser(request);

        assertEquals(Set.of("PATIENT"), created.getRoles());
        verify(userRepository).save(request);
        verify(patientRepository, never()).save(any(Patient.class));
    }

    @Test
    void createsStaffAccountsWithEncodedPasswordsAndAssignedRoles() {
        user request = new user("StrongStaffPass2026", "crm-one", "CRM@example.test", "5551234567");
        when(userRepository.findAllByEmailIdIgnoreCase("crm@example.test")).thenReturn(List.of());
        when(userRepository.findByUserId("crm-one")).thenReturn(List.of());
        when(passwordEncoder.encode("StrongStaffPass2026")).thenReturn("encoded-password");
        when(userRepository.save(request)).thenReturn(request);

        user created = userService.createStaffUser(request, Set.of(" crm_executive "));

        assertEquals("crm@example.test", created.getEmailId());
        assertEquals("encoded-password", created.getPassword());
        assertEquals(Set.of("CRM_EXECUTIVE"), created.getRoles());
        verify(userRepository).save(request);
    }

    @Test
    void refusesPatientRoleWhenCreatingAStaffAccount() {
        user request = new user("StrongStaffPass2026", "crm-one", "crm@example.test", "5551234567");

        assertThrows(ResponseStatusException.class,
                () -> userService.createStaffUser(request, Set.of("PATIENT")));
    }

    @Test
    void createsPatientLoginWithEncodedPasswordAndPatientProfile() {
        when(userRepository.findAllByEmailIdIgnoreCase("patient@example.test")).thenReturn(List.of());
        when(userRepository.findByUserId("patient-one")).thenReturn(List.of());
        when(passwordEncoder.encode("StrongPatientPass2026")).thenReturn("encoded-password");
        when(userRepository.save(any(user.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(patientRepository.findAllByPatientEmailIdIgnoreCase("patient@example.test")).thenReturn(List.of());
        when(patientRepository.save(any(Patient.class))).thenAnswer(invocation -> invocation.getArgument(0));

        user created = userService.createPatientAccount(
                " patient-one ", "Patient@Example.Test", "5557654321", "StrongPatientPass2026",
                "Pat Example", "42", "Female", "12 Example Street");

        assertEquals("patient-one", created.getUserId());
        assertEquals("patient@example.test", created.getEmailId());
        assertEquals("encoded-password", created.getPassword());
        assertEquals(Set.of("PATIENT"), created.getRoles());
        verify(patientRepository, org.mockito.Mockito.times(2)).save(any(Patient.class));
    }

    @Test
    void createsDoctorAccountOnlyWhenLinkedToAnExistingDoctorProfile() {
        user request = new user("StrongDoctorPass2026", "doctor-one", "doctor@example.test", "5551234567");
        request.setDoctorId("doctor-profile-1");
        Doctor doctor = new Doctor();
        doctor.setPayrollEmployeeCode("DT-000042");
        when(doctorRepository.findById("doctor-profile-1")).thenReturn(Optional.of(doctor));
        when(userRepository.findAllByEmailIdIgnoreCase("doctor@example.test")).thenReturn(List.of());
        when(userRepository.findByUserId("doctor-one")).thenReturn(List.of());
        when(passwordEncoder.encode("StrongDoctorPass2026")).thenReturn("encoded-password");
        when(userRepository.save(request)).thenReturn(request);

        user created = userService.createStaffUser(request, Set.of("DOCTOR"));

        assertEquals("doctor-profile-1", created.getDoctorId());
        assertEquals("DT-000042", created.getPayrollEmployeeCode());
        assertEquals(Set.of("DOCTOR"), created.getRoles());
    }

    @Test
    void createsDoctorProfileAlongsideDoctorAccount() {
        user request = new user("StrongDoctorPass2026", "doctor-two", "doctor2@example.test", "5551234567");
        DoctorProfileRequest profile = new DoctorProfileRequest();
        profile.setDoctorName("Dr. New");
        profile.setDoctorSpecialistName("Cardiology");
        profile.setDoctorAvailabletime(List.of("09:00", "09:30"));
        profile.setDoctorfee(500);
        when(userRepository.findAllByEmailIdIgnoreCase("doctor2@example.test")).thenReturn(List.of());
        when(userRepository.findByUserId("doctor-two")).thenReturn(List.of());
        when(passwordEncoder.encode("StrongDoctorPass2026")).thenReturn("encoded-password");
        when(doctorRepository.save(any(Doctor.class))).thenAnswer(invocation -> {
            Doctor doctor = invocation.getArgument(0);
            doctor.setId("doctor-profile-new");
            return doctor;
        });
        when(userRepository.save(request)).thenReturn(request);

        user created = userService.createStaffUser(request, Set.of("DOCTOR"), profile);

        assertEquals("doctor-profile-new", created.getDoctorId());
        verify(doctorRepository).save(any(Doctor.class));
        verify(userRepository).save(request);
    }

    @Test
    void createsOrReusesDoctorProfileForVerifiedPayrollEmployee() {
        user request = new user("StrongDoctorPass2026", "doctor-payroll", "doctor-payroll@example.test", "5551234567");
        PayrollEmployeeClient.PayrollDoctorEmployee payrollEmployee =
                new PayrollEmployeeClient.PayrollDoctorEmployee(
                        "DT-000042", "Dr. Example", "Cardiology", "5551234567");
        when(doctorRepository.findAllByPayrollEmployeeCodeIgnoreCase("DT-000042")).thenReturn(List.of());
        when(doctorRepository.findAllByEmployeeIdIgnoreCase("DT-000042")).thenReturn(List.of());
        when(userRepository.findAllByEmailIdIgnoreCase("doctor-payroll@example.test")).thenReturn(List.of());
        when(userRepository.findByUserId("doctor-payroll")).thenReturn(List.of());
        when(passwordEncoder.encode("StrongDoctorPass2026")).thenReturn("encoded-password");
        when(doctorRepository.save(any(Doctor.class))).thenAnswer(invocation -> {
            Doctor doctor = invocation.getArgument(0);
            doctor.setId("doctor-profile-payroll");
            return doctor;
        });
        when(userRepository.save(request)).thenReturn(request);

        user created = userService.createStaffUser(request, Set.of("DOCTOR"), null, payrollEmployee);

        assertEquals("doctor-profile-payroll", created.getDoctorId());
        assertEquals("DT-000042", created.getPayrollEmployeeCode());
        verify(doctorRepository).save(any(Doctor.class));
        verify(userRepository).save(request);
    }

    @Test
    void refusesToLinkPayrollEmployeeToAnotherDoctorLogin() {
        user request = new user("StrongDoctorPass2026", "doctor-payroll", "doctor-payroll@example.test", "5551234567");
        PayrollEmployeeClient.PayrollDoctorEmployee payrollEmployee =
                new PayrollEmployeeClient.PayrollDoctorEmployee(
                        "DT-000042", "Dr. Example", "Cardiology", "5551234567");
        Doctor existingDoctor = new Doctor();
        existingDoctor.setId("doctor-profile-payroll");
        existingDoctor.setPayrollEmployeeCode("DT-000042");
        user existingAccount = new user();
        existingAccount.setId("other-account");
        existingAccount.setDoctorId("doctor-profile-payroll");
        when(doctorRepository.findAllByPayrollEmployeeCodeIgnoreCase("DT-000042"))
                .thenReturn(List.of(existingDoctor));
        when(doctorRepository.findAllByEmployeeIdIgnoreCase("DT-000042")).thenReturn(List.of());
        when(userRepository.findAll()).thenReturn(List.of(existingAccount));

        assertThrows(ResponseStatusException.class,
                () -> userService.createStaffUser(request, Set.of("DOCTOR"), null, payrollEmployee));
        verify(doctorRepository, never()).save(any(Doctor.class));
        verify(userRepository, never()).save(any(user.class));
    }

    @Test
    void preservesExistingDoctorScheduleAndFeeWhenLinkingPayrollEmployee() {
        user request = new user("StrongDoctorPass2026", "doctor-payroll", "doctor-payroll@example.test", "5551234567");
        PayrollEmployeeClient.PayrollDoctorEmployee payrollEmployee =
                new PayrollEmployeeClient.PayrollDoctorEmployee(
                        "DT-000042", "Dr. Example", "Cardiology", "5551234567");
        Doctor existingDoctor = new Doctor();
        existingDoctor.setId("doctor-profile-payroll");
        existingDoctor.setEmployeeId("DT-LOCAL-1");
        existingDoctor.setDoctorAvailabletime(List.of("09:00", "09:30"));
        existingDoctor.setDoctorslot(2);
        existingDoctor.setDoctorfee(500);
        when(doctorRepository.findAllByPayrollEmployeeCodeIgnoreCase("DT-000042"))
                .thenReturn(List.of(existingDoctor));
        when(doctorRepository.findAllByEmployeeIdIgnoreCase("DT-000042")).thenReturn(List.of());
        when(userRepository.findAllByEmailIdIgnoreCase("doctor-payroll@example.test")).thenReturn(List.of());
        when(userRepository.findByUserId("doctor-payroll")).thenReturn(List.of());
        when(passwordEncoder.encode("StrongDoctorPass2026")).thenReturn("encoded-password");
        when(doctorRepository.save(existingDoctor)).thenReturn(existingDoctor);
        when(userRepository.save(request)).thenReturn(request);

        user created = userService.createStaffUser(request, Set.of("DOCTOR"), null, payrollEmployee);

        assertEquals("doctor-profile-payroll", created.getDoctorId());
        assertEquals("DT-LOCAL-1", existingDoctor.getEmployeeId());
        assertEquals("DT-000042", existingDoctor.getPayrollEmployeeCode());
        assertEquals(List.of("09:00", "09:30"), existingDoctor.getDoctorAvailabletime());
        assertEquals(2, existingDoctor.getDoctorslot());
        assertEquals(500, existingDoctor.getDoctorfee());
    }

    @Test
    void preservesDoctorAccessAndRepairsAccountPayrollCodeFromTheLinkedProfile() {
        user account = new user();
        account.setEmailId("doctor@example.test");
        account.setPassword("encoded-password");
        account.setDoctorId("doctor-profile-1");
        account.setRoles(Set.of("DOCTOR"));
        Doctor doctor = new Doctor();
        doctor.setId("doctor-profile-1");
        doctor.setPayrollEmployeeCode("DT-000042");
        when(userRepository.findAllByEmailIdIgnoreCase("doctor@example.test")).thenReturn(List.of(account));
        when(passwordEncoder.matches("StrongDoctorPass2026", "encoded-password")).thenReturn(true);
        when(doctorRepository.findById("doctor-profile-1")).thenReturn(Optional.of(doctor));
        when(userRepository.save(account)).thenReturn(account);

        user authenticated = userService.authenticate("doctor@example.test", "StrongDoctorPass2026");

        assertEquals(Set.of("DOCTOR"), authenticated.getRoles());
        assertEquals("DT-000042", authenticated.getPayrollEmployeeCode());
        verify(userRepository).save(account);
    }

    @Test
    void acceptsLegacyPayrollCodeStoredAsTheDoctorEmployeeIdOnlyWhenAccountCodeMatches() {
        user account = new user();
        account.setDoctorId("doctor-profile-1");
        account.setPayrollEmployeeCode("DT-000042");
        Doctor doctor = new Doctor();
        doctor.setId("doctor-profile-1");
        doctor.setEmployeeId("DT-000042");
        when(doctorRepository.findById("doctor-profile-1")).thenReturn(Optional.of(doctor));

        assertTrue(userService.hasValidPayrollDoctorLink(account));

        account.setPayrollEmployeeCode("DT-999999");
        assertFalse(userService.hasValidPayrollDoctorLink(account));
    }

    @Test
    void resolvesLegacyDoctorAccountIdentifierThroughThePayrollLinkedProfile() {
        user account = new user();
        account.setDoctorId("DT-000042");
        account.setPayrollEmployeeCode("DT-000042");
        Doctor doctor = new Doctor();
        doctor.setId("doctor-profile-1");
        doctor.setPayrollEmployeeCode("DT-000042");
        when(doctorRepository.findById("DT-000042")).thenReturn(Optional.empty());
        when(doctorRepository.findAllByPayrollEmployeeCodeIgnoreCase("DT-000042")).thenReturn(List.of(doctor));
        when(doctorRepository.findAllByEmployeeIdIgnoreCase("DT-000042")).thenReturn(List.of());

        assertEquals("doctor-profile-1", userService.findLinkedPayrollDoctorProfile(account).getId());
    }

    @Test
    void removesDoctorAccessFromAnAccountWithoutAPayrollEmployeeLinkAtLogin() {
        user account = new user();
        account.setId("account-1");
        account.setEmailId("doctor@example.test");
        account.setPassword("encoded-password");
        account.setDoctorId("doctor-profile-1");
        account.setRoles(Set.of("DOCTOR", "CRM_EXECUTIVE", "HOSPITAL_ADMIN"));
        when(userRepository.findAllByEmailIdIgnoreCase("doctor@example.test")).thenReturn(List.of(account));
        when(passwordEncoder.matches("StrongDoctorPass2026", "encoded-password")).thenReturn(true);
        when(userRepository.save(account)).thenReturn(account);

        user authenticated = userService.authenticate("doctor@example.test", "StrongDoctorPass2026");

        assertEquals(Set.of("CRM_EXECUTIVE", "HOSPITAL_ADMIN"), authenticated.getRoles());
        verify(userRepository).save(account);
    }

    @Test
    void refusesLoginWhenAnUnlinkedDoctorHasNoOtherRoles() {
        user account = new user();
        account.setEmailId("doctor@example.test");
        account.setPassword("encoded-password");
        account.setDoctorId("doctor-profile-1");
        account.setRoles(Set.of("DOCTOR"));
        when(userRepository.findAllByEmailIdIgnoreCase("doctor@example.test")).thenReturn(List.of(account));
        when(passwordEncoder.matches("StrongDoctorPass2026", "encoded-password")).thenReturn(true);

        assertNull(userService.authenticate("doctor@example.test", "StrongDoctorPass2026"));
        verify(userRepository, never()).save(any(user.class));
    }

    @Test
    void refusesToAssignDoctorRoleWithoutPayrollEmployeeLink() {
        user account = new user();
        account.setId("account-1");
        account.setUserId("staff-one");
        account.setRoles(Set.of("CRM_EXECUTIVE"));
        when(userRepository.findByUserId("staff-one")).thenReturn(List.of(account));

        assertThrows(ResponseStatusException.class,
                () -> userService.updateRoles("staff-one", Set.of("CRM_EXECUTIVE", "DOCTOR")));
        verify(userRepository, never()).save(any(user.class));
    }
}
