package com.example.payroll.service;

import com.example.payroll.dto.Dtos.LeaveRequestForm;
import com.example.payroll.dto.Dtos.AttendanceUpdate;
import com.example.payroll.model.Attendance;
import com.example.payroll.model.AttendanceStatus;
import com.example.payroll.model.Employee;
import com.example.payroll.model.LeaveRequest;
import com.example.payroll.model.LeaveStatus;
import com.example.payroll.repo.AttendanceRepository;
import com.example.payroll.repo.EmployeeRepository;
import com.example.payroll.repo.LeaveRequestRepository;
import com.example.payroll.repo.PayrollRunRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LeaveServiceTest {
    @Mock private EmployeeRepository employees;
    @Mock private LeaveRequestRepository leaves;
    @Mock private AttendanceRepository attendance;
    @Mock private PayrollRunRepository payrollRuns;

    private LeaveService service;
    private Employee doctor;

    @BeforeEach
    void setUp() {
        service = new LeaveService(employees, leaves, attendance, payrollRuns);
        doctor = new Employee();
        doctor.setId(42L);
        doctor.setCode("DOC-42");
        doctor.setName("Dr. Example");
        doctor.setRole("Doctor");
        doctor.setWorkEmail("doctor@example.com");
    }

    @Test
    void listsRequestsFromEveryPayPeriodWhenNoMonthIsSelected() {
        LeaveRequest futureRequest = new LeaveRequest();
        futureRequest.setId("leave-future");
        futureRequest.setEmployeeCode("DOC-42");
        futureRequest.setEmployeeName("Dr. Example");
        futureRequest.setFromDate(LocalDate.parse("2026-12-02"));
        futureRequest.setToDate(LocalDate.parse("2026-12-03"));
        futureRequest.setStatus(LeaveStatus.PENDING);
        LeaveRequest earlierRequest = new LeaveRequest();
        earlierRequest.setId("leave-earlier");
        earlierRequest.setEmployeeCode("DOC-42");
        earlierRequest.setEmployeeName("Dr. Example");
        earlierRequest.setFromDate(LocalDate.parse("2026-10-02"));
        earlierRequest.setToDate(LocalDate.parse("2026-10-03"));
        earlierRequest.setStatus(LeaveStatus.PENDING);
        when(leaves.findAllByOrderByRequestedAtDesc()).thenReturn(List.of(futureRequest, earlierRequest));

        var requests = service.forMonth(null);

        assertEquals(List.of("leave-future", "leave-earlier"),
                requests.stream().map(request -> request.id()).toList());
    }

    @Test
    void approvalMarksWeekdaysAsPaidLeaveAndLeavesWeekendsToWeeklyOff() {
        when(employees.findAllByWorkEmailIgnoreCase("doctor@example.com")).thenReturn(List.of(doctor));
        when(payrollRuns.findByPayMonth("2026-11")).thenReturn(Optional.empty());
        when(leaves.findByEmployeeIdOrderByRequestedAtDesc(42L)).thenReturn(List.of());
        when(leaves.save(any(LeaveRequest.class))).thenAnswer(invocation -> {
            LeaveRequest leave = invocation.getArgument(0);
            leave.setId("leave-1");
            return leave;
        });
        when(attendance.findByEmployeeIdAndWorkDate(42L, LocalDate.parse("2026-11-06")))
                .thenReturn(Optional.empty());
        when(attendance.findByEmployeeIdAndWorkDate(42L, LocalDate.parse("2026-11-09")))
                .thenReturn(Optional.empty());

        var request = service.request("doctor@example.com",
                new LeaveRequestForm("SICK", LocalDate.parse("2026-11-06"),
                        LocalDate.parse("2026-11-09"), "Medical appointment"));
        LeaveRequest stored = new LeaveRequest();
        stored.setId(request.id());
        stored.setEmployeeId(42L);
        stored.setFromDate(request.fromDate());
        stored.setToDate(request.toDate());
        stored.setStatus(LeaveStatus.PENDING);
        when(leaves.findById("leave-1")).thenReturn(Optional.of(stored));

        var decision = service.decide("leave-1", true, "hr@example.com");

        ArgumentCaptor<Attendance> captor = ArgumentCaptor.forClass(Attendance.class);
        verify(attendance, org.mockito.Mockito.times(2)).save(captor.capture());
        assertEquals(List.of(LocalDate.parse("2026-11-06"), LocalDate.parse("2026-11-09")),
                captor.getAllValues().stream().map(Attendance::getWorkDate).toList());
        assertEquals(List.of(AttendanceStatus.PAID_LEAVE, AttendanceStatus.PAID_LEAVE),
                captor.getAllValues().stream().map(Attendance::getStatus).toList());
        assertEquals(LeaveStatus.APPROVED, decision.status());
        assertEquals("hr@example.com", decision.reviewedBy());
    }

    @Test
    void refusesToCreateLeaveForAProcessedPayrollMonth() {
        when(employees.findAllByWorkEmailIgnoreCase("doctor@example.com")).thenReturn(List.of(doctor));
        when(payrollRuns.findByPayMonth("2026-11")).thenReturn(Optional.of(new com.example.payroll.model.PayrollRun()));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () ->
                service.request("doctor@example.com",
                        new LeaveRequestForm("SICK", LocalDate.parse("2026-11-02"),
                                LocalDate.parse("2026-11-02"), "Medical appointment")));

        assertEquals(409, exception.getStatusCode().value());
    }

    @Test
    void preventsOverlappingPendingOrApprovedRequests() {
        when(employees.findAllByWorkEmailIgnoreCase("doctor@example.com")).thenReturn(List.of(doctor));
        when(payrollRuns.findByPayMonth("2026-11")).thenReturn(Optional.empty());
        LeaveRequest existing = new LeaveRequest();
        existing.setFromDate(LocalDate.parse("2026-11-02"));
        existing.setToDate(LocalDate.parse("2026-11-04"));
        existing.setStatus(LeaveStatus.PENDING);
        when(leaves.findByEmployeeIdOrderByRequestedAtDesc(42L)).thenReturn(List.of(existing));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () ->
                service.request("doctor@example.com",
                        new LeaveRequestForm("CASUAL", LocalDate.parse("2026-11-03"),
                                LocalDate.parse("2026-11-05"), "Family matter")));

        assertEquals(409, exception.getStatusCode().value());
    }

    @Test
    void approvedPaidLeaveCannotBeOverwrittenInTheAttendanceRegister() {
        AttendanceService attendanceService = new AttendanceService(attendance, employees, payrollRuns, leaves);
        LocalDate leaveDate = LocalDate.parse("2026-11-02");
        when(payrollRuns.findByPayMonth("2026-11")).thenReturn(Optional.empty());
        when(employees.existsById(42L)).thenReturn(true);
        when(leaves.existsByEmployeeIdAndStatusAndFromDateLessThanEqualAndToDateGreaterThanEqual(
                42L, LeaveStatus.APPROVED, leaveDate, leaveDate)).thenReturn(true);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () ->
                attendanceService.update(new AttendanceUpdate(42L, leaveDate, AttendanceStatus.ABSENT)));

        assertEquals(409, exception.getStatusCode().value());
    }
}
