package com.example.payroll.web;

import com.example.payroll.dto.Dtos.LeaveRequestDto;
import com.example.payroll.dto.Dtos.LeaveRequestForm;
import com.example.payroll.security.PayrollSessionAccessService;
import com.example.payroll.service.LeaveService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/leaves")
public class LeaveController {
    private final LeaveService leaves;
    private final PayrollSessionAccessService sessionAccess;

    public LeaveController(LeaveService leaves, PayrollSessionAccessService sessionAccess) {
        this.leaves = leaves;
        this.sessionAccess = sessionAccess;
    }

    @GetMapping("/me")
    public List<LeaveRequestDto> mine(HttpServletRequest request) {
        return leaves.mine(sessionAccess.requireDoctorAccess(request));
    }

    @PostMapping("/me")
    public LeaveRequestDto request(@RequestBody LeaveRequestForm form, HttpServletRequest request) {
        sessionAccess.requireCsrfToken(request);
        return leaves.request(sessionAccess.requireDoctorAccess(request), form);
    }

    @GetMapping
    public List<LeaveRequestDto> forMonth(@RequestParam(required = false) String month,
                                          HttpServletRequest request) {
        sessionAccess.requireHrAccess(request);
        return leaves.forMonth(month);
    }

    @PutMapping("/{id}/{decision}")
    public LeaveRequestDto decide(@PathVariable String id, @PathVariable String decision,
                                  HttpServletRequest request) {
        sessionAccess.requireCsrfToken(request);
        String reviewer = sessionAccess.requireHrEmail(request);
        if (!decision.equals("approve") && !decision.equals("reject")) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Decision must be approve or reject");
        }
        return leaves.decide(id, decision.equals("approve"), reviewer);
    }
}
