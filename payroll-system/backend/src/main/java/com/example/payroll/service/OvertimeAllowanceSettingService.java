package com.example.payroll.service;

import com.example.payroll.dto.Dtos.EmployeeOvertimeAllowanceDto;
import com.example.payroll.dto.Dtos.OvertimeSettingDto;
import com.example.payroll.dto.Dtos.OvertimeSettingForm;
import com.example.payroll.model.Employee;
import com.example.payroll.model.OvertimeAllowanceSetting;
import com.example.payroll.repo.EmployeeRepository;
import com.example.payroll.repo.OvertimeAllowanceSettingRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Service
public class OvertimeAllowanceSettingService {
    private final EmployeeRepository employees;
    private final OvertimeAllowanceSettingRepository settings;

    public OvertimeAllowanceSettingService(EmployeeRepository employees,
                                          OvertimeAllowanceSettingRepository settings) {
        this.employees = employees;
        this.settings = settings;
    }

    public List<String> roles() {
        Map<String, String> roles = new TreeMap<>();
        for (Employee employee : employees.findAllByOrderByIdAsc()) {
            String role = employee.getRole() == null ? "" : employee.getRole().trim();
            if (!role.isBlank()) roles.putIfAbsent(role.toUpperCase(java.util.Locale.ROOT), role);
        }
        return List.copyOf(roles.values());
    }

    public List<OvertimeSettingDto> all() {
        return settings.findAllByOrderByEmployeeRoleAsc().stream().map(this::toDto).toList();
    }

    public OvertimeSettingDto save(OvertimeSettingForm form, String reviewer) {
        if (form == null || form.employeeRole() == null || form.employeeRole().isBlank()
                || form.dailyAllowance() == null || form.dailyAllowance().signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Select an employee role and enter a positive daily allowance");
        }
        String role = roles().stream()
                .filter(value -> value.equalsIgnoreCase(form.employeeRole().trim()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "The selected role is not used by a Payroll employee"));
        OvertimeAllowanceSetting setting = settings.findByEmployeeRoleIgnoreCase(role)
                .orElseGet(OvertimeAllowanceSetting::new);
        setting.setEmployeeRole(role);
        setting.setDailyAllowance(form.dailyAllowance().setScale(2, RoundingMode.HALF_UP));
        setting.setUpdatedAt(LocalDateTime.now());
        setting.setUpdatedBy(reviewer);
        return toDto(settings.save(setting));
    }

    public EmployeeOvertimeAllowanceDto forEmployee(String employeeCode) {
        Employee employee = employees.findByCodeIgnoreCase(employeeCode)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No Payroll employee is linked to this account"));
        String role = employee.getRole() == null ? "" : employee.getRole().trim();
        OvertimeAllowanceSetting setting = role.isBlank()
                ? null
                : settings.findByEmployeeRoleIgnoreCase(role).orElse(null);
        return setting == null
                ? new EmployeeOvertimeAllowanceDto(role, null, false)
                : new EmployeeOvertimeAllowanceDto(role, setting.getDailyAllowance(), true);
    }

    private OvertimeSettingDto toDto(OvertimeAllowanceSetting setting) {
        return new OvertimeSettingDto(setting.getId(), setting.getEmployeeRole(), setting.getDailyAllowance(),
                setting.getUpdatedAt(), setting.getUpdatedBy());
    }
}
