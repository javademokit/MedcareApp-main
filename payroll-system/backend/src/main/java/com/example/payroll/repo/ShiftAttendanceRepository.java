package com.example.payroll.repo;

import com.example.payroll.model.ShiftAttendance;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.time.LocalDate;
import java.util.List;

public interface ShiftAttendanceRepository extends MongoRepository<ShiftAttendance, String> {
    List<ShiftAttendance> findByWorkDateBetweenOrderByWorkDateAscScheduledStartAsc(
            LocalDate firstDate, LocalDate lastDate);
    List<ShiftAttendance> findByEmployeeCodeOrderByWorkDateAscScheduledStartAsc(String employeeCode);
    List<ShiftAttendance> findByEmployeeCodeAndWorkDate(String employeeCode, LocalDate workDate);
}
