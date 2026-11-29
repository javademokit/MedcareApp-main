package com.example.MedcareApp.Interafce;

import com.example.MedcareApp.Entity.Consultation;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ConsultationRepository extends MongoRepository<Consultation, String> {
    List<Consultation> findAllByPatientIdOrderByCreatedAtDesc(String patientId);
    List<Consultation> findAllByDoctorIdOrderByCreatedAtDesc(String doctorId);
    Optional<Consultation> findFirstByAppointmentIdAndDoctorIdAndStatus(
            String appointmentId, String doctorId, String status);
    boolean existsByAppointmentId(String appointmentId);
}
