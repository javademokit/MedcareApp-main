package com.example.MedcareApp.services;

import com.example.MedcareApp.Entity.Patient;
import com.example.MedcareApp.Entity.Doctor;
import com.example.MedcareApp.Entity.user;
import com.example.MedcareApp.Interafce.DoctorRepository;
import com.example.MedcareApp.Interafce.PatientRepository;
import com.example.MedcareApp.Interafce.UserRepository;
import com.example.MedcareApp.web.DoctorProfileRequest;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

@Service
public class UserService {
    private static final Set<String> ALLOWED_ROLES = Set.of(
            "SUPER_ADMIN", "HOSPITAL_ADMIN", "CLINIC_ADMIN", "DOCTOR", "NURSE", "HEAD_NURSE",
            "RECEPTIONIST", "CRM_EXECUTIVE", "BILLING_EXECUTIVE", "FINANCE", "HR", "PHARMACIST",
            "LAB_TECHNICIAN", "PATIENT");

    private final UserRepository userRepository;
    private final PatientRepository patientRepository;
    private final DoctorRepository doctorRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(
            UserRepository userRepository,
            PatientRepository patientRepository,
            DoctorRepository doctorRepository,
            PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.patientRepository = patientRepository;
        this.doctorRepository = doctorRepository;
        this.passwordEncoder = passwordEncoder;
    }

    public user createUser(user newUser) {
        if (newUser == null || !StringUtils.hasText(newUser.getEmailId())
                || !StringUtils.hasText(newUser.getUserId())
                || newUser.getPassword() == null || newUser.getPassword().length() < 12) {
            throw new IllegalArgumentException("Enter a user name, valid email, and a password of at least 12 characters");
        }
        String normalizedEmail = newUser.getEmailId().trim().toLowerCase(Locale.ROOT);
        if (!userRepository.findAllByEmailIdIgnoreCase(normalizedEmail).isEmpty()) {
            throw new IllegalArgumentException("An account with this email already exists");
        }
        newUser.setEmailId(normalizedEmail);
        newUser.setRoles(Set.of("PATIENT"));
        newUser.setActive(true);
        newUser.setPassword(passwordEncoder.encode(newUser.getPassword()));
        return userRepository.save(newUser);
    }

    public user createStaffUser(user newUser, Set<String> roles) {
        return createStaffUser(newUser, roles, null);
    }

    public user createStaffUser(user newUser, Set<String> roles, DoctorProfileRequest doctorProfile) {
        return createStaffUser(newUser, roles, doctorProfile, null);
    }

    public user createStaffUser(
            user newUser,
            Set<String> roles,
            DoctorProfileRequest doctorProfile,
            PayrollEmployeeClient.PayrollDoctorEmployee payrollEmployee) {
        if (newUser == null || !StringUtils.hasText(newUser.getEmailId())
                || !StringUtils.hasText(newUser.getUserId())
                || newUser.getPassword() == null || newUser.getPassword().length() < 12) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Enter a user name, valid email, and a password of at least 12 characters");
        }

