package com.example.payroll.service;

import com.example.payroll.dto.Dtos.OvertimeApprovalForm;
import com.example.payroll.dto.Dtos.OvertimePaymentForm;
import com.example.payroll.dto.Dtos.OvertimeRequestDto;
import com.example.payroll.dto.Dtos.OvertimeRequestForm;
import com.example.payroll.model.Employee;
import com.example.payroll.model.OvertimeAllowanceSetting;
import com.example.payroll.model.OvertimeRequest;
import com.example.payroll.model.OvertimeStatus;
import com.example.payroll.model.PayrollRun;
import com.example.payroll.repo.EmployeeRepository;
import com.example.payroll.repo.OvertimeAllowanceSettingRepository;
import com.example.payroll.repo.OvertimeRequestRepository;
import com.example.payroll.repo.PayrollRunRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OvertimeRequestServiceTest {
    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final OvertimeAllowanceSettingRepository allowanceSettings = mock(OvertimeAllowanceSettingRepository.class);
    private final OvertimeRequestRepository requests = mock(OvertimeRequestRepository.class);
    private final PayrollRunRepository payrollRuns = mock(PayrollRunRepository.class);
    private final OvertimeRequestService service =
            new OvertimeRequestService(employees, allowanceSettings, requests, payrollRuns);
    private final Employee employee = new Employee();

    @BeforeEach
    void setUp() {
        employee.setId(42L);
        employee.setCode("DT-000042");
        employee.setName("Dr. Example");
        employee.setRole("Doctor");
        employee.setBank("Example Bank");
        employee.setBankAccountNumber("123456789012");
        employee.setIfscCode("HDFC0001234");
        when(employees.findByCodeIgnoreCase("DT-000042")).thenReturn(Optional.of(employee));
        OvertimeAllowanceSetting allowance = new OvertimeAllowanceSetting();
        allowance.setEmployeeRole("Doctor");
        allowance.setDailyAllowance(new BigDecimal("1250.75"));
        when(allowanceSettings.findByEmployeeRoleIgnoreCase("Doctor")).thenReturn(Optional.of(allowance));
        when(requests.save(any(OvertimeRequest.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void submitsARequestLinkedToTheSignedInPayrollEmployee() {
        LocalDate overtimeDate = LocalDate.now().minusDays(1);

        OvertimeRequestDto result = service.request("DT-000042",
                new OvertimeRequestForm(overtimeDate, new BigDecimal("2.50"), "Emergency coverage"));

        assertEquals(42L, result.employeeId());
        assertEquals("DT-000042", result.employeeCode());
        assertEquals(OvertimeStatus.PENDING, result.status());
        assertEquals(new BigDecimal("2.5"), result.hours());
        assertEquals(new BigDecimal("1250.75"), result.dailyAllowance());
        assertFalse(result.includeInPayroll());
        assertTrue(result.payoutDetailsConfigured());
        ArgumentCaptor<OvertimeRequest> savedRequest = ArgumentCaptor.forClass(OvertimeRequest.class);
        verify(requests).save(savedRequest.capture());
        assertEquals("Example Bank", savedRequest.getValue().getBank());
        assertEquals("123456789012", savedRequest.getValue().getBankAccountNumber());
        assertEquals("HDFC0001234", savedRequest.getValue().getIfscCode());
    }

    @Test
    void requiresBankDetailsBeforeSubmittingAnOvertimeRequest() {
        employee.setBank(null);
        employee.setBankAccountNumber(null);
        employee.setIfscCode(null);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.request("DT-000042", new OvertimeRequestForm(
                        LocalDate.now(), new BigDecimal("2"), "Emergency coverage")));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(requests, never()).save(any(OvertimeRequest.class));
    }

    @Test
    void requiresQuarterHourIncrementsAndACompletedWorkDate() {
        ResponseStatusException invalidHours = assertThrows(ResponseStatusException.class,
                () -> service.request("DT-000042", new OvertimeRequestForm(
                        LocalDate.now(), new BigDecimal("1.1"), "Emergency coverage")));
        ResponseStatusException futureDate = assertThrows(ResponseStatusException.class,
                () -> service.request("DT-000042", new OvertimeRequestForm(
                        LocalDate.now().plusDays(1), new BigDecimal("1"), "Emergency coverage")));

        assertEquals(HttpStatus.BAD_REQUEST, invalidHours.getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, futureDate.getStatusCode());
    }

    @Test
    void doesNotAcceptRequestsUntilHrConfiguresTheEmployeeRoleRate() {
        when(allowanceSettings.findByEmployeeRoleIgnoreCase("Doctor")).thenReturn(Optional.empty());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.request("DT-000042", new OvertimeRequestForm(
                        LocalDate.now(), new BigDecimal("2"), "Emergency coverage")));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(requests, never()).save(any(OvertimeRequest.class));
    }

    @Test
    void approvesForSeparatePaymentByDefaultAndRecordsThePayoutOnlyOnce() {
        OvertimeRequest pending = request(OvertimeStatus.PENDING, false);
        when(requests.findById("ot-1")).thenReturn(Optional.of(pending));
        when(payrollRuns.findByPayMonth(YearMonth.from(pending.getOvertimeDate()).toString()))
                .thenReturn(Optional.empty());

        OvertimeRequestDto approved = service.approve("ot-1",
                new OvertimeApprovalForm(false), "payroll@example.test");
        OvertimeRequestDto paid = service.markPaid("ot-1",
                new OvertimePaymentForm(LocalDate.now(), "TRANSFER-123"), "payroll@example.test");

        assertEquals(OvertimeStatus.APPROVED, approved.status());
        assertEquals(new BigDecimal("1250.75"), approved.approvedAmount());
        assertFalse(approved.includeInPayroll());
        assertEquals(OvertimeStatus.PAID, paid.status());
        assertEquals("TRANSFER-123", paid.paymentReference());
        assertEquals("payroll@example.test", paid.paidBy());
    }

    @Test
    void requiresBankDetailsBeforeSeparateApproval() {
        employee.setBank(null);
        employee.setBankAccountNumber(null);
        employee.setIfscCode(null);
        OvertimeRequest pending = request(OvertimeStatus.PENDING, false);
        pending.setBank(null);
        pending.setBankAccountNumber(null);
        pending.setIfscCode(null);
        when(requests.findById("ot-1")).thenReturn(Optional.of(pending));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.approve("ot-1",
                new OvertimeApprovalForm(false), "payroll@example.test"));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(requests, never()).save(any(OvertimeRequest.class));
    }

    @Test
    void returnsTheBankDetailsSnapshotForAnAuthorizedPayoutLookup() {
        OvertimeRequest pending = request(OvertimeStatus.PENDING, false);
        when(requests.findById("ot-1")).thenReturn(Optional.of(pending));

        var result = service.payoutDetails("ot-1");

        assertTrue(result.configured());
        assertEquals("Example Bank", result.bank());
        assertEquals("123456789012", result.bankAccountNumber());
        assertEquals("HDFC0001234", result.ifscCode());
    }

    @Test
    void preventsSalaryInclusionAfterPayrollHasBeenProcessed() {
        OvertimeRequest pending = request(OvertimeStatus.PENDING, false);
        when(requests.findById("ot-1")).thenReturn(Optional.of(pending));
        when(payrollRuns.findByPayMonth("2026-10")).thenReturn(Optional.of(new PayrollRun()));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.approve("ot-1",
                new OvertimeApprovalForm(true), "hr@example.test"));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(requests, never()).save(any(OvertimeRequest.class));
    }

    @Test
    void blocksSeparatePayoutForSalaryIncludedOvertime() {
        OvertimeRequest included = request(OvertimeStatus.INCLUDED_IN_PAYROLL, true);
        when(requests.findById("ot-1")).thenReturn(Optional.of(included));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.markPaid("ot-1",
                new OvertimePaymentForm(LocalDate.now(), "TRANSFER-123"), "payroll@example.test"));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(requests, never()).save(any(OvertimeRequest.class));
        assertTrue(included.isIncludeInPayroll());
    }

    private OvertimeRequest request(OvertimeStatus status, boolean includeInPayroll) {
        OvertimeRequest request = new OvertimeRequest();
        request.setId("ot-1");
        request.setEmployeeId(employee.getId());
        request.setEmployeeCode(employee.getCode());
        request.setEmployeeName(employee.getName());
        request.setEmployeeRole(employee.getRole());
        request.setBank(employee.getBank());
        request.setBankAccountNumber(employee.getBankAccountNumber());
        request.setIfscCode(employee.getIfscCode());
        request.setOvertimeDate(LocalDate.of(2026, 10, 4));
        request.setHours(new BigDecimal("2.5"));
        request.setReason("Emergency coverage");
        request.setDailyAllowance(new BigDecimal("1250.75"));
        request.setApprovedAmount(new BigDecimal("1250.75"));
        request.setStatus(status);
        request.setIncludeInPayroll(includeInPayroll);
        return request;
    }
}
