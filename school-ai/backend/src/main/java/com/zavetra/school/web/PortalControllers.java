package com.zavetra.school.web;

import com.zavetra.school.model.FeeClaim;
import com.zavetra.school.service.ClaimService;
import com.zavetra.school.service.PortalService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

public class PortalControllers {
    private static final String COOKIE = "student_session";

    public static class Login { public String admissionNo; public String pin; }
    public static class Reason { public String reason; }

    /** For students. Everything except sign-in and sign-out needs the session cookie. */
    @RestController
    @RequestMapping("/api/portal")
    public static class PortalController {
        private final PortalService service;
        public PortalController(PortalService service) { this.service = service; }

        private static ResponseEntity<Map<String, Object>> cookie(String value, Duration age, HttpServletRequest req) {
            ResponseCookie c = ResponseCookie.from(COOKIE, value).httpOnly(true).sameSite("Strict").secure(req.isSecure()).path("/api/portal").maxAge(age).build();
            return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, c.toString()).body(Map.of("ok", true));
        }

        @PostMapping("/login") public ResponseEntity<Map<String, Object>> login(@RequestBody Login l, HttpServletRequest req) {
            return cookie(service.login(l.admissionNo, l.pin), PortalService.SESSION, req);
        }

        @PostMapping("/logout") public ResponseEntity<Map<String, Object>> logout(@CookieValue(name = COOKIE, required = false) String t, HttpServletRequest req) {
            service.logout(t);
            return cookie("", Duration.ZERO, req);
        }

        @GetMapping("/me") public Map<String, Object> me(@CookieValue(name = COOKIE, required = false) String t) { return service.me(service.require(t)); }
        @GetMapping("/results") public List<Map<String, Object>> results(@CookieValue(name = COOKIE, required = false) String t) { return service.results(service.require(t)); }
        @GetMapping("/marksheet") public Map<String, Object> marksheet(@CookieValue(name = COOKIE, required = false) String t, @RequestParam String year, @RequestParam int semester) {
            return service.marksheet(service.require(t), year, semester);
        }
        @GetMapping("/fees") public Map<String, Object> fees(@CookieValue(name = COOKIE, required = false) String t) { return service.fees(service.require(t)); }
        @PostMapping("/claims") public FeeClaim claim(@CookieValue(name = COOKIE, required = false) String t, @RequestBody ClaimService.Request r) { return service.claim(service.require(t), r); }
        @GetMapping("/receipts/{id}") public Map<String, Object> receipt(@CookieValue(name = COOKIE, required = false) String t, @PathVariable String id) { return service.receipt(service.require(t), id); }
    }

    /** For staff: who can sign in. */
    @RestController
    @RequestMapping("/api/student-access")
    public static class AccessController {
        private final PortalService service;
        public AccessController(PortalService service) { this.service = service; }

        @GetMapping public List<Map<String, Object>> list() { return service.list(); }
        @PostMapping("/{id}") public Map<String, Object> newPin(@PathVariable String id) { return service.newPin(id); }
        @DeleteMapping("/{id}") public void remove(@PathVariable String id) { service.remove(id); }
    }

    /** For staff: UPI payments waiting to be checked. */
    @RestController
    @RequestMapping("/api/finance/claims")
    public static class ClaimController {
        private final ClaimService service;
        public ClaimController(ClaimService service) { this.service = service; }

        @GetMapping public List<FeeClaim> list() { return service.all(); }
        @PostMapping("/{id}/approve") public FeeClaim approve(@PathVariable String id) { return service.approve(id); }
        @PostMapping("/{id}/reject") public FeeClaim reject(@PathVariable String id, @RequestBody Reason r) { return service.reject(id, r.reason); }
    }
}
