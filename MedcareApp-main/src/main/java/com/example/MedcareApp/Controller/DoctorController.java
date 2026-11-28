package com.example.MedcareApp.Controller;


import com.example.MedcareApp.Entity.Doctor;
import com.example.MedcareApp.Interafce.DoctorRepository;
import com.example.MedcareApp.services.PayrollEmployeeClient;
import com.example.MedcareApp.services.PayrollEmployeeClient.PayrollDoctorEmployee;
import com.example.MedcareApp.services.StaffIdentifierGenerator;
import com.example.MedcareApp.web.PayrollDoctorScheduleUpdateRequest;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/doctors")
public class DoctorController {

    @Autowired
    private DoctorRepository doctorRepository;

    @Autowired
    private PayrollEmployeeClient payrollEmployeeClient;

    @GetMapping
    public List<Doctor> getAllDoctors() {
        return doctorRepository.findAll().stream().map(this::ensureEmployeeId).toList();
    }

    @PutMapping("/payroll-employees/{employeeCode}/schedule")
    public Doctor updatePayrollDoctorSchedule(
            @PathVariable String employeeCode,
            @RequestBody PayrollDoctorScheduleUpdateRequest request,
            HttpServletRequest httpRequest) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Doctor schedule details are required");
        }
        PayrollDoctorEmployee employee = payrollEmployeeClient.requireDoctor(
                employeeCode, httpRequest.getHeader("Cookie"));
        List<Doctor> matches = new ArrayList<>(doctorRepository.findAllByPayrollEmployeeCodeIgnoreCase(employee.code()));
        doctorRepository.findAllByEmployeeIdIgnoreCase(employee.code()).stream()
                .filter(doctor -> matches.stream().noneMatch(match -> Objects.equals(match.getId(), doctor.getId())))
                .forEach(matches::add);
        if (matches.size() > 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The Payroll employee is linked to multiple doctor profiles");
        }
        Doctor doctor = matches.isEmpty() ? new Doctor() : matches.get(0);
        doctor.setPayrollEmployeeCode(employee.code());
        if (!StringUtils.hasText(doctor.getEmployeeId())) {
            doctor.setEmployeeId(StaffIdentifierGenerator.generate("DT"));
        }
        doctor.setDoctorName(employee.name());
        doctor.setDoctorMobileNo(employee.phone());
        doctor.setDoctorSpecialistName(StringUtils.hasText(request.doctorSpecialistName())
                ? request.doctorSpecialistName().trim() : employee.department());
        doctor.setDoctorDestination(StringUtils.hasText(request.doctorDestination())
                ? request.doctorDestination().trim() : employee.department());
        doctor.setDoctorAvailabletime(request.availableTimes() == null
                ? List.of() : List.copyOf(request.availableTimes()));
        doctor.setDoctorslot(doctor.getDoctorAvailabletime().size());
        if (request.consultationFee() != null) {
            if (request.consultationFee() < 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Consultation fee cannot be negative");
            }
            doctor.setDoctorfee(request.consultationFee());
        }
        return doctorRepository.save(doctor);
    }

    @PostMapping
    public Doctor createDoctor(@RequestBody Doctor doctor) {
        if (doctor.getEmployeeId() == null || !doctor.getEmployeeId().startsWith("DT-")) {
            doctor.setEmployeeId(StaffIdentifierGenerator.generate("DT"));
        }
        return doctorRepository.save(doctor);
    }

    private Doctor ensureEmployeeId(Doctor doctor) {
        if (doctor.getEmployeeId() == null || !doctor.getEmployeeId().startsWith("DT-")) {
            doctor.setEmployeeId(StaffIdentifierGenerator.generate("DT"));
            return doctorRepository.save(doctor);
        }
        return doctor;
    }
}
