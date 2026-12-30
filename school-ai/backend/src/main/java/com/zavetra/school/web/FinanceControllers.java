package com.zavetra.school.web;

import com.zavetra.school.model.Application;
import com.zavetra.school.model.ClassFees;
import com.zavetra.school.model.FeeAccount;
import com.zavetra.school.model.FeePlan;
import com.zavetra.school.model.FeeRecord;
import com.zavetra.school.model.Payment;
import com.zavetra.school.service.AdmissionService;
import com.zavetra.school.service.FinanceService;
import com.zavetra.school.service.FinanceService.PaymentRequest;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admissions and finance. */
public class FinanceControllers {

    @RestController
    @RequestMapping("/api/admissions")
    public static class AdmissionController {
        private final AdmissionService service;
        public AdmissionController(AdmissionService service) { this.service = service; }

        public static class DocumentState { public String name; public String state; }

        @GetMapping public Map<String, Object> list(@RequestParam String year) { return service.list(year); }
        @PostMapping public Application enquire(@RequestBody Application a) { return service.enquire(a); }
        @GetMapping("/{id}") public Map<String, Object> detail(@PathVariable String id) { return service.detail(id); }
        @PutMapping("/{id}") public Application update(@PathVariable String id, @RequestBody Application a) { return service.update(id, a); }
        @PostMapping("/{id}/apply") public Application apply(@PathVariable String id, @RequestBody PaymentRequest r) { return service.apply(id, r); }
        @PostMapping("/{id}/document") public Application document(@PathVariable String id, @RequestBody DocumentState d) { return service.document(id, d.name, d.state); }
        @PostMapping("/{id}/move") public Application move(@PathVariable String id, @RequestBody AdmissionService.Move m) { return service.move(id, m); }
        @PostMapping("/{id}/quote") public Map<String, Object> quote(@PathVariable String id, @RequestBody AdmissionService.Admit a) { return service.quote(id, a); }
        @PostMapping("/{id}/admit") public Map<String, Object> admit(@PathVariable String id, @RequestBody AdmissionService.Admit a) { return service.admit(id, a); }
    }

    /** Fields used by the small finance actions. */
    public static class Action {
        public String year;
        public String toYear;
        public String className;
        public String name;
        public String date;
        public String reason;
        public long amount;
        public double increase;
        public boolean bounced;
    }

    @RestController
    @RequestMapping("/api/finance")
    public static class FinanceController {
        private final FinanceService service;
        public FinanceController(FinanceService service) { this.service = service; }

        @GetMapping("/plan") public FeePlan plan(@RequestParam String year) { return service.plan(year); }
        @PutMapping("/plan") public FeePlan savePlan(@RequestBody FeePlan p) { return service.savePlan(p); }
        @GetMapping("/class-fees") public List<ClassFees> classFees(@RequestParam String year) { return service.allClassFees(year); }
        @PutMapping("/class-fees") public ClassFees saveClassFees(@RequestBody ClassFees c) { return service.saveClassFees(c); }
        @PostMapping("/copy-year") public Map<String, Object> copy(@RequestBody Action a) { return service.copyYear(a.year, a.toYear, a.increase); }

        @PostMapping("/preview") public Map<String, Object> preview(@RequestBody FeeAccount a) { return service.preview(a); }
        @PostMapping("/accounts") public Map<String, Object> assign(@RequestBody FeeAccount a) { return service.assign(a, LocalDate.now()); }
        @PostMapping("/bill-class") public Map<String, Object> billClass(@RequestBody Action a) { return service.billClass(a.year, a.className, LocalDate.now()); }
        @PostMapping("/students/{id}/charge") public FeeRecord charge(@PathVariable String id, @RequestBody Action a) { return service.addCharge(id, a.name, a.amount, a.date); }
        @PostMapping("/bills/{id}/cancel") public void cancelBill(@PathVariable String id, @RequestBody Action a) { service.cancelBill(id, a.reason); }

        @GetMapping("/students/{id}") public Map<String, Object> ledger(@PathVariable String id) { return service.ledger(id); }
        @PostMapping("/students/{id}/leave") public Map<String, Object> leave(@PathVariable String id, @RequestBody Action a) { return service.leave(id, a.date, a.reason); }

        @PostMapping("/payments") public Payment collect(@RequestBody PaymentRequest r) { return service.collect(r); }
        @PostMapping("/refunds") public Payment refund(@RequestBody PaymentRequest r) { return service.refund(r); }
        @GetMapping("/payments/{id}") public Map<String, Object> receipt(@PathVariable String id) { return service.receipt(id); }
        @PostMapping("/payments/{id}/cancel") public Payment cancel(@PathVariable String id, @RequestBody Action a) { return service.cancel(id, a.reason, a.bounced); }
        @PostMapping("/payments/{id}/clear") public Payment clear(@PathVariable String id) { return service.clear(id); }

        @GetMapping("/dues") public Map<String, Object> dues() { return service.dues(); }
        @GetMapping("/day-book") public Map<String, Object> dayBook(@RequestParam String from, @RequestParam String to) { return service.dayBook(from, to); }
        @GetMapping("/cheques") public List<Payment> cheques() { return service.pendingCheques(); }
        @GetMapping("/classes") public List<Map<String, Object>> classes(@RequestParam String year) { return service.classSummary(year); }
    }
}