        String normalizedEmail = newUser.getEmailId().trim().toLowerCase(Locale.ROOT);
        String normalizedUserId = newUser.getUserId().trim();
        Set<String> normalizedRoles = roles == null ? Set.of() : roles.stream()
                .map(role -> role == null ? "" : role.trim().toUpperCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        Set<String> staffRoles = new java.util.HashSet<>(ALLOWED_ROLES);
        staffRoles.remove("PATIENT");

        if (normalizedRoles.isEmpty() || !staffRoles.containsAll(normalizedRoles)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select one or more valid staff roles");
        }
        Doctor linkedDoctor = null;
        if (normalizedRoles.contains("DOCTOR")) {
            if (doctorProfile != null) {
                if (StringUtils.hasText(newUser.getDoctorId()) || payrollEmployee != null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Choose one doctor profile or payroll employee link");
                }
            } else if (payrollEmployee != null) {
                if (StringUtils.hasText(newUser.getDoctorId())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Choose either a payroll employee or an existing doctor profile");
                }
                validatePayrollDoctorEmployee(payrollEmployee);
                linkedDoctor = findPayrollDoctorProfile(payrollEmployee.code());
                if (linkedDoctor != null) ensureDoctorProfileUnlinked(linkedDoctor.getId(), null);
            } else {
                linkedDoctor = validateDoctorProfile(newUser.getDoctorId());
                if (!StringUtils.hasText(linkedDoctor.getPayrollEmployeeCode())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Doctor accounts must be linked to a Payroll Desk employee");
                }
                ensureDoctorProfileUnlinked(newUser.getDoctorId(), null);
                newUser.setPayrollEmployeeCode(linkedDoctor.getPayrollEmployeeCode());
            }
        } else {
            if (doctorProfile != null || payrollEmployee != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "A doctor employee link can only be used for a doctor account");
            }
            newUser.setDoctorId(null);
            newUser.setPayrollEmployeeCode(null);
        }
        if (!userRepository.findAllByEmailIdIgnoreCase(normalizedEmail).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with this email already exists");
        }
        if (!userRepository.findByUserId(normalizedUserId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with this user ID already exists");
        }

        newUser.setUserId(normalizedUserId);
        newUser.setEmailId(normalizedEmail);
        newUser.setRoles(normalizedRoles);
        newUser.setActive(true);
        newUser.setPassword(passwordEncoder.encode(newUser.getPassword()));
        if (normalizedRoles.contains("DOCTOR") && payrollEmployee != null) {
            Doctor doctor = linkedDoctor == null ? newPayrollDoctorProfile(payrollEmployee) : linkedDoctor;
            doctor.setPayrollEmployeeCode(payrollEmployee.code());
            if (!StringUtils.hasText(doctor.getEmployeeId())) {
                doctor.setEmployeeId(StaffIdentifierGenerator.generate("DT"));
            }
            Doctor savedDoctor = doctorRepository.save(doctor);
            newUser.setDoctorId(savedDoctor.getId());
            newUser.setPayrollEmployeeCode(payrollEmployee.code());
        } else if (normalizedRoles.contains("DOCTOR") && doctorProfile != null) {
            Doctor doctor = new Doctor();
            doctor.setDoctorName(doctorProfile.getDoctorName().trim());
            doctor.setDoctorSpecialistName(doctorProfile.getDoctorSpecialistName().trim());
            doctor.setDoctorMobileNo(StringUtils.trimWhitespace(doctorProfile.getDoctorMobileNo()));
            doctor.setDoctorDestination(StringUtils.trimWhitespace(doctorProfile.getDoctorDestination()));
            List<String> availableTimes = doctorProfile.getDoctorAvailabletime().stream()
                    .map(String::trim)
                    .distinct()
                    .toList();
            doctor.setDoctorAvailabletime(availableTimes);
            doctor.setDoctorslot(availableTimes.size());
            doctor.setDoctorfee(doctorProfile.getDoctorfee());
            doctor.setEmployeeId(StaffIdentifierGenerator.generate("DT"));
            Doctor savedDoctor = doctorRepository.save(doctor);
            newUser.setDoctorId(savedDoctor.getId());
            newUser.setPayrollEmployeeCode(null);
        } else if (normalizedRoles.contains("DOCTOR") && linkedDoctor != null) {
            newUser.setPayrollEmployeeCode(linkedDoctor.getPayrollEmployeeCode());
        }
        if (normalizedRoles.contains("PHARMACIST")) {
            newUser.setEmployeeCode(StaffIdentifierGenerator.generate("PT"));
        }
        return userRepository.save(newUser);
    }

