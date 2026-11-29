package com.example.payroll.service;

import com.example.payroll.dto.Dtos.OvertimeSettingForm;
import com.example.payroll.model.Employee;
import com.example.payroll.model.OvertimeAllowanceSetting;
import com.example.payroll.repo.EmployeeRepository;
import com.example.payroll.repo.OvertimeAllowanceSettingRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OvertimeAllowanceSettingServiceTest {
    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final OvertimeAllowanceSettingRepository settings = mock(OvertimeAllowanceSettingRepository.class);
    private final OvertimeAllowanceSettingService service =
            new OvertimeAllowanceSettingService(employees, settings);

    @Test
    void savesAStaffRoleDailyRateAndReturnsItToTheLinkedEmployee() {
        Employee employee = new Employee();
        employee.setId(42L);
        employee.setCode("DT-000042");
        employee.setRole("Doctor");
        when(employees.findAllByOrderByIdAsc()).thenReturn(List.of(employee));
        when(employees.findByCodeIgnoreCase("DT-000042")).thenReturn(Optional.of(employee));
        when(settings.findByEmployeeRoleIgnoreCase("Doctor")).thenReturn(Optional.empty());
        when(settings.save(any(OvertimeAllowanceSetting.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        var saved = service.save(new OvertimeSettingForm("doctor", new BigDecimal("10000")),
                "hr@example.test");
        when(settings.findByEmployeeRoleIgnoreCase("Doctor")).thenReturn(Optional.of(
                setting(saved.employeeRole(), saved.dailyAllowance(), saved.updatedBy())));

        var allowance = service.forEmployee("DT-000042");

        assertEquals("Doctor", saved.employeeRole());
        assertEquals(new BigDecimal("10000.00"), saved.dailyAllowance());
        assertEquals("hr@example.test", saved.updatedBy());
        assertEquals("Doctor", allowance.employeeRole());
        assertEquals(new BigDecimal("10000.00"), allowance.dailyAllowance());
        assertEquals(true, allowance.configured());
    }

    @Test
    void onlyAllowsSettingsForRolesUsedByPayrollEmployees() {
        when(employees.findAllByOrderByIdAsc()).thenReturn(List.of());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.save(new OvertimeSettingForm("Doctor", new BigDecimal("10000")),
                        "hr@example.test"));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
    }

    private OvertimeAllowanceSetting setting(String role, BigDecimal amount, String updatedBy) {
        OvertimeAllowanceSetting setting = new OvertimeAllowanceSetting();
        setting.setEmployeeRole(role);
        setting.setDailyAllowance(amount);
        setting.setUpdatedBy(updatedBy);
        return setting;
    }
}
