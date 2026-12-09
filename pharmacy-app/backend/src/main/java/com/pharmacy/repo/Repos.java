package com.pharmacy.repo;

import com.pharmacy.model.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;

public final class Repos {
    private Repos() {}

    public interface UserRepository extends MongoRepository<User, String> {
        Optional<User> findByUsername(String username);
        Optional<User> findByUsernameIgnoreCase(String username);
        boolean existsByUsernameIgnoreCase(String username);
    }
    public interface BranchRepository extends MongoRepository<Branch, String> {}
    public interface MedicineRepository extends MongoRepository<Medicine, String> {}
    public interface BatchRepository extends MongoRepository<Batch, String> {
        Optional<Batch> findByMedicineIdAndBatchNo(String medicineId, String batchNo);
        Optional<Batch> findByBranchIdAndMedicineIdAndBatchNo(String branchId, String medicineId, String batchNo);
        boolean existsByBranchIdAndMedicineIdAndStatusAndExpiryDateGreaterThanAndQtyAvailableGreaterThan(
                String branchId, String medicineId, String status, LocalDate expiryDate, int qtyAvailable);
    }
    public interface SupplierRepository extends MongoRepository<Supplier, String> {}
    public interface PatientRepository extends MongoRepository<Patient, String> {
        Optional<Patient> findByPhone(String phone);
        Optional<Patient> findByBranchIdAndPhone(String branchId, String phone);
    }
    public interface GrnRepository extends MongoRepository<Grn, String> {
        boolean existsBySupplierIdAndSupplierInvoiceNo(String supplierId, String invoiceNo);
        List<Grn> findAllByOrderByCreatedAtDesc(Pageable p);
        List<Grn> findAllByBranchIdOrderByCreatedAtDesc(String branchId, Pageable p);
    }
    public interface SupplierPaymentRepository extends MongoRepository<SupplierPayment, String> {
        List<SupplierPayment> findAllByPurchaseIdOrderByPaymentDateAscCreatedAtAsc(String purchaseId);
        List<SupplierPayment> findAllBySupplierIdOrderByPaymentDateAscCreatedAtAsc(String supplierId);
    }
    public interface SaleRepository extends MongoRepository<Sale, String> {
        List<Sale> findAllByOrderByInvoiceDateDesc(Pageable p);
        List<Sale> findAllByBranchIdOrderByInvoiceDateDesc(String branchId, Pageable p);
        List<Sale> findAllByCreatedByAndPharmacistRegNo(String username, String pharmacistRegNo);
    }
    public interface StockRequestRepository extends MongoRepository<StockRequest, String> {
        List<StockRequest> findAllByOrderByRequestedAtDesc();
        List<StockRequest> findAllByBranchIdOrderByRequestedAtDesc(String branchId);
        List<StockRequest> findAllByRequestedByOrderByRequestedAtDesc(String username);
        List<StockRequest> findAllByBranchIdAndRequestedByOrderByRequestedAtDesc(String branchId, String username);
        boolean existsByMedicineIdAndStatusIn(String medicineId, Collection<String> statuses);
        boolean existsByMedicineNameIgnoreCaseAndStatusIn(String medicineName, Collection<String> statuses);
        boolean existsByBranchIdAndMedicineIdAndStatusIn(String branchId, String medicineId, Collection<String> statuses);
        boolean existsByBranchIdAndMedicineNameIgnoreCaseAndStatusIn(String branchId, String medicineName, Collection<String> statuses);
    }
    public interface MedicineOrderRepository extends MongoRepository<MedicineOrder, String> {
        List<MedicineOrder> findAllByBranchIdOrderByCreatedAtDesc(String branchId);
    }
    public interface PharmacySettingsRepository extends MongoRepository<PharmacySettings, String> {}
    public interface RegisterRepository extends MongoRepository<RegisterEntry, String> {
        List<RegisterEntry> findByRegisterAndAtBetweenOrderByAtAsc(String register, LocalDateTime from, LocalDateTime to);
        List<RegisterEntry> findByBranchIdAndRegisterAndAtBetweenOrderByAtAsc(
                String branchId, String register, LocalDateTime from, LocalDateTime to);
    }
    public interface AuditRepository extends MongoRepository<AuditLog, String> {
        List<AuditLog> findAllByOrderByAtDesc(Pageable p);
    }
}
