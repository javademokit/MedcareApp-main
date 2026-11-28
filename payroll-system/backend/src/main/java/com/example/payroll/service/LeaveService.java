package com.example.payroll.service;

import com.example.payroll.dto.Dtos.LeaveRequestDto;
import com.example.payroll.dto.Dtos.LeaveRequestForm;
import com.example.payroll.model.Attendance;
import com.example.payroll.model.AttendanceStatus;
import com.example.payroll.model.Employee;
import com.example.payroll.model.LeaveRequest;
import com.example.payroll.model.LeaveStatus;
import com.example.payroll.repo.AttendanceRepository;
import com.example.payroll.repo.EmployeeRepository;
import com.example.payroll.repo.LeaveRequestRepository;
import com.example.payroll.repo.PayrollRunRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class LeaveService {
    private static final Set<String> LEAVE_TYPES =
            Set.of("ANNUAL", "CASUAL", "EMERGENCY", "MATERNITY", "PATERNITY", "SICK");

    private final EmployeeRepository employees;
    private final LeaveRequestRepository leaves;
    private final AttendanceRepository attendance;
    private final PayrollRunRepository payrollRuns;

    public LeaveService(EmployeeRepository employees, LeaveRequestRepository leaves,
                        AttendanceRepository attendance, PayrollRunRepository payrollRuns) {
        this.employees = employees;
        this.leaves = leaves;
        this.attendance = attendance;
        this.payrollRuns = payrollRuns;
    }

    public List<LeaveRequestDto> mine(String email) {
        Employee employee = doctorEmployee(email);
        return leaves.findByEmployeeIdOrderByRequestedAtDesc(employee.getId()).stream()
                .map(LeaveService::toDto).toList();
    }

    public LeaveRequestDto request(String email, LeaveRequestForm form) {
        Employee employee = doctorEmployee(email);
        if (form == null || form.fromDate() == null || form.toDate() == null
                || form.toDate().isBefore(form.fromDate())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid leave date range");
        }
        String type = form.leaveType() == null ? "" : form.leaveType().trim().toUpperCase(Locale.ROOT);
        if (!LEAVE_TYPES.contains(type)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a supported leave type");
        }
        String reason = form.reason() == null ? "" : form.reason().trim();
        if (reason.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A reason is required");
        }
        if (reason.length() > 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The reason cannot exceed 1000 characters");
        }

        ensurePayrollMonthsOpen(form.fromDate(), form.toDate());
        boolean overlaps = leaves.findByEmployeeIdOrderByRequestedAtDesc(employee.getId()).stream()
                .filter(leave -> leave.getStatus() != LeaveStatus.REJECTED)
                .anyMatch(leave -> !form.fromDate().isAfter(leave.getToDate())
                        && !form.toDate().isBefore(leave.getFromDate()));
        if (overlaps) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This request overlaps another pending or approved leave");
        }

        LeaveRequest leave = new LeaveRequest();
        leave.setEmployeeId(employee.getId());
        leave.setEmployeeCode(employee.getCode());
        leave.setEmployeeName(employee.getName());
        leave.setLeaveType(type);
        leave.setFromDate(form.fromDate());
        leave.setToDate(form.toDate());
        leave.setReason(reason);
        leave.setStatus(LeaveStatus.PENDING);
        leave.setRequestedAt(LocalDateTime.now());
        return toDto(leaves.save(leave));
    }

    public List<LeaveRequestDto> forMonth(String month) {
        List<LeaveRequest> requests = leaves.findAllByOrderByRequestedAtDesc();
        if (month == null || month.isBlank()) {
            return requests.stream().map(LeaveService::toDto).toList();
        }
        YearMonth payMonth = parseMonth(month);
        LocalDate monthStart = payMonth.atDay(1);
        LocalDate monthEnd = payMonth.atEndOfMonth();
        return requests.stream()
                .filter(leave -> !leave.getFromDate().isAfter(monthEnd)
                        && !leave.getToDate().isBefore(monthStart))
                .map(LeaveService::toDto).toList();
    }

    public LeaveRequestDto decide(String id, boolean approve, String reviewer) {
        LeaveRequest leave = leaves.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Leave request not found"));
        if (leave.getStatus() != LeaveStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This leave request has already been reviewed");
        }

        if (approve) {
            ensurePayrollMonthsOpen(leave.getFromDate(), leave.getToDate());
            for (LocalDate date = leave.getFromDate(); !date.isAfter(leave.getToDate()); date = date.plusDays(1)) {
                if (isWorkingDay(date)) {
                    Attendance record = attendance.findByEmployeeIdAndWorkDate(leave.getEmployeeId(), date)
                            .orElseGet(Attendance::new);
                    record.setEmployeeId(leave.getEmployeeId());
                    record.setWorkDate(date);
                    record.setStatus(AttendanceStatus.PAID_LEAVE);
                    attendance.save(record);
                }
            }
            leave.setStatus(LeaveStatus.APPROVED);
        } else {
            leave.setStatus(LeaveStatus.REJECTED);
        }
        leave.setReviewedAt(LocalDateTime.now());
        leave.setReviewedBy(reviewer);
        return toDto(leaves.save(leave));
    }

    private Employee doctorEmployee(String email) {
        if (email == null || email.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "A signed-in doctor email is required");
        }
        List<Employee> matching = employees.findAllByWorkEmailIgnoreCase(email.trim());
        if (matching.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No payroll employee is linked to this account");
        }
        if (matching.size() != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This email is linked to multiple payroll employees");
        }
        Employee employee = matching.get(0);
        String role = employee.getRole() == null ? "" : employee.getRole().trim().toLowerCase(Locale.ROOT);
        if (!List.of("doctor", "md / consultant").contains(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "This account is not linked to a doctor payroll employee");
        }
        return employee;
    }

    private void ensurePayrollMonthsOpen(LocalDate from, LocalDate to) {
        for (YearMonth month = YearMonth.from(from); !month.isAfter(YearMonth.from(to)); month = month.plusMonths(1)) {
            if (payrollRuns.findByPayMonth(month.toString()).isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Leave cannot be changed because payroll for " + month + " is already processed");
            }
        }
    }

    private static boolean isWorkingDay(LocalDate date) {
        return date.getDayOfWeek() != DayOfWeek.SATURDAY && date.getDayOfWeek() != DayOfWeek.SUNDAY;
    }

    private static YearMonth parseMonth(String month) {
        try {
            return YearMonth.parse(month);
        } catch (DateTimeParseException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Month must look like 2026-11");
        }
    }

    private static LeaveRequestDto toDto(LeaveRequest leave) {
        return new LeaveRequestDto(leave.getId(), leave.getEmployeeId(), leave.getEmployeeCode(),
                leave.getEmployeeName(), leave.getLeaveType(), leave.getFromDate(), leave.getToDate(),
                leave.getReason(), leave.getStatus(), leave.getRequestedAt(), leave.getReviewedAt(),
                leave.getReviewedBy());
    }
}
