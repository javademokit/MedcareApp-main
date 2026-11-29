package com.example.MedcareApp.web;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record PatientRegistrationRequest(
        @NotBlank @Size(max = 150) String patientName,
        @Pattern(regexp = "^$|[0-9]{1,3}") String patientAge,
        @PastOrPresent LocalDate dateOfBirth,
        @Size(max = 32) String gender,
        @Email @Size(max = 254) String patientEmailId,
        @NotBlank @Size(max = 30) String patientmobileNo,
        @Size(max = 500) String patientAddress) {
}
