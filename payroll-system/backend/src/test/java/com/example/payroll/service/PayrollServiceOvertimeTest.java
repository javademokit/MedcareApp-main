package com.example.payroll.service;

import com.example.payroll.dto.Dtos.LineDto;
import com.example.payroll.dto.Dtos.PayrollMonth;
import com.example.payroll.dto.Dtos.PayrollRow;
import com.example.payroll.model.Employee;
import com.example.payroll.model.OvertimeRequest;
import com.example.payroll.model.OvertimeStatus;
import com.example.payroll.model.RunMode;
import com.example.payroll.repo.AttendanceRepository;
import com.example.payroll.repo.EmployeeRepository;
import com.example.payroll.repo.OvertimeRequestRepository;
import com.example.payroll.repo.PayrollRunRepository;
import com.example.payroll.repo.PayslipSnapshotRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PayrollServiceOvertimeTest {
    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final AttendanceRepository attendance = mock(AttendanceRepository.class);
    private final PayrollRunRepository runs = mock(PayrollRunRepository.class);
    private final PayslipSnapshotRepository snapshots = mock(PayslipSnapshotRepository.class);
    private final OvertimeRequestRepository overtimeRequests = mock(OvertimeRequestRepository.class);
    private final PayrollCalculator calculator = mock(PayrollCalculator.class);
    private final PayrollService service = new PayrollService(
            employees, attendance, runs, snapshots, overtimeRequests, calculator, new ObjectMapper());

    @Test
    void addsOnlyApprovedOptInOvertimeToThePayrollPreview() {
        YearMonth month = YearMonth.of(2026, 10);
        Employee employee = employee();
        OvertimeRequest included = overtime(250);
        when(runs.findByPayMonth(month.toString())).thenReturn(Optional.empty());
        when(attendance.findByWorkDateBetween(month.atDay(1), month.atEndOfMonth())).thenReturn(List.of());
        when(employees.findAllByOrderByIdAsc()).thenReturn(List.of(employee));
        when(calculator.calculate(eq(employee), eq(month), eq(Map.of()), eq(new BigDecimal("250"))))
                .thenReturn(rowWithOvertime());
        when(overtimeRequests.findByOvertimeDateBetweenAndStatusAndIncludeInPayrollTrueOrderByOvertimeDateAsc(
                month.atDay(1), month.atEndOfMonth(), OvertimeStatus.APPROVED)).thenReturn(List.of(included));

        PayrollMonth result = service.get(month.toString());

        assertEquals(new BigDecimal("1050.00"), result.rows().get(0).gross());
        assertEquals(new BigDecimal("950.00"), result.rows().get(0).net());
        assertEquals("Approved overtime", result.rows().get(0).earnings().get(1).name());
        assertEquals(new BigDecimal("250.00"), result.rows().get(0).earnings().get(1).amount());
    }

    @Test
    void marksIncludedRequestsAsPartOfTheProcessedPayroll() {
        YearMonth month = YearMonth.of(2026, 10);
        Employee employee = employee();
        OvertimeRequest included = overtime(250);
        when(runs.findByPayMonth(month.toString())).thenReturn(Optional.empty());
        when(attendance.findByWorkDateBetween(month.atDay(1), month.atEndOfMonth())).thenReturn(List.of());
        when(employees.findAllByOrderByIdAsc()).thenReturn(List.of(employee));
        when(calculator.calculate(eq(employee), eq(month), eq(Map.of()), eq(new BigDecimal("250"))))
                .thenReturn(rowWithOvertime());
        when(overtimeRequests.findByOvertimeDateBetweenAndStatusAndIncludeInPayrollTrueOrderByOvertimeDateAsc(
                month.atDay(1), month.atEndOfMonth(), OvertimeStatus.APPROVED)).thenReturn(List.of(included));

        service.run(month.toString(), RunMode.MANUAL);

        assertEquals(OvertimeStatus.INCLUDED_IN_PAYROLL, included.getStatus());
        assertEquals(month.toString(), included.getPayrollMonth());
        verify(overtimeRequests).save(included);
    }

    private Employee employee() {
        Employee employee = new Employee();
        employee.setId(42L);
        employee.setCode("DT-000042");
        employee.setName("Dr. Example");
        return employee;
    }

    private OvertimeRequest overtime(int amount) {
        OvertimeRequest request = new OvertimeRequest();
        request.setId("ot-1");
        request.setEmployeeId(42L);
        request.setOvertimeDate(LocalDate.of(2026, 10, 4));
        request.setApprovedAmount(BigDecimal.valueOf(amount));
        request.setIncludeInPayroll(true);
        request.setStatus(OvertimeStatus.APPROVED);
        return request;
    }

    private PayrollRow rowWithOvertime() {
        return new PayrollRow(42L, "DT-000042", "Dr. Example", "Cardiology", "Doctor", null, "Standard",
                new BigDecimal("800"), 31, new BigDecimal("31"), BigDecimal.ZERO, new BigDecimal("8"),
                List.of(new LineDto("Basic", new BigDecimal("800.00")),
                        new LineDto("Approved overtime", new BigDecimal("250.00"))),
                List.of(new LineDto("Tax", new BigDecimal("100.00"))),
                new BigDecimal("1050.00"), new BigDecimal("100.00"), new BigDecimal("950.00"), false);
    }
}
