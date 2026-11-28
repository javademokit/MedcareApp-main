package com.example.MedcareApp.services;

import com.example.MedcareApp.Entity.Appointment;
import com.example.MedcareApp.Entity.AppointmentSlotReservation;
import com.example.MedcareApp.Entity.Doctor;
import com.example.MedcareApp.Entity.Patient;
import com.example.MedcareApp.Interafce.AppointmentRepository;
import com.example.MedcareApp.Interafce.AppointmentSlotReservationRepository;
import com.example.MedcareApp.Interafce.DoctorRepository;
import com.example.MedcareApp.Interafce.PatientRepository;
import com.example.MedcareApp.Entity.billing.AppointmentInvoice;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class AppointmentService {
    private static final DateTimeFormatter TWELVE_HOUR_TIME =
            new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("h:mm a").toFormatter(Locale.ENGLISH);
    private static final DateTimeFormatter TWENTY_FOUR_HOUR_TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final long FOLLOW_UP_WINDOW_HOURS = 48;

    private final AppointmentRepository appointmentRepository;
    private final AppointmentSlotReservationRepository slotReservationRepository;
    private final DoctorRepository doctorRepository;
    private final PatientRepository patientRepository;
    private final AppointmentBillingService billingService;
    private final PatientIdentifierService patientIdentifierService;
    private final AppointmentTokenService appointmentTokenService;

    public Appointment bookAppointment(Appointment appointment) {
        validateBooking(appointment);
        Doctor doctor = StringUtils.hasText(appointment.getDoctorId())
                ? findDoctorById(appointment.getDoctorId())
                : findDoctor(appointment.getDoctor());
        if (doctor.getDoctorAvailabletime() == null || !doctor.getDoctorAvailabletime().contains(appointment.getTime())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Selected time is not available for this doctor");
        }
        boolean slotTaken = appointmentRepository
                .findAllByDoctorAndDateAndTime(doctor.getDoctorName(), appointment.getDate(), appointment.getTime())
                .stream()
                .filter(existing -> isAssignedToDoctor(existing, doctor))
                .anyMatch(existing -> !"cancelled".equalsIgnoreCase(existing.getAppointmentStatus()));
        if (slotTaken) throw new ResponseStatusException(HttpStatus.CONFLICT, "Selected appointment slot is already booked");

        appointment.setDoctorId(doctor.getId());
        appointment.setDoctor(doctor.getDoctorName());
        appointment.setAppointmentNumber(generateAppointmentNumber(appointment.getDate()));
        String reservationId = slotReservationId(doctor.getId(), appointment.getDate(), appointment.getTime());
        try {
            slotReservationRepository.insert(new AppointmentSlotReservation(
                    reservationId, appointment.getId(), java.time.Instant.now()));
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Selected appointment slot is already booked", exception);
        }

        try {
            Patient patient = StringUtils.hasText(appointment.getPatientId())
                    ? findPatient(appointment.getPatientId())
                    : appointment.isRegisterNewPatient()
                            ? createPatient(appointment)
                            : findOrCreatePatient(appointment);
            patientIdentifierService.updateIdentifiers(
                    patient,
                    appointment.getPatientPan(),
                    appointment.getPatientAadhaar(),
                    appointment.getPatientPostalCode());
            appointment.setFee(hasRecentAppointment(patient) ? "0.00"
                    : BigDecimal.valueOf(doctor.getDoctorfee()).setScale(2, RoundingMode.HALF_UP).toPlainString());
            appointment.setPatientId(patient.getPatientId());
            appointment.setPatientName(patient.getPatientName());
            appointment.setGender(patient.getGender());
            appointment.setPatientAge(patient.getPatientAge());
            appointment.setMobileNo(patient.getPatientmobileNo());
            appointment.setPatientEmailId(patient.getPatientEmailId());
            appointment.setPatientAddress(patient.getPatientAddress());
            appointment.setAppointmentStatus("pending");
            appointment.setTokenNumber(appointmentTokenService.nextNumberForDate(appointment.getDate()));
            appointment.setBookingTime(Instant.now());
            patient.setPatientAppointmentdate(appointment.getDate());
            patientRepository.save(patient);
            Appointment saved = appointmentRepository.save(appointment);
            try {
                AppointmentInvoice invoice = billingService.createInvoice(saved);
                attachInvoiceSummary(saved, invoice);
            } catch (RuntimeException exception) {
                try {
                    appointmentRepository.deleteById(saved.getId());
                } catch (RuntimeException cleanupException) {
                    exception.addSuppressed(cleanupException);
                }
                throw exception;
            }
            return saved;
        } catch (RuntimeException exception) {
            try {
                slotReservationRepository.deleteById(reservationId);
            } catch (RuntimeException cleanupException) {
                exception.addSuppressed(cleanupException);
            }
            throw exception;
        }
    }

    private boolean hasRecentAppointment(Patient patient) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime followUpCutoff = now.minusHours(FOLLOW_UP_WINDOW_HOURS);
        return appointmentRepository.findAllByPatientIdOrderByDateDescTimeDesc(patient.getPatientId()).stream()
                .filter(appointment -> !"cancelled".equalsIgnoreCase(appointment.getAppointmentStatus()))
                .map(this::appointmentDateTime)
                .filter(dateTime -> dateTime != null
                        && !dateTime.isBefore(followUpCutoff)
                        && !dateTime.isAfter(now))
                .findAny()
                .isPresent();
    }

    private LocalDateTime appointmentDateTime(Appointment appointment) {
        if (!StringUtils.hasText(appointment.getDate())) return null;
        try {
            LocalDate date = LocalDate.parse(appointment.getDate());
            if (!StringUtils.hasText(appointment.getTime())) return date.atStartOfDay();
            LocalTime time;
            try {
                time = LocalTime.parse(appointment.getTime().trim(), TWELVE_HOUR_TIME);
            } catch (DateTimeParseException exception) {
                time = LocalTime.parse(appointment.getTime().trim(), TWENTY_FOUR_HOUR_TIME);
            }
            return LocalDateTime.of(date, time);
        } catch (DateTimeParseException exception) {
            return null;
        }
    }

    public Appointment bookForPatient(String patientId, Appointment appointment) {
        if (appointment == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Appointment details are required");
        }
        appointment.setPatientId(patientId);
        return bookAppointment(appointment);
    }

    public List<Appointment> getAppointmentsForPatient(String patientId) {
        return attachInvoiceSummaries(appointmentRepository.findAllByPatientIdOrderByDateDescTimeDesc(patientId));
    }

    public List<Appointment> getAllAppointments() {
        return attachInvoiceSummaries(appointmentRepository.findAll());
    }

    public List<String> getAvailableTimes(String doctorId, String date) {
        if (!StringUtils.hasText(doctorId) || !StringUtils.hasText(date)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Doctor and date are required");
        }
        LocalDate appointmentDate;
        try {
            appointmentDate = LocalDate.parse(date);
        } catch (DateTimeParseException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Appointment date must use YYYY-MM-DD");
        }
        if (appointmentDate.isBefore(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Appointment date cannot be in the past");
        }

        Doctor doctor = findDoctorById(doctorId);
        List<String> schedule = doctor.getDoctorAvailabletime();
        if (schedule == null || schedule.isEmpty()) return List.of();

        Set<String> bookedTimes = new java.util.HashSet<>();
        appointmentRepository.findAllByDoctorIdAndDateOrderByTimeAsc(doctor.getId(), date).stream()
                .filter(appointment -> !"cancelled".equalsIgnoreCase(appointment.getAppointmentStatus()))
                .map(Appointment::getTime)
                .filter(StringUtils::hasText)
                .forEach(bookedTimes::add);
        List<Doctor> sameNameDoctors = doctorRepository.findAllByDoctorName(doctor.getDoctorName());
        if (sameNameDoctors.size() == 1) {
            appointmentRepository.findAllByDoctorAndDateOrderByTimeAsc(doctor.getDoctorName(), date).stream()
                    .filter(appointment -> isAssignedToDoctor(appointment, doctor))
                    .filter(appointment -> !"cancelled".equalsIgnoreCase(appointment.getAppointmentStatus()))
                    .map(Appointment::getTime)
                    .filter(StringUtils::hasText)
                    .forEach(bookedTimes::add);
        }

        return schedule.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .filter(time -> !bookedTimes.contains(time))
                .filter(time -> !slotReservationRepository.existsById(slotReservationId(doctor.getId(), date, time)))
                .distinct()
                .toList();
    }

    private boolean isAssignedToDoctor(Appointment appointment, Doctor doctor) {
        String appointmentDoctorId = appointment.getDoctorId();
        if (StringUtils.hasText(appointmentDoctorId)) {
            return java.util.Objects.equals(doctor.getId(), appointmentDoctorId)
                    || java.util.Objects.equals(doctor.getEmployeeId(), appointmentDoctorId)
                    || java.util.Objects.equals(doctor.getPayrollEmployeeCode(), appointmentDoctorId);
        }
        return java.util.Objects.equals(doctor.getDoctorName(), appointment.getDoctor());
    }

    public Appointment updateStatus(String id, String status) {
        if (!StringUtils.hasText(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Appointment status is required");
        }
        String normalizedStatus = status.trim().toLowerCase(Locale.ROOT);
        if (!Set.of("pending", "confirmed", "cancelled", "completed").contains(normalizedStatus)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Appointment status is invalid");
        }
        Appointment appointment = appointmentRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Appointment not found"));
        if ("confirmed".equals(normalizedStatus)) {
            AppointmentInvoice invoice = billingService.getInvoiceForAppointment(id);
            if (invoice != null && (!Set.of("PAID", "NO_CHARGE").contains(invoice.getStatus())
                    || invoice.getBalanceDue().signum() > 0)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Collect and record the appointment payment before confirming");
            }
        }
        appointment.setAppointmentStatus(normalizedStatus);
        Appointment updated = appointmentRepository.save(appointment);
        if ("cancelled".equals(normalizedStatus)) {
            slotReservationRepository.deleteById(
                    slotReservationId(
                            StringUtils.hasText(appointment.getDoctorId())
                                    ? appointment.getDoctorId()
                                    : appointment.getDoctor(),
                            appointment.getDate(),
                            appointment.getTime()));
            billingService.cancelInvoice(updated.getId());
        }
        return updated;
    }

    private List<Appointment> attachInvoiceSummaries(List<Appointment> appointments) {
        if (appointments.isEmpty()) return appointments;
        Map<String, AppointmentInvoice> invoices = billingService.getInvoicesForAppointments(
                        appointments.stream().map(Appointment::getId).toList())
                .stream()
                .collect(Collectors.toMap(AppointmentInvoice::getAppointmentId, Function.identity()));
        return appointments.stream()
                .map(appointment -> attachInvoiceSummary(appointment, invoices.get(appointment.getId())))
                .toList();
    }

    private Appointment attachInvoiceSummary(Appointment appointment, AppointmentInvoice invoice) {
        if (invoice != null) {
            appointment.setInvoiceId(invoice.getId());
            appointment.setInvoiceNumber(invoice.getInvoiceNumber());
            appointment.setBillingStatus(invoice.getStatus());
            appointment.setBalanceDue(invoice.getBalanceDue().toPlainString());
        }
        return appointment;
    }

    static String slotReservationId(String doctor, String date, String time) {
        String normalized = String.join("|",
                doctor.trim().toLowerCase(Locale.ROOT),
                date.trim(),
                time.trim().toLowerCase(Locale.ROOT));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalized.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private Patient findOrCreatePatient(Appointment appointment) {
        String mobileNo = appointment.getMobileNo().trim();
        String normalizedMobile = normalizeMobile(mobileNo);
        List<Patient> matches = patientRepository.findAll().stream()
                .filter(patient -> normalizeMobile(patient.getPatientmobileNo()).equals(normalizedMobile))
                .toList();
        if (matches.size() > 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "More than one patient record uses this mobile number. Select the correct existing Patient ID.");
        }
        if (matches.size() == 1) return matches.get(0);

        return createPatient(appointment);
    }

    private Patient createPatient(Appointment appointment) {
        String mobileNo = appointment.getMobileNo().trim();
        Patient patient = new Patient();
        patient.setPatientId(PatientIdentifierGenerator.generate(
                patientId -> !patientRepository.findAllByPatientId(patientId).isEmpty()));
        patient.setPatientName(appointment.getPatientName().trim());
        patient.setPatientAge(appointment.getPatientAge().trim());
        patient.setDateOfBirth(appointment.getPatientDateOfBirth());
        patient.setGender(appointment.getGender().trim());
        patient.setPatientEmailId(appointment.getPatientEmailId() == null ? null : appointment.getPatientEmailId().trim());
        patient.setPatientmobileNo(mobileNo);
        patient.setPatientAddress(appointment.getPatientAddress() == null ? null : appointment.getPatientAddress().trim());
        patient.setPatientAppointmentdate(appointment.getDate());
        return patient;
    }

    private String normalizeMobile(String mobileNo) {
        return mobileNo == null ? "" : mobileNo.replaceAll("\\D", "");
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

    private Doctor findDoctorById(String doctorId) {
        return doctorRepository.findById(doctorId.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Selected doctor was not found"));
    }

    private Doctor findDoctor(String doctorName) {
        List<Doctor> matches = doctorRepository.findAllByDoctorName(doctorName);
        if (matches.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Selected doctor was not found");
        if (matches.size() != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Doctor name is not unique");
        return matches.get(0);
    }

    private String generateAppointmentNumber(String appointmentDate) {
        String datePrefix = LocalDate.parse(appointmentDate).format(DateTimeFormatter.BASIC_ISO_DATE);
        for (int attempt = 0; attempt < 1000; attempt++) {
            String number = datePrefix + "-"
                    + java.util.concurrent.ThreadLocalRandom.current().nextInt(100_000, 1_000_000);
            if (!appointmentRepository.existsByAppointmentNumber(number)) return number;
        }
        throw new IllegalStateException("Could not generate a unique appointment number");
    }

    private void validateBooking(Appointment appointment) {
        if (appointment == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Appointment details are required");
        }
        if (!StringUtils.hasText(appointment.getDoctorId()) && !StringUtils.hasText(appointment.getDoctor())
                || !StringUtils.hasText(appointment.getDate())
                || !StringUtils.hasText(appointment.getTime())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Doctor, date, and time are required");
        }
        if (!StringUtils.hasText(appointment.getPatientName())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Patient name is required");
        }
        try {
            LocalDate appointmentDate = LocalDate.parse(appointment.getDate());
            if (appointmentDate.isBefore(LocalDate.now())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Appointment date cannot be in the past");
            }
        } catch (DateTimeParseException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Appointment date must use YYYY-MM-DD");
        }
        if (!StringUtils.hasText(appointment.getPatientId())
                && (!StringUtils.hasText(appointment.getPatientAge())
                || !StringUtils.hasText(appointment.getGender())
                || !StringUtils.hasText(appointment.getMobileNo()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Patient name, age, gender, and mobile number are required for a new patient");
        }
        if (!StringUtils.hasText(appointment.getPatientId())) {
            if (!Set.of("male", "female", "other").contains(appointment.getGender().trim().toLowerCase(Locale.ROOT))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a valid patient gender");
            }
            try {
                int age = Integer.parseInt(appointment.getPatientAge());
                if (age < 0 || age > 120) throw new NumberFormatException();
            } catch (NumberFormatException exception) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Patient age must be a whole number from 0 to 120");
            }
        }
    }
}
