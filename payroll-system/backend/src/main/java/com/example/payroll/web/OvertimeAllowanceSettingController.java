package com.example.payroll.web;

import com.example.payroll.dto.Dtos.EmployeeOvertimeAllowanceDto;
import com.example.payroll.dto.Dtos.OvertimeSettingDto;
import com.example.payroll.dto.Dtos.OvertimeSettingForm;
import com.example.payroll.security.PayrollSessionAccessService;
import com.example.payroll.service.OvertimeAllowanceSettingService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/overtime-settings")
public class OvertimeAllowanceSettingController {
    private final OvertimeAllowanceSettingService settings;
    private final PayrollSessionAccessService sessionAccess;

    public OvertimeAllowanceSettingController(OvertimeAllowanceSettingService settings,
                                              PayrollSessionAccessService sessionAccess) {
        this.settings = settings;
        this.sessionAccess = sessionAccess;
    }

    @GetMapping("/mine")
    public EmployeeOvertimeAllowanceDto mine(HttpServletRequest request) {
        return settings.forEmployee(sessionAccess.requireOvertimeEmployeeCode(request));
    }

    @GetMapping("/roles")
    public List<String> roles(HttpServletRequest request) {
        sessionAccess.requireHrAccess(request);
        return settings.roles();
    }

    @GetMapping
    public List<OvertimeSettingDto> all(HttpServletRequest request) {
        sessionAccess.requireOvertimeReviewAccess(request);
        return settings.all();
    }

    @PutMapping
    public OvertimeSettingDto save(@RequestBody OvertimeSettingForm form, HttpServletRequest request) {
        sessionAccess.requireCsrfToken(request);
        String reviewer = sessionAccess.requireHrEmail(request);
        return settings.save(form, reviewer);
    }
}
