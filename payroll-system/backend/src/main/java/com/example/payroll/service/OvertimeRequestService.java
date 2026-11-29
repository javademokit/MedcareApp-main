package com.example.payroll.service;

import com.example.payroll.dto.Dtos.OvertimeApprovalForm;
import com.example.payroll.dto.Dtos.EmployeeBankDetailsDto;
import com.example.payroll.dto.Dtos.OvertimePaymentForm;
import com.example.payroll.dto.Dtos.OvertimeRequestDto;
import com.example.payroll.dto.Dtos.OvertimeRequestForm;
import com.example.payroll.model.Employee;
import com.example.payroll.model.OvertimeAllowanceSetting;
import com.example.payroll.model.OvertimeRequest;
import com.example.payroll.model.OvertimeStatus;
import com.example.payroll.repo.EmployeeRepository;
import com.example.payroll.repo.OvertimeAllowanceSettingRepository;
import com.example.payroll.repo.OvertimeRequestRepository;
import com.example.payroll.repo.PayrollRunRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OvertimeRequestService {
    private static final BigDecimal MAX_HOURS = new BigDecimal("24");
    private static final BigDecimal QUARTER_HOUR = new BigDecimal("0.25");

    private final EmployeeRepository employees;
    private final OvertimeAllowanceSettingRepository allowanceSettings;
    private final OvertimeRequestRepository requests;
    private final PayrollRunRepository payrollRuns;

    public OvertimeRequestService(EmployeeRepository employees, OvertimeAllowanceSettingRepository allowanceSettings,
                                  OvertimeRequestRepository requests, PayrollRunRepository payrollRuns) {
        this.employees = employees;
        this.allowanceSettings = allowanceSettings;
        this.requests = requests;
        this.payrollRuns = payrollRuns;
    }

    public List<OvertimeRequestDto> mine(String employeeCode) {
        Employee employee = employee(employeeCode);
        return requests.findByEmployeeIdOrderByRequestedAtDesc(employee.getId()).stream()
                .map(request -> toDto(request, employee))
                .toList();
    }

    public OvertimeRequestDto request(String employeeCode, OvertimeRequestForm form) {
        if (form == null || form.overtimeDate() == null || form.hours() == null) {
            throw badRequest("An overtime date and number of hours are required");
        }
        LocalDate today = LocalDate.now();
        if (form.overtimeDate().isAfter(today)) {
            throw badRequest("Overtime must be requested for a date that has already occurred");
        }
        if (form.hours().signum() <= 0 || form.hours().compareTo(MAX_HOURS) > 0
                || form.hours().remainder(QUARTER_HOUR).compareTo(BigDecimal.ZERO) != 0) {
            throw badRequest("Hours must be between 0.25 and 24 in quarter-hour increments");
        }
        String reason = form.reason() == null ? "" : form.reason().trim();
        if (reason.isBlank() || reason.length() > 500) {
            throw badRequest("A reason of up to 500 characters is required");
        }

        Employee employee = employee(employeeCode);
        if (!EmployeeService.hasValidBankDetails(
                employee.getBank(), employee.getBankAccountNumber(), employee.getIfscCode())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Add your bank name, account number, and IFSC code before requesting overtime");
        }
        OvertimeAllowanceSetting allowance = employee.getRole() == null ? null
                : allowanceSettings.findByEmployeeRoleIgnoreCase(employee.getRole().trim()).orElse(null);
        if (allowance == null || allowance.getDailyAllowance() == null
                || allowance.getDailyAllowance().signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Overtime per-diem is not configured for your Payroll role");
        }
        if (requests.existsByEmployeeIdAndOvertimeDateAndStatusIn(employee.getId(), form.overtimeDate(),
                List.of(OvertimeStatus.PENDING, OvertimeStatus.APPROVED, OvertimeStatus.PAID,
                        OvertimeStatus.INCLUDED_IN_PAYROLL))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "An overtime request already exists for this date");
        }
        OvertimeRequest request = new OvertimeRequest();
        request.setEmployeeId(employee.getId());
        request.setEmployeeCode(employee.getCode());
        request.setEmployeeName(employee.getName());
        request.setEmployeeRole(employee.getRole());
        request.setBank(employee.getBank());
        request.setBankAccountNumber(employee.getBankAccountNumber());
        request.setIfscCode(employee.getIfscCode());
        request.setOvertimeDate(form.overtimeDate());
        request.setHours(form.hours().stripTrailingZeros());
        request.setReason(reason);
        request.setDailyAllowance(allowance.getDailyAllowance());
        request.setStatus(OvertimeStatus.PENDING);
        request.setRequestedAt(LocalDateTime.now());
        return toDto(requests.save(request), employee);
    }

    public List<OvertimeRequestDto> all() {
        List<OvertimeRequest> allRequests = requests.findAllByOrderByRequestedAtDesc();
        Map<Long, Employee> employeeById = employees.findAllById(allRequests.stream()
                        .map(OvertimeRequest::getEmployeeId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList())
                .stream()
                .collect(Collectors.toMap(Employee::getId, Function.identity()));
        return allRequests.stream()
                .map(request -> toDto(request, employeeById.get(request.getEmployeeId())))
                .toList();
    }

    public EmployeeBankDetailsDto payoutDetails(String id) {
        OvertimeRequest request = requests.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Overtime request was not found"));
        return payoutDetails(request, employeeOrNull(request.getEmployeeId()));
    }

    public OvertimeRequestDto approve(String id, OvertimeApprovalForm form, String reviewer) {
        if (form == null) throw badRequest("An overtime approval decision is required");
        OvertimeRequest request = pending(id);
        if (request.getDailyAllowance() == null || request.getDailyAllowance().signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This request has no configured role-based per-diem allowance");
        }
        Employee employee = employeeOrNull(request.getEmployeeId());
        EmployeeBankDetailsDto bankDetails = payoutDetails(request, employee);
        if (!form.includeInPayroll() && !bankDetails.configured()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The employee must add valid bank details before separate payment can be approved");
        }
        if (bankDetails.configured()) {
            request.setBank(bankDetails.bank());
            request.setBankAccountNumber(bankDetails.bankAccountNumber());
            request.setIfscCode(bankDetails.ifscCode());
        }
        String payrollMonth = YearMonth.from(request.getOvertimeDate()).toString();
        if (form.includeInPayroll() && payrollRuns.findByPayMonth(payrollMonth).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Overtime cannot be added to a payroll month that has already been processed");
        }
        request.setApprovedAmount(request.getDailyAllowance().setScale(2, RoundingMode.HALF_UP));
        request.setIncludeInPayroll(form.includeInPayroll());
        request.setPayrollMonth(form.includeInPayroll() ? payrollMonth : null);
        request.setStatus(OvertimeStatus.APPROVED);
        request.setReviewedAt(LocalDateTime.now());
        request.setReviewedBy(reviewer);
        return toDto(requests.save(request), employee);
    }

    public OvertimeRequestDto reject(String id, String reviewer) {
        OvertimeRequest request = pending(id);
        request.setStatus(OvertimeStatus.REJECTED);
        request.setIncludeInPayroll(false);
        request.setReviewedAt(LocalDateTime.now());
        request.setReviewedBy(reviewer);
        return toDto(requests.save(request), employeeOrNull(request.getEmployeeId()));
    }

    public OvertimeRequestDto markPaid(String id, OvertimePaymentForm form, String payer) {
        if (form == null || form.paymentDate() == null) {
            throw badRequest("A payment date is required");
        }
        if (form.paymentDate().isAfter(LocalDate.now())) {
            throw badRequest("Payment date cannot be in the future");
        }
        String paymentReference = form.paymentReference() == null ? "" : form.paymentReference().trim();
        if (paymentReference.length() > 100) {
            throw badRequest("Payment reference must be 100 characters or fewer");
        }

        OvertimeRequest request = requests.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Overtime request was not found"));
        if (request.getStatus() != OvertimeStatus.APPROVED || request.isIncludeInPayroll()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Only approved overtime set for separate payment can be marked paid");
        }
        if (!EmployeeService.hasValidBankDetails(
                request.getBank(), request.getBankAccountNumber(), request.getIfscCode())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Valid bank details are required before recording this separate payment");
        }
        request.setStatus(OvertimeStatus.PAID);
        request.setPaymentDate(form.paymentDate());
        request.setPaymentReference(paymentReference.isBlank() ? null : paymentReference);
        request.setPaidAt(LocalDateTime.now());
        request.setPaidBy(payer);
        return toDto(requests.save(request), employeeOrNull(request.getEmployeeId()));
    }

    private Employee employee(String employeeCode) {
        return employees.findByCodeIgnoreCase(employeeCode)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No Payroll employee is linked to this account"));
    }

    private Employee employeeOrNull(Long employeeId) {
        return employeeId == null ? null : employees.findById(employeeId).orElse(null);
    }

    private OvertimeRequest pending(String id) {
        OvertimeRequest request = requests.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Overtime request was not found"));
        if (request.getStatus() != OvertimeStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only pending overtime requests can be reviewed");
        }
        return request;
    }

    private OvertimeRequestDto toDto(OvertimeRequest request, Employee employee) {
        String month = YearMonth.from(request.getOvertimeDate()).toString();
        OvertimeStatus status = request.getStatus();
        if (status == OvertimeStatus.APPROVED && request.isIncludeInPayroll()
                && payrollRuns.findByPayMonth(month).isPresent()) {
            status = OvertimeStatus.INCLUDED_IN_PAYROLL;
        }
        return new OvertimeRequestDto(request.getId(), request.getEmployeeId(), request.getEmployeeCode(),
                request.getEmployeeName(), request.getEmployeeRole(), request.getOvertimeDate(), request.getHours(),
                request.getReason(), month, request.getDailyAllowance(), request.getApprovedAmount(), status,
                request.isIncludeInPayroll(), request.getRequestedAt(),
                request.getReviewedAt(), request.getReviewedBy(), request.getPaymentDate(),
                request.getPaymentReference(), request.getPaidAt(), request.getPaidBy(),
                payoutDetails(request, employee).configured());
    }

    private EmployeeBankDetailsDto payoutDetails(OvertimeRequest request, Employee employee) {
        if (EmployeeService.hasValidBankDetails(
                request.getBank(), request.getBankAccountNumber(), request.getIfscCode())) {
            return new EmployeeBankDetailsDto(request.getBank(), request.getBankAccountNumber(),
                    request.getIfscCode(), true);
        }
        if (employee != null && EmployeeService.hasValidBankDetails(
                employee.getBank(), employee.getBankAccountNumber(),
                employee.getIfscCode())) {
            return new EmployeeBankDetailsDto(employee.getBank(), employee.getBankAccountNumber(),
                    employee.getIfscCode(), true);
        }
        return new EmployeeBankDetailsDto(null, null, null, false);
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
