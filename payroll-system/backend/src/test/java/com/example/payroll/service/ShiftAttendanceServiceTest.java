package com.example.payroll.service;

import com.example.payroll.dto.Dtos.ShiftAttendanceForm;
import com.example.payroll.model.Employee;
import com.example.payroll.model.ShiftAttendance;
import com.example.payroll.repo.EmployeeRepository;
import com.example.payroll.repo.ShiftAttendanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShiftAttendanceServiceTest {
    @Mock private EmployeeRepository employees;
    @Mock private ShiftAttendanceRepository shifts;

    private ShiftAttendanceService service;
    private Employee doctor;

    @BeforeEach
    void setUp() {
        service = new ShiftAttendanceService(employees, shifts);
        doctor = new Employee();
        doctor.setId(42L);
        doctor.setCode("DOC-42");
        doctor.setName("Dr Example");
        doctor.setRole("Doctor");
        doctor.setDepartment("Cardiology");
    }

    @Test
    void schedulesPayrollEmployeeAndStoresEmployeeSnapshot() {
        when(employees.findByCodeIgnoreCase("DOC-42")).thenReturn(Optional.of(doctor));
        when(shifts.findByEmployeeCodeAndWorkDate("DOC-42", LocalDate.parse("2026-11-02")))
                .thenReturn(List.of());
        when(shifts.save(any(ShiftAttendance.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var saved = service.create(new ShiftAttendanceForm("DOC-42", LocalDate.parse("2026-11-02"),
                LocalTime.parse("08:00"), LocalTime.parse("16:00"), "Morning coverage"));

        assertEquals("DOC-42", saved.employeeCode());
        assertEquals("Dr Example", saved.employeeName());
        assertEquals("Doctor", saved.employeeRole());
        assertEquals("Cardiology", saved.department());
        assertEquals("SCHEDULED", saved.shiftStatus());
        verify(shifts).save(any(ShiftAttendance.class));
    }

    @Test
    void rejectsOverlappingSchedulesForTheSameEmployeeAndDate() {
        when(employees.findByCodeIgnoreCase("DOC-42")).thenReturn(Optional.of(doctor));
        ShiftAttendance existing = new ShiftAttendance();
        existing.setScheduledStart(LocalTime.parse("08:00"));
        existing.setScheduledEnd(LocalTime.parse("12:00"));
        existing.setStatus("SCHEDULED");
        when(shifts.findByEmployeeCodeAndWorkDate("DOC-42", LocalDate.parse("2026-11-02")))
                .thenReturn(List.of(existing));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () ->
                service.create(new ShiftAttendanceForm("DOC-42", LocalDate.parse("2026-11-02"),
                        LocalTime.parse("11:00"), LocalTime.parse("16:00"), null)));

        assertEquals(409, exception.getStatusCode().value());
    }

    @Test
    void rejectsAttendanceForAnotherEmployeesShift() {
        ShiftAttendance shift = new ShiftAttendance();
        shift.setId("shift-1");
        shift.setEmployeeCode("DOC-42");
        shift.setWorkDate(LocalDate.now());
        shift.setStatus("SCHEDULED");
        when(shifts.findById("shift-1")).thenReturn(Optional.of(shift));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.updateAttendance("shift-1", "DOC-99", true));

        assertEquals(403, exception.getStatusCode().value());
    }
}
