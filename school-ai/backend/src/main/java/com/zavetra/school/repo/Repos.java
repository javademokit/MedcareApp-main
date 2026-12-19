package com.zavetra.school.repo;

import com.zavetra.school.model.AttendanceRecord;
import com.zavetra.school.model.FeeRecord;
import com.zavetra.school.model.Mark;
import com.zavetra.school.model.Student;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;

public final class Repos {
    private Repos() {}

    public interface StudentRepository extends MongoRepository<Student, String> {
    }

    public interface AttendanceRepository extends MongoRepository<AttendanceRecord, String> {
        List<AttendanceRecord> findByDate(String date);
        List<AttendanceRecord> findByDateGreaterThanEqual(String date);
    }

    public interface FeeRepository extends MongoRepository<FeeRecord, String> {
        List<FeeRecord> findByStudentId(String studentId);
    }

    public interface MarkRepository extends MongoRepository<Mark, String> {
        List<Mark> findByExam(String exam);
        List<Mark> findByStudentId(String studentId);
    }
}
