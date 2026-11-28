package com.example.payroll.service;

import com.example.payroll.dto.Dtos.ShiftAttendanceDto;
import com.example.payroll.dto.Dtos.ShiftAttendanceForm;
import com.example.payroll.model.Employee;
import com.example.payroll.model.ShiftAttendance;
import com.example.payroll.repo.EmployeeRepository;
import com.example.payroll.repo.ShiftAttendanceRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;

@Service
public class ShiftAttendanceService {
    private final EmployeeRepository employees;
    private final ShiftAttendanceRepository shifts;

    public ShiftAttendanceService(EmployeeRepository employees, ShiftAttendanceRepository shifts) {
        this.employees = employees;
        this.shifts = shifts;
    }

    public List<ShiftAttendanceDto> month(String month) {
        YearMonth selectedMonth;
        try {
            selectedMonth = YearMonth.parse(month);
        } catch (DateTimeParseException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Month must look like 2026-11");
        }
        return shifts.findByWorkDateBetweenOrderByWorkDateAscScheduledStartAsc(
                        selectedMonth.atDay(1), selectedMonth.atEndOfMonth())
                .stream().map(this::toDto).toList();
    }

    public List<ShiftAttendanceDto> mine(String employeeCode) {
        return shifts.findByEmployeeCodeOrderByWorkDateAscScheduledStartAsc(employeeCode)
                .stream().map(this::toDto).toList();
    }

    public ShiftAttendanceDto create(ShiftAttendanceForm form) {
        if (form == null || !StringUtils.hasText(form.employeeCode())
                || form.workDate() == null || form.scheduledStart() == null || form.scheduledEnd() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Employee and complete shift times are required");
        }
        Employee employee = employees.findByCodeIgnoreCase(form.employeeCode().trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Payroll employee was not found"));
        validateTimes(form.scheduledStart(), form.scheduledEnd());
        boolean overlaps = shifts.findByEmployeeCodeAndWorkDate(employee.getCode(), form.workDate()).stream()
                .filter(existing -> !"CANCELLED".equalsIgnoreCase(existing.getStatus()))
                .anyMatch(existing -> form.scheduledStart().isBefore(existing.getScheduledEnd())
                        && form.scheduledEnd().isAfter(existing.getScheduledStart()));
        if (overlaps) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This employee already has an overlapping shift");
        }

        ShiftAttendance shift = new ShiftAttendance();
        shift.setEmployeeCode(employee.getCode());
        shift.setEmployeeName(employee.getName());
        shift.setEmployeeRole(employee.getRole());
        shift.setDepartment(employee.getDepartment());
        shift.setWorkDate(form.workDate());
        shift.setScheduledStart(form.scheduledStart());
        shift.setScheduledEnd(form.scheduledEnd());
        shift.setNotes(form.notes());
        return toDto(shifts.save(shift));
    }

    public ShiftAttendanceDto cancel(String id) {
        ShiftAttendance shift = findShift(id);
        if (!"SCHEDULED".equalsIgnoreCase(shift.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only scheduled shifts can be cancelled");
        }
        shift.setStatus("CANCELLED");
        return toDto(shifts.save(shift));
    }

    public ShiftAttendanceDto updateAttendance(String id, String employeeCode, boolean checkIn) {
        ShiftAttendance shift = findShift(id);
        if (!shift.getEmployeeCode().equalsIgnoreCase(employeeCode)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "This shift is not assigned to your Payroll employee account");
        }
        updateAttendance(shift, checkIn);
        return toDto(shifts.save(shift));
    }

    public ShiftAttendanceDto updateAttendanceAsHr(String id, boolean checkIn) {
        ShiftAttendance shift = findShift(id);
        updateAttendance(shift, checkIn);
        return toDto(shifts.save(shift));
    }

    private void updateAttendance(ShiftAttendance shift, boolean checkIn) {
        if (!LocalDate.now().equals(shift.getWorkDate())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Attendance can only be recorded on the scheduled shift date");
        }
        if (checkIn) {
            if (!"SCHEDULED".equalsIgnoreCase(shift.getStatus())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Only a scheduled shift can be checked in");
            }
            shift.setStatus("ON_DUTY");
            shift.setCheckInAt(java.time.Instant.now());
        } else {
            if (!"ON_DUTY".equalsIgnoreCase(shift.getStatus()) || shift.getCheckInAt() == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Employee must be checked in before checking out");
            }
            shift.setStatus("COMPLETED");
            shift.setCheckOutAt(java.time.Instant.now());
        }
    }

    private ShiftAttendance findShift(String id) {
        return shifts.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Shift not found"));
    }

    private ShiftAttendanceDto toDto(ShiftAttendance shift) {
        Long workedMinutes = shift.getCheckInAt() != null && shift.getCheckOutAt() != null
                ? Duration.between(shift.getCheckInAt(), shift.getCheckOutAt()).toMinutes()
                : null;
        return new ShiftAttendanceDto(shift.getId(), shift.getEmployeeCode(), shift.getEmployeeName(),
                shift.getEmployeeRole(),
                shift.getDepartment(), shift.getWorkDate(), shift.getStatus(), shift.getScheduledStart(),
                shift.getScheduledEnd(), shift.getCheckInAt(), shift.getCheckOutAt(), workedMinutes);
    }

    private void validateTimes(java.time.LocalTime start, java.time.LocalTime end) {
        if (!start.isBefore(end)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Shift end time must be after shift start time");
        }
    }
}
