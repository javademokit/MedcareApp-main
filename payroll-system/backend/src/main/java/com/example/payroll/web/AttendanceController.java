package com.example.payroll.web;

import com.example.payroll.dto.Dtos.AttendanceMonth;
import com.example.payroll.dto.Dtos.AttendanceUpdate;
import com.example.payroll.dto.Dtos.ShiftAttendanceDto;
import com.example.payroll.dto.Dtos.ShiftAttendanceForm;
import com.example.payroll.security.PayrollSessionAccessService;
import com.example.payroll.service.AttendanceService;
import com.example.payroll.service.ShiftAttendanceService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/attendance")
public class AttendanceController {
    private final AttendanceService service;
    private final ShiftAttendanceService shifts;
    private final PayrollSessionAccessService sessionAccess;

    public AttendanceController(AttendanceService service, ShiftAttendanceService shifts,
                                PayrollSessionAccessService sessionAccess) {
        this.service = service;
        this.shifts = shifts;
        this.sessionAccess = sessionAccess;
    }

    @GetMapping public AttendanceMonth month(@RequestParam String month) { return service.month(month); }
    @PutMapping public ResponseEntity<Void> update(@RequestBody AttendanceUpdate u) { service.update(u); return ResponseEntity.noContent().build(); }

    @GetMapping("/shifts")
    public List<ShiftAttendanceDto> shiftAttendance(@RequestParam String month, HttpServletRequest request) {
        sessionAccess.requireHrAccess(request);
        return shifts.month(month);
    }

    @GetMapping("/shifts/me")
    public List<ShiftAttendanceDto> myShiftAttendance(HttpServletRequest request) {
        return shifts.mine(sessionAccess.requireEmployeeCode(request));
    }

    @PostMapping("/shifts")
    public ShiftAttendanceDto createShift(@RequestBody ShiftAttendanceForm form, HttpServletRequest request) {
        sessionAccess.requireHrAccess(request);
        sessionAccess.requireCsrfToken(request);
        return shifts.create(form);
    }

    @PutMapping("/shifts/{id}/cancel")
    public ShiftAttendanceDto cancelShift(@PathVariable String id, HttpServletRequest request) {
        sessionAccess.requireHrAccess(request);
        sessionAccess.requireCsrfToken(request);
        return shifts.cancel(id);
    }

    @PostMapping("/shifts/{id}/check-in")
    public ShiftAttendanceDto checkIn(@PathVariable String id, HttpServletRequest request) {
        sessionAccess.requireCsrfToken(request);
        if (sessionAccess.hasHrRole(request)) {
            return shifts.updateAttendanceAsHr(id, true);
        }
        return shifts.updateAttendance(id, sessionAccess.requireEmployeeCode(request), true);
    }

    @PostMapping("/shifts/{id}/check-out")
    public ShiftAttendanceDto checkOut(@PathVariable String id, HttpServletRequest request) {
        sessionAccess.requireCsrfToken(request);
        if (sessionAccess.hasHrRole(request)) {
            return shifts.updateAttendanceAsHr(id, false);
        }
        return shifts.updateAttendance(id, sessionAccess.requireEmployeeCode(request), false);
    }
}
