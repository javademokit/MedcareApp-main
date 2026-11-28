package com.example.payroll.repo;

import com.example.payroll.model.OvertimeRequest;
import com.example.payroll.model.OvertimeStatus;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface OvertimeRequestRepository extends MongoRepository<OvertimeRequest, String> {
    List<OvertimeRequest> findByEmployeeIdOrderByRequestedAtDesc(Long employeeId);
    List<OvertimeRequest> findAllByOrderByRequestedAtDesc();
    boolean existsByEmployeeIdAndOvertimeDateAndStatusIn(Long employeeId, LocalDate overtimeDate,
                                                         Collection<OvertimeStatus> statuses);
    List<OvertimeRequest> findByOvertimeDateBetweenAndStatusAndIncludeInPayrollTrueOrderByOvertimeDateAsc(
            LocalDate from, LocalDate to, OvertimeStatus status);
}
