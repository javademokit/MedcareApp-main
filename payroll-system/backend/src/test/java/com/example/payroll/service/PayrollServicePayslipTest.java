package com.example.payroll.service;

import com.example.payroll.dto.Dtos.EmployeePayslipDto;
import com.example.payroll.dto.Dtos.PayrollRow;
import com.example.payroll.model.Employee;
import com.example.payroll.model.PayrollRun;
import com.example.payroll.model.PayslipSnapshot;
import com.example.payroll.repo.AttendanceRepository;
import com.example.payroll.repo.EmployeeRepository;
import com.example.payroll.repo.OvertimeRequestRepository;
import com.example.payroll.repo.PayrollRunRepository;
import com.example.payroll.repo.PayslipSnapshotRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PayrollServicePayslipTest {
    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final AttendanceRepository attendance = mock(AttendanceRepository.class);
    private final PayrollRunRepository runs = mock(PayrollRunRepository.class);
    private final PayslipSnapshotRepository snapshots = mock(PayslipSnapshotRepository.class);
    private final PayrollService service = new PayrollService(
            employees, attendance, runs, snapshots, mock(OvertimeRequestRepository.class),
            mock(PayrollCalculator.class), new ObjectMapper());
    private final Employee doctor = new Employee();
    private final PayrollRun run = new PayrollRun();
    private final PayrollRow row = new PayrollRow(
            12L, "DT-000012", "Dr. Example", "Cardiology", "Doctor", null, "Standard",
            new BigDecimal("80000"), 31, new BigDecimal("31"), BigDecimal.ZERO,
            new BigDecimal("9"), List.of(), List.of(), new BigDecimal("80000"),
            BigDecimal.ZERO, new BigDecimal("80000"), false);

    @BeforeEach
    void setUp() {
        doctor.setId(12L);
        doctor.setWorkEmail("doctor@example.test");
        doctor.setRole("Doctor");
        run.setId(7L);
        run.setPayMonth("2026-10");
        run.setRunAt(LocalDateTime.parse("2026-11-01T10:00:00"));
    }

    @Test
    void returnsOnlyTheDoctorsFrozenSnapshotForTheRequestedMonth() throws Exception {
        when(employees.findAllByWorkEmailIgnoreCase("doctor@example.test")).thenReturn(List.of(doctor));
        when(runs.findByPayMonth("2026-10")).thenReturn(Optional.of(run));
        when(snapshots.findByRunId(7L)).thenReturn(List.of(
                new PayslipSnapshot(1L, 7L, 12L, new ObjectMapper().writeValueAsString(row)),
                new PayslipSnapshot(2L, 7L, 13L, "{}")));

        EmployeePayslipDto payslip = service.myPayslip(" doctor@example.test ", "2026-10");

        assertEquals("2026-10", payslip.month());
        assertEquals(run.getRunAt(), payslip.runAt());
        assertEquals("DT-000012", payslip.row().code());
        assertEquals(new BigDecimal("80000"), payslip.row().net());
    }

    @Test
    void rejectsAnUnlinkedEmail() {
        when(employees.findAllByWorkEmailIgnoreCase("unknown@example.test")).thenReturn(List.of());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.myPayslip("unknown@example.test", "2026-10"));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
    }

    @Test
    void rejectsAmbiguousEmailMappings() {
        Employee secondEmployee = new Employee();
        secondEmployee.setId(13L);
        secondEmployee.setWorkEmail("doctor@example.test");
        when(employees.findAllByWorkEmailIgnoreCase("doctor@example.test"))
                .thenReturn(List.of(doctor, secondEmployee));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.myPayslip("doctor@example.test", "2026-10"));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
    }

    @Test
    void rejectsNonDoctorPayrollEmployees() {
        doctor.setRole("Nurse");
        when(employees.findAllByWorkEmailIgnoreCase("doctor@example.test")).thenReturn(List.of(doctor));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.myPayslip("doctor@example.test", "2026-10"));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
    }

    @Test
    void doesNotGeneratePayslipsForUnprocessedMonths() {
        when(employees.findAllByWorkEmailIgnoreCase("doctor@example.test")).thenReturn(List.of(doctor));
        when(runs.findByPayMonth("2026-10")).thenReturn(Optional.empty());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.myPayslip("doctor@example.test", "2026-10"));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
    }
}
