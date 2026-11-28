package com.example.payroll.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.security.MessageDigest;
import java.util.stream.Collectors;

@Service
public class PayrollSessionAccessService {
    private static final String ROLES_ATTRIBUTE = PayrollSessionAccessService.class.getName() + ".roles";
    private static final String ACCOUNT_ATTRIBUTE = PayrollSessionAccessService.class.getName() + ".account";
    private static final Set<String> PAYROLL_ROLES =
            Set.of("SUPER_ADMIN", "HOSPITAL_ADMIN", "CLINIC_ADMIN", "HR", "FINANCE");
    private static final Set<String> HR_ROLES =
            Set.of("SUPER_ADMIN", "HOSPITAL_ADMIN", "CLINIC_ADMIN", "HR");
    private static final Set<String> OVERTIME_EMPLOYEE_ROLES = Set.of(
            "DOCTOR", "NURSE", "HEAD_NURSE", "RECEPTIONIST", "CRM_EXECUTIVE", "BILLING_EXECUTIVE",
            "FINANCE", "HR", "PHARMACIST", "LAB_TECHNICIAN");
    private static final Set<String> OVERTIME_REVIEW_ROLES =
            Set.of("SUPER_ADMIN", "HOSPITAL_ADMIN", "CLINIC_ADMIN", "HR", "CRM_EXECUTIVE", "FINANCE");

    private final RestClient.Builder restClientBuilder;

    @Value("${medcare.auth-api-base-url:http://localhost:7771/api}")
    private String authApiBaseUrl;

    public PayrollSessionAccessService(RestClient.Builder restClientBuilder) {
        this.restClientBuilder = restClientBuilder;
    }

    public Set<String> authorizePayroll(HttpServletRequest request) {
        Object existing = request.getAttribute(ROLES_ATTRIBUTE);
        if (existing instanceof Set<?> roles && roles.stream().allMatch(String.class::isInstance)) {
            return roles.stream().map(String.class::cast).collect(Collectors.toUnmodifiableSet());
        }

        Map<String, Object> account = authenticatedAccount(request);
        Set<String> roles = readRoles(account);
        if (roles.stream().noneMatch(PAYROLL_ROLES::contains)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account cannot access payroll employee records");
        }
        request.setAttribute(ROLES_ATTRIBUTE, roles);
        return roles;
    }

    public String requireDoctorPayslipAccess(HttpServletRequest request) {
        return requireDoctorAccess(request, "Doctor access is required for this payslip");
    }

    public String requireDoctorAccess(HttpServletRequest request) {
        return requireDoctorAccess(request, "Doctor access is required");
    }

    public String requireEmployeeCode(HttpServletRequest request) {
        Map<String, Object> account = authenticatedAccount(request);
        Set<String> roles = readRoles(account);
        if (roles.stream().noneMatch(Set.of("DOCTOR", "NURSE", "HEAD_NURSE")::contains)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Staff access is required");
        }
        Object employeeCode = account.get("employeeCode");
        if (!(employeeCode instanceof String code) || code.isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The signed-in staff account is not linked to a Payroll employee");
        }
        return code.trim();
    }

    public String requireOvertimeEmployeeCode(HttpServletRequest request) {
        Map<String, Object> account = authenticatedAccount(request);
        Set<String> roles = readRoles(account);
        if (roles.stream().noneMatch(OVERTIME_EMPLOYEE_ROLES::contains)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Employee access is required");
        }
        Object employeeCode = account.get("employeeCode");
        if (!(employeeCode instanceof String code) || code.isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The signed-in staff account is not linked to a Payroll employee");
        }
        return code.trim();
    }

    private String requireDoctorAccess(HttpServletRequest request, String forbiddenMessage) {
        Map<String, Object> account = authenticatedAccount(request);
        Set<String> roles = readRoles(account);
        if (!roles.contains("DOCTOR")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbiddenMessage);
        }
        Object email = account.get("emailId");
        if (!(email instanceof String emailAddress) || emailAddress.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "The signed-in doctor account has no email address");
        }
        return emailAddress.trim();
    }

    private Map<String, Object> authenticatedAccount(HttpServletRequest request) {
        Object existing = request.getAttribute(ACCOUNT_ATTRIBUTE);
        if (existing instanceof Map<?, ?> account) {
            @SuppressWarnings("unchecked")
            Map<String, Object> typedAccount = (Map<String, Object>) account;
            return typedAccount;
        }

        String cookie = request.getHeader(HttpHeaders.COOKIE);
        if (cookie == null || cookie.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in to access employee records");
        }

        Map<String, Object> account;
        try {
            account = restClientBuilder.build()
                    .get()
                    .uri(authApiBaseUrl.replaceAll("/+$", "") + "/users/me")
                    .header(HttpHeaders.COOKIE, cookie)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
        } catch (HttpClientErrorException exception) {
            if (exception.getStatusCode().value() == 401 || exception.getStatusCode().value() == 403) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Your hospital session has expired");
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not verify the hospital session");
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not verify the hospital session");
        }
        if (account == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "The hospital session has no account details");
        }
        request.setAttribute(ACCOUNT_ATTRIBUTE, account);
        return account;
    }

    public void requireHrAccess(HttpServletRequest request) {
        if (!hasHrRole(request)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "HR or hospital administrator access is required");
        }
    }

    public boolean hasHrRole(HttpServletRequest request) {
        return readRoles(authenticatedAccount(request)).stream().anyMatch(HR_ROLES::contains);
    }

    public String requireHrEmail(HttpServletRequest request) {
        requireHrAccess(request);
        Object email = authenticatedAccount(request).get("emailId");
        return email instanceof String emailAddress && !emailAddress.isBlank()
                ? emailAddress.trim()
                : "Payroll administrator";
    }

    public void requireOvertimeReviewAccess(HttpServletRequest request) {
        if (readRoles(authenticatedAccount(request)).stream().noneMatch(OVERTIME_REVIEW_ROLES::contains)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Payroll, CRM, or HR reviewer access is required");
        }
    }

    public String requireOvertimeReviewerEmail(HttpServletRequest request) {
        requireOvertimeReviewAccess(request);
        Object email = authenticatedAccount(request).get("emailId");
        return email instanceof String emailAddress && !emailAddress.isBlank()
                ? emailAddress.trim()
                : "Payroll reviewer";
    }

    public void requireCsrfToken(HttpServletRequest request) {
        String header = request.getHeader("X-XSRF-TOKEN");
        String cookie = null;
        if (request.getCookies() != null) {
            for (var item : request.getCookies()) {
                if ("XSRF-TOKEN".equals(item.getName())) {
                    cookie = item.getValue();
                    break;
                }
            }
        }
        if (header == null || cookie == null || header.isBlank()
                || !MessageDigest.isEqual(header.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                cookie.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "A valid request security token is required");
        }
    }

    public boolean isWriteRequest(HttpServletRequest request) {
        return Set.of("POST", "PUT", "PATCH", "DELETE").contains(request.getMethod().toUpperCase(Locale.ROOT));
    }

    private Set<String> readRoles(Map<String, Object> account) {
        if (account == null || !(account.get("roles") instanceof List<?> roleValues)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "The hospital session has no assigned roles");
        }
        Set<String> roles = new LinkedHashSet<>();
        for (Object roleValue : roleValues) {
            if (roleValue != null) {
                roles.add(roleValue.toString().trim().toUpperCase(Locale.ROOT).replaceFirst("^ROLE_", ""));
            }
        }
        return roles;
    }
}
