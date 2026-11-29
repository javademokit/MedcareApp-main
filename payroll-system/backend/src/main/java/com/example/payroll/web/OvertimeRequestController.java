package com.example.payroll.web;

import com.example.payroll.dto.Dtos.OvertimeApprovalForm;
import com.example.payroll.dto.Dtos.EmployeeBankDetailsDto;
import com.example.payroll.dto.Dtos.EmployeeBankDetailsForm;
import com.example.payroll.dto.Dtos.OvertimePaymentForm;
import com.example.payroll.dto.Dtos.OvertimeRequestDto;
import com.example.payroll.dto.Dtos.OvertimeRequestForm;
import com.example.payroll.security.PayrollSessionAccessService;
import com.example.payroll.service.EmployeeService;
import com.example.payroll.service.OvertimeRequestService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

import java.util.List;

@RestController
@RequestMapping("/api/overtime-requests")
public class OvertimeRequestController {
    private final OvertimeRequestService overtime;
    private final PayrollSessionAccessService sessionAccess;
    private final EmployeeService employees;

    public OvertimeRequestController(OvertimeRequestService overtime, PayrollSessionAccessService sessionAccess,
                                    EmployeeService employees) {
        this.overtime = overtime;
        this.sessionAccess = sessionAccess;
        this.employees = employees;
    }

    @GetMapping("/bank-details")
    public ResponseEntity<EmployeeBankDetailsDto> bankDetails(HttpServletRequest request) {
        String employeeCode = sessionAccess.requireOvertimeEmployeeCode(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(employees.bankDetails(employeeCode));
    }

    @PutMapping("/bank-details")
    public ResponseEntity<EmployeeBankDetailsDto> updateBankDetails(
            @RequestBody EmployeeBankDetailsForm form, HttpServletRequest request) {
        sessionAccess.requireCsrfToken(request);
        String employeeCode = sessionAccess.requireOvertimeEmployeeCode(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(employees.updateBankDetails(employeeCode, form));
    }

    @GetMapping("/mine")
    public List<OvertimeRequestDto> mine(HttpServletRequest request) {
        return overtime.mine(sessionAccess.requireOvertimeEmployeeCode(request));
    }

    @PostMapping
    public OvertimeRequestDto submit(@RequestBody OvertimeRequestForm form, HttpServletRequest request) {
        sessionAccess.requireCsrfToken(request);
        return overtime.request(sessionAccess.requireOvertimeEmployeeCode(request), form);
    }

    @GetMapping
    public List<OvertimeRequestDto> all(HttpServletRequest request) {
        sessionAccess.requireOvertimeReviewAccess(request);
        return overtime.all();
    }

    @GetMapping("/{id}/payout-details")
    public ResponseEntity<EmployeeBankDetailsDto> payoutDetails(@PathVariable String id, HttpServletRequest request) {
        sessionAccess.requireOvertimeReviewAccess(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(overtime.payoutDetails(id));
    }

    @PutMapping("/{id}/approve")
    public OvertimeRequestDto approve(@PathVariable String id, @RequestBody OvertimeApprovalForm form,
                                      HttpServletRequest request) {
        sessionAccess.requireCsrfToken(request);
        return overtime.approve(id, form, sessionAccess.requireOvertimeReviewerEmail(request));
    }

    @PutMapping("/{id}/reject")
    public OvertimeRequestDto reject(@PathVariable String id, HttpServletRequest request) {
        sessionAccess.requireCsrfToken(request);
        return overtime.reject(id, sessionAccess.requireOvertimeReviewerEmail(request));
    }

    @PutMapping("/{id}/pay")
    public OvertimeRequestDto markPaid(@PathVariable String id, @RequestBody OvertimePaymentForm form,
                                       HttpServletRequest request) {
        sessionAccess.requireCsrfToken(request);
        return overtime.markPaid(id, form, sessionAccess.requireOvertimeReviewerEmail(request));
    }
}
