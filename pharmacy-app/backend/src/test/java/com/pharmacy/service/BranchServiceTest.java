package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Branch;
import com.pharmacy.model.Batch;
import com.pharmacy.model.User;
import com.pharmacy.repo.Repos.BranchRepository;
import com.pharmacy.repo.Repos.PharmacySettingsRepository;
import com.pharmacy.repo.Repos.UserRepository;
import com.pharmacy.web.Dto.BranchRequest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
class BranchServiceTest {
    @Mock private BranchRepository branches;
    @Mock private PharmacySettingsRepository settings;
    @Mock private UserRepository users;
    @Mock private MongoTemplate mongo;
    @Mock private AuditService audit;
    private BranchService service;

    @BeforeEach
    void setUp() {
        service = new BranchService(branches, settings, users, mongo, audit);
    }

    @Test
    void creatingFirstBranchMigratesLegacyRecordsToThatBranch() {
        when(branches.save(any(Branch.class))).thenAnswer(call -> {
            Branch branch = call.getArgument(0);
            branch.setId("branch-1");
            return branch;
        });
        when(branches.count()).thenReturn(1L);

        var result = service.create(new BranchRequest("  Whitefield   Shop ", "Sri Sai Pharma",
                "Whitefield\n560049", "KA -861-249970", "29BXBPR6933E1Z2", "shop@example.com",
                "KA-861-249970", "abcde1234f"), "admin");

        assertEquals("Whitefield Shop", result.branchName());
        assertEquals("Whitefield\n560049", result.pharmacyAddress());
        assertEquals("shop@example.com", result.email());
        assertEquals("KA-861-249970", result.pharmacistRegNo());
        assertEquals("ABCDE1234F", result.panCardNo());
        verify(users).findAll();
        verify(mongo).updateMulti(any(Query.class), any(Update.class), eq(Batch.class));
        verify(audit).log("BRANCH_CREATED", "Branch", "branch-1", "Whitefield Shop");
    }

    @Test
    void rejectsInvalidBranchLicenceBeforeSaving() {
        assertThrows(ApiException.class, () -> service.create(new BranchRequest("Main", "Sri Sai Pharma",
                "Whitefield 560049", "x", "29BXBPR6933E1Z2", null, "KA-861-249970"), "admin"));
    }

    @Test
    void rejectsMalformedBranchPan() {
        assertThrows(ApiException.class, () -> service.create(new BranchRequest("Main", "Sri Sai Pharma",
                "Whitefield 560049", "KA-861-249970", "29BXBPR6933E1Z2", null,
                "KA-861-249970", "not-a-pan"), "admin"));
    }

    @Test
    void requiresPharmacistRegistrationWhenCreatingBranch() {
        assertThrows(ApiException.class, () -> service.create(new BranchRequest("Main", "Sri Sai Pharma",
                "Whitefield 560049", "KA-861-249970", "29BXBPR6933E1Z2", null, "  "), "admin"));
    }

    @Test
    void fillsExistingBranchRegistrationFromItsSingleActivePharmacist() {
        Branch branch = Branch.builder().id("branch-1").build();
        User pharmacist = User.builder().branchId("branch-1").roles(Set.of("PHARMACIST"))
                .pharmacistRegNo("KA-861-249970").active(true).build();
        when(branches.findAll()).thenReturn(List.of(branch));
        when(users.findAll()).thenReturn(List.of(pharmacist));

        service.migrateExistingPharmacistRegistrations();

        assertEquals("KA-861-249970", branch.getPharmacistRegNo());
        verify(branches).save(branch);
    }

    @Test
    void leavesExistingBranchRegistrationBlankWhenPharmacistsDisagree() {
        Branch branch = Branch.builder().id("branch-1").build();
        User first = User.builder().branchId("branch-1").roles(Set.of("PHARMACIST"))
                .pharmacistRegNo("KA-111").active(true).build();
        User second = User.builder().branchId("branch-1").roles(Set.of("PHARMACIST"))
                .pharmacistRegNo("KA-222").active(true).build();
        when(branches.findAll()).thenReturn(List.of(branch));
        when(users.findAll()).thenReturn(List.of(first, second));

        service.migrateExistingPharmacistRegistrations();

        assertEquals(null, branch.getPharmacistRegNo());
    }
}
