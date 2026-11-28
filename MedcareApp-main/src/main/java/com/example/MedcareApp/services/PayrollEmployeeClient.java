package com.example.MedcareApp.services;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PayrollEmployeeClient {
    private final RestClient.Builder restClientBuilder;

    @Value("${payroll.api-base-url:http://localhost:8080/api}")
    private String payrollApiBaseUrl;

    public PayrollEmployeeClient(RestClient.Builder restClientBuilder) {
        this.restClientBuilder = restClientBuilder;
    }

    public PayrollDoctorEmployee requireDoctor(String employeeCode, String sessionCookie) {
        if (!StringUtils.hasText(employeeCode)
                || !employeeCode.trim().matches("[A-Za-z0-9][A-Za-z0-9_-]{0,39}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a valid payroll employee ID");
        }
        if (!StringUtils.hasText(sessionCookie)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in to verify the payroll employee");
        }

        List<Map<String, Object>> employees;
        try {
            employees = restClientBuilder.build().get()
                    .uri(payrollApiBaseUrl.replaceAll("/+$", "") + "/employees")
                    .header(HttpHeaders.COOKIE, sessionCookie)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
        } catch (HttpClientErrorException exception) {
            if (exception.getStatusCode().value() == 401 || exception.getStatusCode().value() == 403) {
                throw new ResponseStatusException(exception.getStatusCode(),
                        "Your account cannot access payroll employee records");
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Could not verify the payroll employee");
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Could not verify the payroll employee");
        }
        if (employees == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Payroll returned no employee records");
        }

        List<Map<String, Object>> matches = employees.stream()
                .filter(employee -> employeeCode.trim().equalsIgnoreCase(text(employee.get("code"))))
                .toList();
        if (matches.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "The selected payroll employee ID was not found");
        }
        if (matches.size() != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The selected payroll employee ID is not unique");
        }

        Map<String, Object> match = matches.get(0);
        String role = text(match.get("role"));
        String normalizedRole = role == null ? "" : role.trim().toLowerCase(Locale.ROOT);
        if (!List.of("doctor", "md / consultant").contains(normalizedRole)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Select a doctor employee from Payroll Desk");
        }
        String name = text(match.get("name"));
        if (!StringUtils.hasText(name)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The selected payroll employee has no name");
        }
        return new PayrollDoctorEmployee(text(match.get("code")), name,
                text(match.get("department")), text(match.get("phone")));
    }

    private static String text(Object value) {
        return value instanceof String text ? text : null;
    }

    public record PayrollDoctorEmployee(String code, String name, String department, String phone) {
        public PayrollDoctorEmployee {
            Objects.requireNonNull(code);
            Objects.requireNonNull(name);
        }
    }
}
