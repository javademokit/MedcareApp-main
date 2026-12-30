package com.zavetra.school.repo;

import com.zavetra.school.model.AdminAccount;
import com.zavetra.school.model.AdminSession;
import com.zavetra.school.model.AttendanceRecord;
import com.zavetra.school.model.Payment;
import com.zavetra.school.model.FeePlan;
import com.zavetra.school.model.FeeAccount;
import com.zavetra.school.model.Counter;
import com.zavetra.school.model.ClassFees;
import com.zavetra.school.model.Application;
import com.zavetra.school.model.FeeRecord;
import com.zavetra.school.model.FeeClaim;
import com.zavetra.school.model.PortalAccess;
import com.zavetra.school.model.PortalSession;
import com.zavetra.school.model.Mark;
import com.zavetra.school.model.Registration;
import com.zavetra.school.model.ResultSheet;
import com.zavetra.school.model.SalarySlip;
import com.zavetra.school.model.SchoolSettings;
import com.zavetra.school.model.Staff;
import com.zavetra.school.model.StaffAttendance;
import com.zavetra.school.model.Student;
import com.zavetra.school.model.SubjectPlan;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

public final class Repos {
    private Repos() {}

    public interface StudentRepository extends MongoRepository<Student, String> {
        List<Student> findByAdmissionNoIgnoreCase(String admissionNo);
    }

    public interface AttendanceRepository extends MongoRepository<AttendanceRecord, String> {
        List<AttendanceRecord> findByDate(String date);
        List<AttendanceRecord> findByDateGreaterThanEqual(String date);
        @Query("{ 'studentId': { '$in': ?0 }, 'date': { '$gte': ?1, '$lte': ?2 } }")
        List<AttendanceRecord> findForStudents(Collection<String> studentIds, String from, String to);
    }

    public interface FeeRepository extends MongoRepository<FeeRecord, String> {
        List<FeeRecord> findByStudentId(String studentId);
        List<FeeRecord> findByYear(String year);
    }

    public interface MarkRepository extends MongoRepository<Mark, String> {
        List<Mark> findByExam(String exam);
        List<Mark> findByStudentId(String studentId);
        List<Mark> findByExamAndStudentIdIn(String exam, Collection<String> studentIds);
        boolean existsByExamAndStudentId(String exam, String studentId);
    }

    public interface RegistrationRepository extends MongoRepository<Registration, String> {
        List<Registration> findByYear(String year);
        List<Registration> findByYearAndSemester(String year, int semester);
        List<Registration> findByYearAndSemesterAndClassName(String year, int semester, String className);
        List<Registration> findByYearAndSemesterAndClassNameAndSection(String year, int semester, String className, String section);
        List<Registration> findByStudentId(String studentId);
    }

    public interface SubjectPlanRepository extends MongoRepository<SubjectPlan, String> {
        List<SubjectPlan> findByYear(String year);
    }

    public interface ResultSheetRepository extends MongoRepository<ResultSheet, String> {
        List<ResultSheet> findByYear(String year);
        List<ResultSheet> findByYearAndSemesterAndClassName(String year, int semester, String className);
    }

    public interface SettingsRepository extends MongoRepository<SchoolSettings, String> {
    }

    public interface FeePlanRepository extends MongoRepository<FeePlan, String> {
    }

    public interface ClassFeesRepository extends MongoRepository<ClassFees, String> {
        List<ClassFees> findByYear(String year);
    }

    public interface FeeAccountRepository extends MongoRepository<FeeAccount, String> {
        List<FeeAccount> findByYear(String year);
    }

    public interface PaymentRepository extends MongoRepository<Payment, String> {
        List<Payment> findByStudentId(String studentId);
        List<Payment> findByReference(String reference);
        List<Payment> findByApplicationId(String applicationId);
        boolean existsByStudentId(String studentId);
        @Query("{ 'date': { '$gte': ?0, '$lte': ?1 } }")
        List<Payment> findBetween(String from, String to);
        @Query("{ 'closedAt': { '$gte': ?0, '$lte': ?1 } }")
        List<Payment> findClosedBetween(String from, String to);
        List<Payment> findByClearancePendingTrue();
    }

    public interface ApplicationRepository extends MongoRepository<Application, String> {
        List<Application> findByYear(String year);
    }

    public interface StaffRepository extends MongoRepository<Staff, String> {
        List<Staff> findByStaffNoIgnoreCase(String staffNo);
    }

    public interface StaffAttendanceRepository extends MongoRepository<StaffAttendance, String> {
        List<StaffAttendance> findByDate(String date);
        @Query("{ 'date': { '$gte': ?0, '$lte': ?1 } }")
        List<StaffAttendance> findBetween(String from, String to);
        void deleteByStaffId(String staffId);
    }

    public interface SalarySlipRepository extends MongoRepository<SalarySlip, String> {
        List<SalarySlip> findByMonth(String month);
        List<SalarySlip> findByStaffId(String staffId);
        void deleteByStaffId(String staffId);
    }

    public interface AdminAccountRepository extends MongoRepository<AdminAccount, String> {
    }

    public interface AdminSessionRepository extends MongoRepository<AdminSession, String> {
        void deleteByExpiresAtBefore(Instant time);
    }

    public interface PortalAccessRepository extends MongoRepository<PortalAccess, String> {
    }

    public interface PortalSessionRepository extends MongoRepository<PortalSession, String> {
        void deleteByStudentId(String studentId);
        void deleteByExpiresAtBefore(Instant time);
    }

    public interface FeeClaimRepository extends MongoRepository<FeeClaim, String> {
        List<FeeClaim> findByStudentId(String studentId);
        List<FeeClaim> findByReference(String reference);
        List<FeeClaim> findByStatus(String status);
        List<FeeClaim> findTop50ByStatusNotOrderByClosedAtDesc(String status);
    }

    public interface CounterRepository extends MongoRepository<Counter, String> {
    }
}
