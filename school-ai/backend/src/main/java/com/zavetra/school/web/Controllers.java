package com.zavetra.school.web;

import com.zavetra.school.model.AttendanceRecord;
import com.zavetra.school.model.FeeRecord;
import com.zavetra.school.model.Mark;
import com.zavetra.school.model.Student;
import com.zavetra.school.repo.Repos.AttendanceRepository;
import com.zavetra.school.repo.Repos.FeeRepository;
import com.zavetra.school.repo.Repos.MarkRepository;
import com.zavetra.school.repo.Repos.StudentRepository;
import com.zavetra.school.service.AiService;
import com.zavetra.school.service.DashboardService;
import com.zavetra.school.service.DemoService;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

public class Controllers {

    @RestControllerAdvice
    public static class Errors {
        @ExceptionHandler(IllegalArgumentException.class)
        public ResponseEntity<Map<String, String>> bad(IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("message", e.getMessage()));
        }
    }

    @RestController
    @RequestMapping("/api/students")
    public static class StudentController {
        private final StudentRepository repo;
        public StudentController(StudentRepository repo) { this.repo = repo; }

        @GetMapping public List<Student> list() { return repo.findAll(); }

        @PostMapping public Student create(@RequestBody Student s) {
            check(s);
            s.id = null;
            if (s.status == null) s.status = "ACTIVE";
            return repo.save(s);
        }

        @PutMapping("/{id}") public Student update(@PathVariable String id, @RequestBody Student s) {
            check(s);
            s.id = id;
            return repo.save(s);
        }

        @DeleteMapping("/{id}") public void delete(@PathVariable String id) { repo.deleteById(id); }

        private static void check(Student s) {
            if (s.name == null || s.name.isBlank()) throw new IllegalArgumentException("Enter the student's name.");
            if (s.className == null || s.className.isBlank()) throw new IllegalArgumentException("Enter the class.");
            if (s.section == null) s.section = "";
        }
    }

    public static class AttendanceMark {
        public String studentId;
        public boolean present;
    }

    public static class AttendanceSave {
        public String date;
        public List<AttendanceMark> marks;
    }

    @RestController
    @RequestMapping("/api/attendance")
    public static class AttendanceController {
        private final AttendanceRepository repo;
        private final StudentRepository students;
        public AttendanceController(AttendanceRepository repo, StudentRepository students) { this.repo = repo; this.students = students; }

        @GetMapping public List<AttendanceRecord> day(@RequestParam String date) { return repo.findByDate(date); }

        @PostMapping public Map<String, Object> save(@RequestBody AttendanceSave body) {
            if (body.date == null || body.marks == null) throw new IllegalArgumentException("Choose a date and mark the students.");
            try { LocalDate.parse(body.date); } catch (RuntimeException e) { throw new IllegalArgumentException("The date is not valid."); }
            int saved = 0;
            for (AttendanceMark m : body.marks) {
                Student s = students.findById(m.studentId).orElse(null);
                if (s == null) continue;
                AttendanceRecord r = new AttendanceRecord();
                r.date = body.date;
                r.id = body.date + "|" + s.id;
                r.studentId = s.id;
                r.className = s.className;
                r.section = s.section;
                r.present = m.present;
                repo.save(r);
                saved++;
            }
            return Map.of("saved", saved);
        }
    }

    public static class Payment {
        public double amount;
    }

    @RestController
    @RequestMapping("/api/fees")
    public static class FeeController {
        private final FeeRepository repo;
        public FeeController(FeeRepository repo) { this.repo = repo; }

        @GetMapping public List<FeeRecord> list() { return repo.findAll(); }

        @PostMapping public FeeRecord create(@RequestBody FeeRecord f) {
            if (f.studentId == null || f.amount <= 0) throw new IllegalArgumentException("Choose a student and enter the fee amount.");
            f.id = null;
            f.paid = 0;
            f.paidOn = null;
            return repo.save(f);
        }

        @PostMapping("/{id}/pay") public FeeRecord pay(@PathVariable String id, @RequestBody Payment p) {
            FeeRecord f = repo.findById(id).orElseThrow(() -> new IllegalArgumentException("Fee not found."));
            double due = f.amount - f.paid;
            if (p.amount <= 0) throw new IllegalArgumentException("Enter an amount above zero.");
            if (p.amount > due + 0.001) throw new IllegalArgumentException("The amount is more than the balance of " + Math.round(due) + ".");
            f.paid += p.amount;
            f.paidOn = LocalDate.now().toString();
            return repo.save(f);
        }
    }

    @RestController
    @RequestMapping("/api/marks")
    public static class MarkController {
        private final MarkRepository repo;
        public MarkController(MarkRepository repo) { this.repo = repo; }

        @GetMapping public List<Mark> list(@RequestParam String exam) { return repo.findByExam(exam); }

        @PostMapping public Map<String, Object> save(@RequestBody List<Mark> marks) {
            int saved = 0;
            for (Mark m : marks) {
                if (m.studentId == null || m.exam == null || m.subject == null) continue;
                if (m.exam.trim().matches("(?i)\\d{4}-\\d{2} semester \\d")) throw new IllegalArgumentException("Enter semester marks on the Results and marksheets page.");
                if (m.max <= 0 || m.score < 0 || m.score > m.max) throw new IllegalArgumentException("Marks must be between 0 and the maximum.");
                m.id = m.exam + "|" + m.subject + "|" + m.studentId;
                repo.save(m);
                saved++;
            }
            return Map.of("saved", saved);
        }
    }

    @RestController
    @RequestMapping("/api/dashboard")
    public static class DashboardController {
        private final DashboardService service;
        public DashboardController(DashboardService service) { this.service = service; }

        @GetMapping public Map<String, Object> summary() { return service.summary(); }
    }

    public static class WorkflowRequest {
        public String prompt;
    }

    @RestController
    @RequestMapping("/api/ai")
    public static class AiController {
        private final AiService ai;
        public AiController(AiService ai) { this.ai = ai; }

        @GetMapping("/status") public Map<String, Object> status() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("aiEnabled", ai.aiEnabled());
            return m;
        }

        @PostMapping("/workflow") public Map<String, Object> workflow(@RequestBody WorkflowRequest r) { return ai.workflow(r.prompt); }

        @PostMapping("/remark/{studentId}") public Map<String, Object> remark(@PathVariable String studentId) { return ai.remark(studentId); }
    }

    @RestController
    @RequestMapping("/api/demo")
    public static class DemoController {
        private final DemoService demo;
        public DemoController(DemoService demo) { this.demo = demo; }

        @PostMapping("/seed") public Map<String, Object> seed() { return Map.of("created", demo.seed()); }

        @DeleteMapping public Map<String, Object> clear() { demo.clear(); return Map.of("cleared", true); }
    }
}
