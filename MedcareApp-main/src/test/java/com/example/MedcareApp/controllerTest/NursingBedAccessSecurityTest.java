package com.example.MedcareApp.controllerTest;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.MedcareApp.Controller.NursingController;
import com.example.MedcareApp.Entity.nursing.WardBed;
import com.example.MedcareApp.Entity.user;
import com.example.MedcareApp.Interafce.PatientRepository;
import com.example.MedcareApp.Interafce.UserRepository;
import com.example.MedcareApp.config.SecurityConfiguration;
import com.example.MedcareApp.services.NursingService;
import com.example.MedcareApp.services.UserService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(NursingController.class)
@Import(SecurityConfiguration.class)
class NursingBedAccessSecurityTest {
    @Autowired private MockMvc mockMvc;
    @MockBean private NursingService nursingService;
    @MockBean private UserRepository userRepository;
    @MockBean private PatientRepository patientRepository;
    @MockBean private UserService userService;

    @Test
    @WithMockUser(username = "crm@example.test", roles = "CRM_EXECUTIVE")
    void crmExecutiveCanReadAndManageBedsAsAllowedByTheWardDashboard() throws Exception {
        user account = new user();
        account.setId("crm-account");
        when(userRepository.findAllByEmailIdIgnoreCase("crm@example.test")).thenReturn(List.of(account));
        when(nursingService.getBedHistory("bed-1", "crm-account")).thenReturn(List.of());
        when(nursingService.updateBedStatus("ward-1", "bed-1", "RESERVED", "", "2026-12-01T10:00:00Z",
                "crm@example.test")).thenReturn(new WardBed());
        when(nursingService.completeBedCleaning("bed-1", "crm@example.test")).thenReturn(new WardBed());

        mockMvc.perform(get("/api/nursing/beds/bed-1/history"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/nursing/wards/ward-1/beds/bed-1")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESERVED\",\"reason\":\"\",\"holdUntil\":\"2026-12-01T10:00:00Z\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/nursing/beds/bed-1/cleaning-complete").with(csrf()))
                .andExpect(status().isOk());

        verify(nursingService).updateBedStatus("ward-1", "bed-1", "RESERVED", "", "2026-12-01T10:00:00Z",
                "crm@example.test");
        verify(nursingService).completeBedCleaning("bed-1", "crm@example.test");
    }
}
