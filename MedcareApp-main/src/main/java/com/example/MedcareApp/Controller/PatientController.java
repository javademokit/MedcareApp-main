package com.example.MedcareApp.Controller;

import com.example.MedcareApp.Entity.Patient;
import com.example.MedcareApp.Interafce.PatientRepository;
import com.example.MedcareApp.web.PatientAdmissionRequest;
import com.example.MedcareApp.services.NursingService;
import com.example.MedcareApp.services.PatientIdentifierGenerator;
import com.example.MedcareApp.web.PatientRegistrationRequest;
import jakarta.validation.Valid;
import java.security.Principal;
import java.time.LocalDate;
import java.util.Locale;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/patients")
public class PatientController {

    private final PatientRepository patientRepository;
    private final NursingService nursingService;

    public PatientController(PatientRepository patientRepository, NursingService nursingService) {
        this.patientRepository = patientRepository;
        this.nursingService = nursingService;
    }

    @GetMapping
    public List<Patient> getAllPatients() {
        return patientRepository.findAll();
    }

    @GetMapping("/{patientId}")
    public ResponseEntity<Patient> getPatient(@PathVariable String patientId) {
        return ResponseEntity.ok(findPatient(patientId));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'HOSPITAL_ADMIN', 'CLINIC_ADMIN', 'RECEPTIONIST', 'CRM_EXECUTIVE')")
    public ResponseEntity<Patient> registerPatient(@Valid @RequestBody PatientRegistrationRequest request) {
        String mobile = request.patientmobileNo().trim();
        int mobileDigits = mobile.replaceAll("\\D", "").length();
        if (!mobile.matches("[+()0-9 .-]+") || mobileDigits < 7 || mobileDigits > 15) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Enter a valid mobile number containing 7 to 15 digits");
        }
        String age = request.patientAge() == null ? "" : request.patientAge().trim();
        if (!age.isEmpty() && Integer.parseInt(age) > 150) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Age must be between 0 and 150");
        }
        if (request.dateOfBirth() != null && request.dateOfBirth().isAfter(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Date of birth cannot be in the future");
        }
        String email = request.patientEmailId() == null || request.patientEmailId().isBlank()
                ? null : request.patientEmailId().trim().toLowerCase(Locale.ROOT);
        if (email != null && !patientRepository.findAllByPatientEmailIdIgnoreCase(email).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A patient profile is already registered with this email");
        }

        Patient patient = new Patient();
        patient.setPatientId(PatientIdentifierGenerator.generate(
                id -> !patientRepository.findAllByPatientId(id).isEmpty()));
        patient.setPatientName(request.patientName().trim());
        patient.setPatientAge(age.isEmpty() ? null : age);
        patient.setDateOfBirth(request.dateOfBirth());
        patient.setGender(request.gender() == null || request.gender().isBlank()
                ? null : request.gender().trim());
        patient.setPatientEmailId(email);
        patient.setPatientmobileNo(mobile);
        patient.setPatientAddress(request.patientAddress() == null || request.patientAddress().isBlank()
                ? null : request.patientAddress().trim());
        return ResponseEntity.status(HttpStatus.CREATED).body(patientRepository.save(patient));
    }

    @PostMapping("/{patientId}/admission")
    public ResponseEntity<Patient> admitPatient(
            @PathVariable String patientId,
            @Valid @RequestBody PatientAdmissionRequest request,
            Principal principal) {
        String wardId = request.getWardId();
        if (wardId == null || wardId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a configured ward");
        }
        if (request.getBedId() == null || request.getBedId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a vacant bed");
        }
        Patient patient = nursingService.admitPatient(
                patientId, wardId, request.getBedId(), principal.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(patient);
    }

    private Patient findPatient(String patientId) {
        List<Patient> matches = patientRepository.findAllByPatientId(patientId);
        if (matches.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient ID not found");
        }
        if (matches.size() != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Patient ID is not unique");
        }
        return matches.get(0);
    }
}
