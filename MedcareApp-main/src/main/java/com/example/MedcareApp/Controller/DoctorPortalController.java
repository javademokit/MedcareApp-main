package com.example.MedcareApp.Controller;

import com.example.MedcareApp.Entity.Appointment;
import com.example.MedcareApp.Entity.Consultation;
import com.example.MedcareApp.Entity.Doctor;
import com.example.MedcareApp.Entity.Patient;
import com.example.MedcareApp.Entity.pharmacy.MedicationPrescription;
import com.example.MedcareApp.Entity.user;
import com.example.MedcareApp.Interafce.AppointmentRepository;
import com.example.MedcareApp.Interafce.ConsultationRepository;
import com.example.MedcareApp.Interafce.DoctorRepository;
import com.example.MedcareApp.Interafce.MedicalTestRepository;
import com.example.MedcareApp.Interafce.PatientRepository;
import com.example.MedcareApp.services.UserService;
import com.example.MedcareApp.services.PharmacyService;
import com.example.MedcareApp.web.DoctorConsultationRequest;
import com.example.MedcareApp.web.PrescribableMedication;
import com.example.MedcareApp.testModel.MedicalTest;
import com.example.MedcareApp.testModel.MedicalTestType;
import jakarta.validation.Valid;
import java.security.Principal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/doctor-portal")
@PreAuthorize("hasRole('DOCTOR')")
public class DoctorPortalController {
    private final UserService userService;
    private final AppointmentRepository appointmentRepository;
    private final DoctorRepository doctorRepository;
    private final PatientRepository patientRepository;
    private final ConsultationRepository consultationRepository;
    private final MedicalTestRepository medicalTestRepository;
    private final PharmacyService pharmacyService;

    public DoctorPortalController(
            UserService userService,
            AppointmentRepository appointmentRepository,
            DoctorRepository doctorRepository,
            PatientRepository patientRepository,
            ConsultationRepository consultationRepository,
            MedicalTestRepository medicalTestRepository,
            PharmacyService pharmacyService) {
        this.userService = userService;
        this.appointmentRepository = appointmentRepository;
        this.doctorRepository = doctorRepository;
        this.patientRepository = patientRepository;
        this.consultationRepository = consultationRepository;
        this.medicalTestRepository = medicalTestRepository;
        this.pharmacyService = pharmacyService;
    }

    @GetMapping("/medications")
    public List<PrescribableMedication> getPrescribableMedications(Principal principal) {
        getLinkedDoctor(principal);
        return pharmacyService.getPrescribableMedications();
    }

