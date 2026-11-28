package com.example.payroll.repo;

import com.example.payroll.model.OvertimeAllowanceSetting;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface OvertimeAllowanceSettingRepository extends MongoRepository<OvertimeAllowanceSetting, String> {
    Optional<OvertimeAllowanceSetting> findByEmployeeRoleIgnoreCase(String employeeRole);
    List<OvertimeAllowanceSetting> findAllByOrderByEmployeeRoleAsc();
}
