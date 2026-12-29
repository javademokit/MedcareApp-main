package com.zavetra.school.web;

import com.zavetra.school.model.SchoolSettings;
import com.zavetra.school.model.SubjectPlan;
import com.zavetra.school.model.SubjectPlan.Subject;
import com.zavetra.school.service.AcademicService;
import com.zavetra.school.service.LiveUpdates;
import com.zavetra.school.service.ResultService;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Registration, subjects, results and marksheets. */
public class AcademicControllers {

    /** Names one section in one semester. Each request uses the fields it needs. */
    public static class SectionRequest {
        public String year;
        public int semester;
        public String className;
        public String section;
        public List<AcademicService.Entry> entries;
        public List<Subject> subjects;
        public List<ResultService.MarkEntry> marks;
        public List<String> studentIds;
        public String studentId;
        public String toClassName;
        public String toSection;
        public String reason;
        public String remark;
    }

    @RestController
    @RequestMapping("/api/academics")
    public static class AcademicController {
        private final AcademicService service;
        private final LiveUpdates live;
        public AcademicController(AcademicService service, LiveUpdates live) { this.service = service; this.live = live; }

        @GetMapping("/settings") public SchoolSettings settings() { return service.settings(); }

        @PutMapping("/settings") public SchoolSettings save(@RequestBody SchoolSettings s) { return service.saveSettings(s); }

        @GetMapping("/years") public Map<String, Object> years() { return service.years(); }

        @GetMapping("/overview") public List<Map<String, Object>> overview(@RequestParam String year) { return service.overview(year); }

        @GetMapping("/subjects") public SubjectPlan subjects(@RequestParam String year, @RequestParam int semester, @RequestParam String className) {
            return service.plan(year, semester, className);
        }

        @PutMapping("/subjects") public SubjectPlan saveSubjects(@RequestBody SectionRequest r) {
            return service.savePlan(r.year, r.semester, r.className, r.subjects);
        }

        @GetMapping(value = "/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE) public SseEmitter live() { return live.subscribe(); }
    }

    @RestController
    @RequestMapping("/api/registrations")
    public static class RegistrationController {
        private final AcademicService service;
        public RegistrationController(AcademicService service) { this.service = service; }

        @GetMapping public Map<String, Object> list(@RequestParam String year, @RequestParam int semester, @RequestParam String className,
                                                    @RequestParam(defaultValue = "") String section) {
            return service.register(year, semester, className, section);
        }

        @PostMapping public Map<String, Object> save(@RequestBody SectionRequest r) {
            return service.save(r.year, r.semester, r.className, r.section, r.entries);
        }

        @DeleteMapping public void remove(@RequestParam String year, @RequestParam int semester, @RequestParam String studentId) {
            service.remove(year, semester, studentId);
        }

        @PostMapping("/carry-forward") public Map<String, Object> carry(@RequestBody SectionRequest r) {
            return service.carryForward(r.year, r.className, r.section);
        }
    }

    @RestController
    @RequestMapping("/api/results")
    public static class ResultController {
        private final ResultService service;
        public ResultController(ResultService service) { this.service = service; }

        /** semester=0 gives the full-year result. */
        @GetMapping public Map<String, Object> result(@RequestParam String year, @RequestParam int semester, @RequestParam String className,
                                                      @RequestParam(defaultValue = "") String section) {
            return service.classResult(year, semester, className, section);
        }

        @PostMapping("/marks") public Map<String, Object> marks(@RequestBody SectionRequest r) {
            return service.saveMarks(r.year, r.semester, r.className, r.section, r.marks);
        }

        @PostMapping("/publish") public Map<String, Object> publish(@RequestBody SectionRequest r) {
            return service.publish(r.year, r.semester, r.className, r.section);
        }

        @PostMapping("/reopen") public Map<String, Object> reopen(@RequestBody SectionRequest r) {
            return service.reopen(r.year, r.semester, r.className, r.section, r.reason);
        }

        @PostMapping("/promote") public Map<String, Object> promote(@RequestBody SectionRequest r) {
            return service.promote(r.year, r.className, r.section, r.studentIds, r.toClassName, r.toSection);
        }

        @PutMapping("/remark") public void remark(@RequestBody SectionRequest r) { service.saveRemark(r.year, r.semester, r.studentId, r.remark); }

        @PostMapping("/remark-draft") public Map<String, Object> draft(@RequestBody SectionRequest r) {
            return service.draftRemark(r.year, r.semester, r.studentId);
        }

        /** Give studentId for one marksheet, or className and section for the whole class. */
        @GetMapping("/marksheets") public Map<String, Object> marksheets(@RequestParam String year, @RequestParam int semester,
                @RequestParam(defaultValue = "") String className, @RequestParam(defaultValue = "") String section,
                @RequestParam(defaultValue = "") String studentId) {
            return service.marksheets(year, semester, className, section, studentId);
        }

        @GetMapping("/student/{id}") public List<Map<String, Object>> history(@PathVariable String id) { return service.history(id); }
    }
}
