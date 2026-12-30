package com.zavetra.school.web;

import com.zavetra.school.service.AdminService;
import com.zavetra.school.service.PortalService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Map;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

public class AdminControllers {
    private static final String COOKIE = "admin_session";

    /** Every API needs the admin sign-in, except the student portal and the sign-in itself. New APIs are closed by default. */
    @Configuration
    public static class Gate implements WebMvcConfigurer {
        private final AdminService admin;
        public Gate(AdminService admin) { this.admin = admin; }

        @Override public void addInterceptors(InterceptorRegistry registry) {
            registry.addInterceptor(new HandlerInterceptor() {
                @Override public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
                    if (req.getDispatcherType() == jakarta.servlet.DispatcherType.ASYNC) return true; // already checked when it began
                    String token = null;
                    if (req.getCookies() != null) for (Cookie c : req.getCookies()) if (COOKIE.equals(c.getName())) token = c.getValue();
                    if (!admin.signedIn(token)) throw new PortalService.Denied("Sign in to continue.");
                    return true;
                }
            }).addPathPatterns("/api/**").excludePathPatterns("/api/portal/**", "/api/admin/**");
        }
    }

    public static class Credentials { public String username; public String password; public String newPassword; }

    @RestController
    @RequestMapping("/api/admin")
    public static class AdminController {
        private final AdminService service;
        public AdminController(AdminService service) { this.service = service; }

        private static ResponseEntity<Map<String, Object>> cookie(String value, Duration age, HttpServletRequest req) {
            ResponseCookie c = ResponseCookie.from(COOKIE, value).httpOnly(true).sameSite("Strict").secure(req.isSecure()).path("/api").maxAge(age).build();
            return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, c.toString()).body(Map.of("ok", true));
        }

        @GetMapping("/status") public Map<String, Object> status(@CookieValue(name = COOKIE, required = false) String t) { return service.status(t); }

        @PostMapping("/setup") public ResponseEntity<Map<String, Object>> setUp(@RequestBody Credentials c, HttpServletRequest req) {
            return cookie(service.setUp(c.username, c.password), AdminService.SESSION, req);
        }

        @PostMapping("/login") public ResponseEntity<Map<String, Object>> login(@RequestBody Credentials c, HttpServletRequest req) {
            return cookie(service.login(c.username, c.password), AdminService.SESSION, req);
        }

        @PostMapping("/password") public ResponseEntity<Map<String, Object>> password(@CookieValue(name = COOKIE, required = false) String t, @RequestBody Credentials c, HttpServletRequest req) {
            return cookie(service.changePassword(t, c.password, c.newPassword), AdminService.SESSION, req);
        }

        @PostMapping("/logout") public ResponseEntity<Map<String, Object>> logout(@CookieValue(name = COOKIE, required = false) String t, HttpServletRequest req) {
            service.logout(t);
            return cookie("", Duration.ZERO, req);
        }
    }
}
