package com.example.payroll.repo;

import com.example.payroll.model.Employee;
import org.springframework.data.mongodb.repository.MongoRepository;
import java.util.List;
import java.util.Optional;

public interface EmployeeRepository extends MongoRepository<Employee, Long> {
    List<Employee> findAllByOrderByIdAsc();
    List<Employee> findAllByWorkEmailIgnoreCase(String workEmail);
    Optional<Employee> findByCodeIgnoreCase(String code);
}