    @GetMapping("/dashboard")
    public Map<String, Object> getDashboard(Principal principal) {
        Doctor doctor = getLinkedDoctor(principal);
        String today = LocalDate.now().toString();
        Map<String, Appointment> appointmentsById = new LinkedHashMap<>();
        appointmentRepository.findAllByDoctorIdOrderByDateDescTimeDesc(doctor.getId())
                .forEach(appointment -> appointmentsById.put(appointment.getId(), appointment));
        appointmentRepository.findAllByDoctorOrderByDateDescTimeDesc(doctor.getDoctorName()).stream()
                .filter(appointment -> isAssignedToDoctor(appointment, doctor))
                .forEach(appointment -> appointmentsById.putIfAbsent(appointment.getId(), appointment));
        List<Appointment> appointments = new java.util.ArrayList<>(appointmentsById.values());
        appointments.sort(java.util.Comparator
                .comparing(Appointment::getDate, java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder()))
                .thenComparing(Appointment::getTime, java.util.Comparator.nullsLast(String::compareTo)));
        long upcomingWaiting = appointments.stream()
                .filter(appointment -> appointment.getDate() != null && appointment.getDate().compareTo(today) >= 0)
                .filter(appointment -> "pending".equalsIgnoreCase(appointment.getAppointmentStatus())
                        || "confirmed".equalsIgnoreCase(appointment.getAppointmentStatus()))
                .count();
        long followUps = appointments.stream()
                .filter(appointment -> appointment.getDate() != null && appointment.getDate().compareTo(today) >= 0)
                .filter(appointment -> appointment.getReason() != null
                        && appointment.getReason().toLowerCase().contains("follow"))
                .count();
        return Map.of(
                "doctor", doctor,
                "appointments", appointments,
                "waitingCount", upcomingWaiting,
                "followUpCount", followUps,
                "fromDate", today);
    }

    @GetMapping("/patients/{patientId}")
    public Map<String, Object> getPatient360(Principal principal, @PathVariable String patientId) {
        Doctor doctor = getLinkedDoctor(principal);
        Patient patient = getUniquePatient(patientId);
        boolean isAssignedPatient = appointmentRepository
                .findAllByPatientIdOrderByDateDescTimeDesc(patientId).stream()
                .anyMatch(appointment -> isAssignedToDoctor(appointment, doctor));
        if (!isAssignedPatient) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Patient has no appointment with this doctor");
        }
        return Map.of(
                "patient", patient,
                "consultations", consultationRepository.findAllByPatientIdOrderByCreatedAtDesc(patientId).stream()
                        .filter(this::isCompletedConsultation).toList(),
                "prescriptions", pharmacyService.getMedicationPrescriptionsForPatient(patientId));
    }

    @GetMapping("/consultations")
    public List<Consultation> getDoctorConsultations(Principal principal) {
        Doctor doctor = getLinkedDoctor(principal);
        return consultationRepository.findAllByDoctorIdOrderByCreatedAtDesc(doctor.getId()).stream()
                .filter(this::isCompletedConsultation).toList();
    }

    public record OpenConsultationDraftRequest(String appointmentId) {}

    @PostMapping("/consultations/drafts")
    public Consultation openConsultationDraft(
            Principal principal,
            @RequestBody OpenConsultationDraftRequest request) {
        Doctor doctor = getLinkedDoctor(principal);
        if (request == null || !StringUtils.hasText(request.appointmentId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Appointment ID is required");
        }
        Appointment appointment = appointmentRepository.findById(request.appointmentId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Appointment not found"));
        if (!isAssignedToDoctor(appointment, doctor)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Appointment is not assigned to this doctor");
        }
        if ("cancelled".equalsIgnoreCase(appointment.getAppointmentStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cancelled appointments cannot be opened");
        }
        if ("completed".equalsIgnoreCase(appointment.getAppointmentStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Completed appointments are read-only");
        }
        if (!StringUtils.hasText(appointment.getPatientId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Appointment has no linked Patient ID");
        }
        return consultationRepository.findFirstByAppointmentIdAndDoctorIdAndStatus(
                        appointment.getId(), doctor.getId(), "DRAFT")
                .orElseGet(() -> {
                    Consultation draft = new Consultation();
                    draft.setAppointmentId(appointment.getId());
                    draft.setPatientId(appointment.getPatientId());
                    draft.setDoctorId(doctor.getId());
                    draft.setDoctorName(doctor.getDoctorName());
                    draft.setStatus("DRAFT");
                    return consultationRepository.save(draft);
                });
    }

    @PutMapping("/consultations/drafts/{consultationId}")
    public Consultation saveConsultationDraft(
            Principal principal,
            @PathVariable String consultationId,
            @RequestBody DoctorConsultationRequest request) {
        Doctor doctor = getLinkedDoctor(principal);
        Consultation draft = consultationRepository.findById(consultationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Consultation draft not found"));
        if (!java.util.Objects.equals(draft.getDoctorId(), doctor.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your consultation");
        }
        if (!"DRAFT".equalsIgnoreCase(draft.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Consultation is completed and locked");
        }
        if (request == null || !java.util.Objects.equals(draft.getAppointmentId(), request.getAppointmentId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Draft appointment does not match");
        }
        applyDraft(draft, request);
        return consultationRepository.save(draft);
    }

    @PostMapping("/consultations/drafts/{consultationId}/complete")
    public ResponseEntity<Map<String, Object>> completeConsultationDraft(
            Principal principal,
            @PathVariable String consultationId,
            @Valid @RequestBody DoctorConsultationRequest request) {
        Doctor doctor = getLinkedDoctor(principal);
        Consultation draft = consultationRepository.findById(consultationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Consultation draft not found"));
        if (!java.util.Objects.equals(draft.getDoctorId(), doctor.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your consultation");
        }
        if (!"DRAFT".equalsIgnoreCase(draft.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Consultation is completed and locked");
        }
        if (!java.util.Objects.equals(draft.getAppointmentId(), request.getAppointmentId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Draft appointment does not match");
        }
        return completeConsultation(principal, request);
    }

    @PostMapping("/consultations")
    public ResponseEntity<Map<String, Object>> completeConsultation(
            Principal principal,
            @Valid @RequestBody DoctorConsultationRequest request) {
        Doctor doctor = getLinkedDoctor(principal);
        Appointment appointment = appointmentRepository.findById(request.getAppointmentId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Appointment not found"));
        if (!isAssignedToDoctor(appointment, doctor)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Appointment is not assigned to this doctor");
        }
        if ("cancelled".equalsIgnoreCase(appointment.getAppointmentStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cancelled appointments cannot be completed");
        }
        Consultation draft = consultationRepository.findFirstByAppointmentIdAndDoctorIdAndStatus(
                appointment.getId(), doctor.getId(), "DRAFT").orElse(null);
        if (draft == null && consultationRepository.existsByAppointmentId(appointment.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A consultation is already recorded for this appointment");
        }
        if (appointment.getPatientId() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Appointment has no linked Patient ID");
        }
        Patient patient = getUniquePatient(appointment.getPatientId());
        int patientAge = parseAge(patient.getPatientAge());
        List<MedicalTestType> labOrderTypes = request.getLabOrders() == null ? List.of()
                : request.getLabOrders().stream()
                        .map(String::trim)
                        .filter(value -> !value.isEmpty())
                        .map(this::parseTestType)
                        .toList();

        Consultation consultation = draft == null ? new Consultation() : draft;
        consultation.setAppointmentId(appointment.getId());
        consultation.setPatientId(appointment.getPatientId());
        consultation.setDoctorId(doctor.getId());
        consultation.setDoctorName(doctor.getDoctorName());
        consultation.setSymptoms(trimToNull(request.getSymptoms()));
        consultation.setBloodPressure(trimToNull(request.getBloodPressure()));
        consultation.setPulse(trimToNull(request.getPulse()));
        consultation.setTemperature(trimToNull(request.getTemperature()));
        consultation.setOxygenSaturation(trimToNull(request.getOxygenSaturation()));
        consultation.setWeight(trimToNull(request.getWeight()));
        consultation.setDiagnosis(request.getDiagnosis().trim());
        consultation.setPrescription(trimToNull(request.getPrescription()));
        consultation.setLabOrders(labOrderTypes.stream()
                .map(MedicalTestType::getDisplayName).toList());
        consultation.setDoctorNotes(trimToNull(request.getDoctorNotes()));
        consultation.setFollowUpDate(trimToNull(request.getFollowUpDate()));
        consultation.setStatus("COMPLETED");
        Consultation saved = consultationRepository.save(consultation);
        MedicationPrescription medicationPrescription = pharmacyService.createMedicationPrescription(
                saved.getId(), appointment.getId(), patient, doctor.getId(), doctor.getDoctorName(),
                saved.getDiagnosis(), request.getMedicationOrders());
        for (MedicalTestType testType : labOrderTypes) {
            MedicalTest order = new MedicalTest();
            order.setPatientId(appointment.getPatientId());
            order.setPatientName(patient.getPatientName());
            order.setAge(patientAge);
            order.setGender(patient.getGender());
            order.setReferredBy(doctor.getDoctorName());
            order.setTestType(testType);
            order.setRemarks("Ordered from consultation " + saved.getId());
            medicalTestRepository.save(order);
        }
        appointment.setAppointmentStatus("completed");
        appointmentRepository.save(appointment);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "consultation", saved,
                "medicationPrescription", medicationPrescription == null ? Map.of() : medicationPrescription));
    }

    private void applyDraft(Consultation draft, DoctorConsultationRequest request) {
        draft.setSymptoms(trimToNull(request.getSymptoms()));
        draft.setBloodPressure(trimToNull(request.getBloodPressure()));
        draft.setPulse(trimToNull(request.getPulse()));
        draft.setTemperature(trimToNull(request.getTemperature()));
        draft.setOxygenSaturation(trimToNull(request.getOxygenSaturation()));
        draft.setWeight(trimToNull(request.getWeight()));
        draft.setDiagnosis(trimToNull(request.getDiagnosis()));
        draft.setPrescription(trimToNull(request.getPrescription()));
        draft.setLabOrders(request.getLabOrders() == null ? List.of() : request.getLabOrders().stream()
                .map(this::trimToNull).filter(java.util.Objects::nonNull).distinct().toList());
        draft.setDoctorNotes(trimToNull(request.getDoctorNotes()));
        draft.setFollowUpDate(trimToNull(request.getFollowUpDate()));
        draft.setDraftMedicationOrders(request.getMedicationOrders() == null ? List.of()
                : request.getMedicationOrders().stream().map(order -> {
                    Consultation.DraftMedicationOrder savedOrder = new Consultation.DraftMedicationOrder();
                    savedOrder.setMedicationId(order.getMedicationId());
                    savedOrder.setDose(order.getDose());
                    savedOrder.setRoute(order.getRoute());
                    savedOrder.setFrequency(order.getFrequency());
                    savedOrder.setDuration(order.getDuration());
                    savedOrder.setQuantity(order.getQuantity());
                    savedOrder.setInstructions(order.getInstructions());
                    return savedOrder;
                }).toList());
    }

    private boolean isAssignedToDoctor(Appointment appointment, Doctor doctor) {
        String appointmentDoctorId = appointment.getDoctorId();
        if (StringUtils.hasText(appointmentDoctorId)) {
            return java.util.Objects.equals(doctor.getId(), appointmentDoctorId)
                    || java.util.Objects.equals(doctor.getEmployeeId(), appointmentDoctorId)
                    || java.util.Objects.equals(doctor.getPayrollEmployeeCode(), appointmentDoctorId);
        }
        if (!java.util.Objects.equals(doctor.getDoctorName(), appointment.getDoctor())) return false;
        List<Doctor> sameNameDoctors = doctorRepository.findAllByDoctorName(doctor.getDoctorName());
        return sameNameDoctors.size() == 1 && doctor.getId().equals(sameNameDoctors.get(0).getId());
    }

    private boolean isCompletedConsultation(Consultation consultation) {
        return consultation.getStatus() == null || "COMPLETED".equalsIgnoreCase(consultation.getStatus());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleDoctorPortalError(ResponseStatusException exception) {
        String message = exception.getReason() == null
                ? "Doctor request could not be completed"
                : exception.getReason();
        return ResponseEntity.status(exception.getStatusCode()).body(Map.of("message", message));
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<Map<String, String>> handleConsultationLockConflict(
            OptimisticLockingFailureException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("message", "Consultation was changed or already completed"));
    }

    private Doctor getLinkedDoctor(Principal principal) {
        user account = userService.getUserByEmail(principal.getName());
        if (account == null || !account.isActive()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account is unavailable");
        }
        if (account.getDoctorId() == null || account.getDoctorId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "No doctor profile is linked to this account. Contact your hospital administrator.");
        }
        Doctor doctor = userService.findLinkedPayrollDoctorProfile(account);
        if (doctor == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Doctor access requires a linked Payroll Desk employee. Contact your hospital administrator.");
        }
        return doctor;
    }

    private Patient getUniquePatient(String patientId) {
        List<Patient> patients = patientRepository.findAllByPatientId(patientId);
        if (patients.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient ID not found");
        if (patients.size() != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Patient ID is not unique");
        return patients.get(0);
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private MedicalTestType parseTestType(String value) {
        return java.util.Arrays.stream(MedicalTestType.values())
                .filter(type -> type.name().equalsIgnoreCase(value)
                        || type.getDisplayName().equalsIgnoreCase(value))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Unknown lab or diagnostic order: " + value));
    }

    private int parseAge(String age) {
        if (age == null || age.isBlank()) return 0;
        try {
            return Integer.parseInt(age);
        } catch (NumberFormatException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Patient age is not a valid whole number");
        }
    }
}
