package com.zavetra.school.web;

import com.zavetra.school.model.SalarySlip;
import com.zavetra.school.model.Staff;
import com.zavetra.school.service.StaffService;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Staff records, attendance and salary. Only the admin can reach these. */
public class StaffControllers {

    public static class Action {
        public String date;
        public String reason;
        public String month;
        public String staffId;
        /** Staff id to PRESENT, HALF, LEAVE or ABSENT. */
        public Map<String, String> marks;
    }

    @RestController
    @RequestMapping("/api/staff")
    public static class StaffController {
        private final StaffService service;
        public StaffController(StaffService service) { this.service = service; }

        @GetMapping public List<Staff> list() { return service.list(); }
        @PostMapping public Staff add(@RequestBody Staff s) { return service.save(null, s); }
        @GetMapping("/{id}") public Staff get(@PathVariable String id) { return service.get(id); }
        @PutMapping("/{id}") public Staff update(@PathVariable String id, @RequestBody Staff s) { return service.save(id, s); }
        @DeleteMapping("/{id}") public void delete(@PathVariable String id) { service.delete(id); }
        @PostMapping("/{id}/leave") public Staff leave(@PathVariable String id, @RequestBody Action a) { return service.leave(id, a.date, a.reason); }
        @PostMapping("/{id}/undo-leave") public Staff undoLeave(@PathVariable String id) { return service.undoLeave(id); }
        @GetMapping("/{id}/salary") public List<SalarySlip> paid(@PathVariable String id) { return service.paidTo(id); }
    }

    @RestController
    @RequestMapping("/api/staff-attendance")
    public static class StaffAttendanceController {
        private final StaffService service;
        public StaffAttendanceController(StaffService service) { this.service = service; }

        @GetMapping public List<Map<String, Object>> day(@RequestParam String date) { return service.day(date); }
        @PostMapping public Map<String, Object> save(@RequestBody Action a) { return service.saveDay(a.date, a.marks); }
    }

    @RestController
    @RequestMapping("/api/salary")
    public static class SalaryController {
        private final StaffService service;
        public SalaryController(StaffService service) { this.service = service; }

        @GetMapping public Map<String, Object> month(@RequestParam String month) { return service.salaries(month); }
        @PutMapping("/adjust") public SalarySlip adjust(@RequestBody StaffService.Adjust a) { return service.adjust(a); }
        @PostMapping("/pay") public Map<String, Object> pay(@RequestBody StaffService.Pay p) { return service.pay(p); }
        @PostMapping("/cancel") public void cancel(@RequestBody Action a) { service.cancel(a.month, a.staffId, a.reason); }
        @GetMapping("/slip") public Map<String, Object> slip(@RequestParam String month, @RequestParam String staffId) { return service.payslip(month, staffId); }
    }
}
