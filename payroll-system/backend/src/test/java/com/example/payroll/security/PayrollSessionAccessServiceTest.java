package com.example.payroll.security;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class PayrollSessionAccessServiceTest {
    @Test
    void resolvesEmailOnlyFromTheVerifiedDoctorSession() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        PayrollSessionAccessService access = new PayrollSessionAccessService(builder);
        ReflectionTestUtils.setField(access, "authApiBaseUrl", "http://medcare.test/api");
        server.expect(requestTo("http://medcare.test/api/users/me"))
                .andExpect(method(GET))
                .andExpect(header(HttpHeaders.COOKIE, "SESSION=doctor-session"))
                .andRespond(withSuccess("""
                        {"emailId":"doctor@example.test","roles":["DOCTOR"]}
                        """, MediaType.APPLICATION_JSON));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.COOKIE, "SESSION=doctor-session");

        assertEquals("doctor@example.test", access.requireDoctorPayslipAccess(request));
        server.verify();
    }

    @Test
    void rejectsOtherHospitalRolesFromDoctorPayslipEndpoint() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        PayrollSessionAccessService access = new PayrollSessionAccessService(builder);
        ReflectionTestUtils.setField(access, "authApiBaseUrl", "http://medcare.test/api");
        server.expect(requestTo("http://medcare.test/api/users/me"))
                .andRespond(withSuccess("""
                        {"emailId":"hr@example.test","roles":["HR"]}
                        """, MediaType.APPLICATION_JSON));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.COOKIE, "SESSION=hr-session");

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> access.requireDoctorPayslipAccess(request));

        assertEquals(403, error.getStatusCode().value());
        server.verify();
    }

    @Test
    void requiresAnEmployeeCodeForStaffShiftAttendance() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        PayrollSessionAccessService access = new PayrollSessionAccessService(builder);
        ReflectionTestUtils.setField(access, "authApiBaseUrl", "http://medcare.test/api");
        server.expect(requestTo("http://medcare.test/api/users/me"))
                .andRespond(withSuccess("""
                        {"employeeCode":"DOC-42","roles":["DOCTOR"]}
                        """, MediaType.APPLICATION_JSON));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.COOKIE, "SESSION=doctor-session");

        assertEquals("DOC-42", access.requireEmployeeCode(request));
        server.verify();
    }
}
