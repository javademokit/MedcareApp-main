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
import com.pharmacy.repo.Repos.BranchRepository;
import com.pharmacy.repo.Repos.PharmacySettingsRepository;
import com.pharmacy.repo.Repos.UserRepository;
import com.pharmacy.web.Dto.BranchRequest;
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
                "Whitefield\n560049", "KA -861-249970", "29BXBPR6933E1Z2", "shop@example.com"), "admin");

        assertEquals("Whitefield Shop", result.branchName());
        assertEquals("Whitefield\n560049", result.pharmacyAddress());
        assertEquals("shop@example.com", result.email());
        verify(users).findAll();
        verify(mongo).updateMulti(any(Query.class), any(Update.class), eq(Batch.class));
        verify(audit).log("BRANCH_CREATED", "Branch", "branch-1", "Whitefield Shop");
    }

    @Test
    void rejectsInvalidBranchLicenceBeforeSaving() {
        assertThrows(ApiException.class, () -> service.create(new BranchRequest("Main", "Sri Sai Pharma",
                "Whitefield 560049", "x", "29BXBPR6933E1Z2", null), "admin"));
    }
}