    public user createPatientAccount(
            String userId,
            String emailId,
            String mobileNo,
            String password,
            String patientName,
            String patientAge,
            String gender,
            String patientAddress) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(emailId)
                || !StringUtils.hasText(password) || password.length() < 12
                || !StringUtils.hasText(patientName)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "User ID, patient name, valid email, and a password of at least 12 characters are required");
        }
        String normalizedEmail = emailId.trim().toLowerCase(Locale.ROOT);
        String normalizedUserId = userId.trim();
        if (!userRepository.findAllByEmailIdIgnoreCase(normalizedEmail).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with this email already exists");
        }
        if (!userRepository.findByUserId(normalizedUserId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with this user ID already exists");
        }

        user account = new user();
        account.setUserId(normalizedUserId);
        account.setEmailId(normalizedEmail);
        account.setMobileNo(StringUtils.trimWhitespace(mobileNo));
        account.setPassword(passwordEncoder.encode(password));
        account.setRoles(Set.of("PATIENT"));
        account.setActive(true);
        user savedAccount = userRepository.save(account);

        Patient patient = ensurePatientProfileForUser(savedAccount);
        patient.setPatientName(patientName.trim());
        patient.setPatientmobileNo(StringUtils.trimWhitespace(mobileNo));
        patient.setPatientAge(StringUtils.trimWhitespace(patientAge));
        patient.setGender(StringUtils.trimWhitespace(gender));
        patient.setPatientAddress(StringUtils.trimWhitespace(patientAddress));
        patientRepository.save(patient);
        return savedAccount;
    }

    public user assignPayrollDoctorEmployee(
            String userId,
            PayrollEmployeeClient.PayrollDoctorEmployee payrollEmployee) {
        List<user> matches = userRepository.findByUserId(userId);
        if (matches.size() != 1) {
            throw new ResponseStatusException(matches.isEmpty() ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT,
                    matches.isEmpty() ? "User not found" : "User ID is not unique");
        }
        user account = matches.get(0);
        validatePayrollDoctorEmployee(payrollEmployee);
        Doctor doctor = findPayrollDoctorProfile(payrollEmployee.code());
        if (doctor != null) {
            ensureDoctorProfileUnlinked(doctor.getId(), account.getId());
        }
        doctor = savePayrollDoctorProfile(payrollEmployee, doctor);
        account.setDoctorId(doctor.getId());
        account.setPayrollEmployeeCode(payrollEmployee.code());
        return userRepository.save(account);
    }

    private Doctor findPayrollDoctorProfile(String employeeCode) {
        List<Doctor> matches = findDoctorProfilesByPayrollCode(employeeCode);
        if (matches.size() > 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Multiple doctor profiles match this payroll employee ID");
        }
        return matches.isEmpty() ? null : matches.get(0);
    }

    private List<Doctor> findDoctorProfilesByPayrollCode(String employeeCode) {
        return java.util.stream.Stream.concat(
                        doctorRepository.findAllByPayrollEmployeeCodeIgnoreCase(employeeCode).stream(),
                        doctorRepository.findAllByEmployeeIdIgnoreCase(employeeCode).stream())
                .collect(java.util.stream.Collectors.toMap(
                        Doctor::getId, doctor -> doctor, (first, ignored) -> first))
                .values().stream()
                .toList();
    }

    private void validatePayrollDoctorEmployee(PayrollEmployeeClient.PayrollDoctorEmployee employee) {
        if (!StringUtils.hasText(employee.code()) || !StringUtils.hasText(employee.name())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A valid payroll doctor employee is required");
        }
    }

    private Doctor newPayrollDoctorProfile(PayrollEmployeeClient.PayrollDoctorEmployee employee) {
        Doctor doctor = new Doctor();
        doctor.setEmployeeId(StaffIdentifierGenerator.generate("DT"));
        doctor.setPayrollEmployeeCode(employee.code());
        doctor.setDoctorName(employee.name());
        doctor.setDoctorSpecialistName(StringUtils.hasText(employee.department())
                ? employee.department() : "General medicine");
        doctor.setDoctorMobileNo(StringUtils.hasText(employee.phone()) ? employee.phone() : null);
        doctor.setDoctorDestination(StringUtils.hasText(employee.department())
                ? employee.department() : "Not assigned");
        doctor.setDoctorAvailabletime(List.of());
        doctor.setDoctorslot(0);
        doctor.setDoctorfee(0);
        return doctor;
    }

    private Doctor savePayrollDoctorProfile(
            PayrollEmployeeClient.PayrollDoctorEmployee employee,
            Doctor doctor) {
        Doctor profile = doctor == null ? newPayrollDoctorProfile(employee) : doctor;
        profile.setPayrollEmployeeCode(employee.code());
        if (!StringUtils.hasText(profile.getEmployeeId())) {
            profile.setEmployeeId(StaffIdentifierGenerator.generate("DT"));
        }
        return doctorRepository.save(profile);
    }

    public boolean hasValidPayrollDoctorLink(user account) {
        return findLinkedPayrollDoctorProfile(account) != null;
    }

    public Doctor findLinkedPayrollDoctorProfile(user account) {
        if (account == null || !StringUtils.hasText(account.getDoctorId())) return null;
        String doctorIdentifier = account.getDoctorId().trim();
        Doctor doctor = doctorRepository.findById(doctorIdentifier).orElse(null);
        if (doctor == null) {
            List<Doctor> matches = findDoctorProfilesByPayrollCode(doctorIdentifier);
            if (matches.size() != 1) return null;
            doctor = matches.get(0);
        }
        if (doctor == null) return null;

        String accountPayrollCode = account.getPayrollEmployeeCode();
        String doctorPayrollCode = doctor.getPayrollEmployeeCode();
        if (StringUtils.hasText(doctorPayrollCode)) {
            return !StringUtils.hasText(accountPayrollCode)
                    || doctorPayrollCode.trim().equalsIgnoreCase(accountPayrollCode.trim())
                    ? doctor : null;
        }
        return StringUtils.hasText(accountPayrollCode)
                && StringUtils.hasText(doctor.getEmployeeId())
                && doctor.getEmployeeId().trim().equalsIgnoreCase(accountPayrollCode.trim())
                ? doctor : null;
    }

    private void ensureDoctorProfileUnlinked(String doctorId, String exceptUserId) {
        boolean doctorAlreadyLinked = userRepository.findAll().stream()
                .anyMatch(other -> !java.util.Objects.equals(other.getId(), exceptUserId)
                        && other.getDoctorId() != null
                        && other.getDoctorId().equals(doctorId.trim()));
        if (doctorAlreadyLinked) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This doctor profile is already linked to another login account");
        }
    }

    private Doctor validateDoctorProfile(String doctorId) {
        if (!StringUtils.hasText(doctorId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Select a doctor profile for this doctor account");
        }
        return doctorRepository.findById(doctorId.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Selected doctor profile was not found"));
    }

    public user authenticate(String emailId, String rawPassword) {
        if (!StringUtils.hasText(emailId) || rawPassword == null) return null;
        List<user> matchingUsers = userRepository.findAllByEmailIdIgnoreCase(
                emailId.trim().toLowerCase(Locale.ROOT));
        if (matchingUsers.size() != 1) return null;
        user account = matchingUsers.get(0);
        if (!account.isActive() || !StringUtils.hasText(account.getPassword())) return null;
        String storedPassword = account.getPassword();
        boolean passwordNeedsUpgrade = false;
        if (!passwordEncoder.matches(rawPassword, storedPassword)) {
            if (storedPassword.startsWith("$2") || !storedPassword.equals(rawPassword)) return null;
            account.setPassword(passwordEncoder.encode(rawPassword));
            passwordNeedsUpgrade = true;
        }
        boolean rolesChanged = false;
        boolean payrollLinkRepaired = false;
        if (account.getRoles().contains("DOCTOR")) {
            Doctor linkedDoctor = findLinkedPayrollDoctorProfile(account);
            if (linkedDoctor == null) {
                Set<String> remainingRoles = account.getRoles().stream()
                        .filter(role -> !"DOCTOR".equals(role))
                        .collect(java.util.stream.Collectors.toUnmodifiableSet());
                if (remainingRoles.isEmpty()) return null;
                account.setRoles(remainingRoles);
                rolesChanged = true;
            } else {
                if (StringUtils.hasText(linkedDoctor.getId())
                        && !linkedDoctor.getId().equals(account.getDoctorId())) {
                    account.setDoctorId(linkedDoctor.getId());
                    payrollLinkRepaired = true;
                }
                if (!StringUtils.hasText(account.getPayrollEmployeeCode())
                        && StringUtils.hasText(linkedDoctor.getPayrollEmployeeCode())) {
                    account.setPayrollEmployeeCode(linkedDoctor.getPayrollEmployeeCode().trim());
                    payrollLinkRepaired = true;
                }
            }
        }
        if (passwordNeedsUpgrade || rolesChanged || payrollLinkRepaired) return userRepository.save(account);
        return account;
    }

    public List<user> getAllUsers() {
        return userRepository.findAll().stream().map(account -> {
            if (account.getRoles().contains("PHARMACIST")
                    && (account.getEmployeeCode() == null || !account.getEmployeeCode().startsWith("PT-"))) {
                account.setEmployeeCode(StaffIdentifierGenerator.generate("PT"));
                return userRepository.save(account);
            }
            return account;
        }).toList();
    }

    public List<user> findByUserId(String userId) {
        return userRepository.findByUserId(userId);
    }

    public user updateUser(String userId, user updates) {
        List<user> existingUsers = userRepository.findByUserId(userId);
        if (existingUsers.size() != 1) {
            throw new ResponseStatusException(existingUsers.isEmpty() ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT,
                    existingUsers.isEmpty() ? "User not found" : "User ID is not unique");
        }
        user existingUser = existingUsers.get(0);
        if (StringUtils.hasText(updates.getEmailId())) {
            String email = updates.getEmailId().trim().toLowerCase(Locale.ROOT);
            boolean emailUsedByAnotherAccount = userRepository.findAllByEmailIdIgnoreCase(email).stream()
                    .anyMatch(account -> !account.getId().equals(existingUser.getId()));
            if (emailUsedByAnotherAccount) throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already in use");
            existingUser.setEmailId(email);
        }
        if (StringUtils.hasText(updates.getMobileNo())) existingUser.setMobileNo(updates.getMobileNo().trim());
        if (StringUtils.hasText(updates.getPassword())) {
            if (updates.getPassword().length() < 12) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be at least 12 characters");
            }
            existingUser.setPassword(passwordEncoder.encode(updates.getPassword()));
        }
        return userRepository.save(existingUser);
    }

    public user updateRoles(String userId, Set<String> roles) {
        if (roles == null || roles.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "At least one role is required");
        }
        Set<String> normalizedRoles = roles.stream()
                .map(role -> role == null ? "" : role.trim().toUpperCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (!ALLOWED_ROLES.containsAll(normalizedRoles)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "One or more roles are invalid");
        }
        List<user> matches = userRepository.findByUserId(userId);
        if (matches.size() != 1) {
            throw new ResponseStatusException(matches.isEmpty() ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT,
                    matches.isEmpty() ? "User not found" : "User ID is not unique");
        }
        user account = matches.get(0);
        if (normalizedRoles.contains("DOCTOR") && !hasValidPayrollDoctorLink(account)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Link this account to a Payroll Desk doctor employee before assigning the DOCTOR role");
        }
        account.setRoles(normalizedRoles);
        return userRepository.save(account);
    }

    public user setActive(String userId, boolean active) {
        List<user> matches = userRepository.findByUserId(userId);
        if (matches.size() != 1) {
            throw new ResponseStatusException(matches.isEmpty() ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT,
                    matches.isEmpty() ? "User not found" : "User ID is not unique");
        }
        user account = matches.get(0);
        account.setActive(active);
        return userRepository.save(account);
    }

    public user getUserByEmail(String emailId) {
        List<user> matchingUsers = userRepository.findAllByEmailIdIgnoreCase(emailId);
        return matchingUsers.size() == 1 ? matchingUsers.get(0) : null;
    }

    public Patient ensurePatientProfileForUser(user account) {
        if (account == null || !StringUtils.hasText(account.getEmailId())) {
            throw new IllegalArgumentException("A valid account email is required to create a patient profile");
        }

        String normalizedEmail = account.getEmailId().trim().toLowerCase(Locale.ROOT);
        List<Patient> matches = patientRepository.findAllByPatientEmailIdIgnoreCase(normalizedEmail);
        if (matches.size() > 1) {
            throw new IllegalStateException("Multiple patient profiles use this email. Contact reception to resolve the records.");
        }
        if (!matches.isEmpty()) {
            return matches.get(0);
        }

        Patient patient = new Patient();
        patient.setPatientId(PatientIdentifierGenerator.generate(
                patientId -> !patientRepository.findAllByPatientId(patientId).isEmpty()));
        patient.setPatientName(StringUtils.hasText(account.getUserId()) ? account.getUserId().trim() : "Patient");
        patient.setPatientEmailId(normalizedEmail);
        patient.setPatientmobileNo(account.getMobileNo() == null ? null : account.getMobileNo().trim());
        patient.setPatientAddress(null);
        patient.setPatientAge(null);
        patient.setGender(null);
        patient.setPatientAppointmentdate(null);
        return patientRepository.save(patient);
    }

    public user promoteExistingAccountToSuperAdmin(String emailId) {
        if (!StringUtils.hasText(emailId)) {
            throw new IllegalArgumentException("An exact account email is required for administrator promotion");
        }
        List<user> matchingUsers = userRepository.findAllByEmailIdIgnoreCase(
                emailId.trim().toLowerCase(Locale.ROOT));
        if (matchingUsers.size() != 1) {
            throw new IllegalStateException(matchingUsers.isEmpty()
                    ? "No account found for the configured bootstrap administrator email"
                    : "Multiple accounts match the configured bootstrap administrator email");
        }
        user account = matchingUsers.get(0);
        Set<String> roles = new java.util.HashSet<>(account.getRoles());
        roles.add("SUPER_ADMIN");
        account.setRoles(roles);
        return userRepository.save(account);
    }

    public void deleteUser(String userId) {
        List<user> matches = userRepository.findByUserId(userId);
        if (matches.size() != 1) {
            throw new ResponseStatusException(matches.isEmpty() ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT,
                    matches.isEmpty() ? "User not found" : "User ID is not unique");
        }
        userRepository.delete(matches.get(0));
    }
}
