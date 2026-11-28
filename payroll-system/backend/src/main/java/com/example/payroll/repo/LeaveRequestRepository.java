package com.example.payroll.repo;

import com.example.payroll.model.LeaveRequest;
import com.example.payroll.model.LeaveStatus;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.time.LocalDate;
import java.util.List;

public interface LeaveRequestRepository extends MongoRepository<LeaveRequest, String> {
    List<LeaveRequest> findByEmployeeIdOrderByRequestedAtDesc(Long employeeId);
    List<LeaveRequest> findAllByOrderByRequestedAtDesc();
    boolean existsByEmployeeIdAndStatusAndFromDateLessThanEqualAndToDateGreaterThanEqual(
            Long employeeId, LeaveStatus status, LocalDate date, LocalDate sameDate);
}
