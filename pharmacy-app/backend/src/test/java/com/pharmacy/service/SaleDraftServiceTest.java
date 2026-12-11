package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.SaleDraft;
import com.pharmacy.repo.Repos.SaleDraftRepository;
import com.pharmacy.web.Dto.SaleDraftItemRequest;
import com.pharmacy.web.Dto.SaleDraftRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SaleDraftServiceTest {
    @Mock private SaleDraftRepository drafts;

    @BeforeEach
    void setUp() {
        BranchContextTestSupport.setBranch("branch-1");
    }

    @AfterEach
    void tearDown() {
        BranchContextTestSupport.clear();
    }

    @Test
    void savesDraftUnderCurrentBranchAndOwner() {
        when(drafts.save(any(SaleDraft.class))).thenAnswer(invocation -> {
            SaleDraft draft = invocation.getArgument(0);
            draft.setId("draft-1");
            return draft;
        });

        var response = new SaleDraftService(drafts).create(request(), "cashier");

        ArgumentCaptor<SaleDraft> captor = ArgumentCaptor.forClass(SaleDraft.class);
        verify(drafts).save(captor.capture());
        assertEquals("branch-1", captor.getValue().getBranchId());
        assertEquals("cashier", captor.getValue().getCreatedBy());
        assertEquals("draft-1", response.id());
        assertEquals("Paracetamol", response.items().get(0).brandName());
        assertEquals(2, response.items().get(0).qty());
    }

    @Test
    void doesNotReturnDraftOwnedByAnotherUserOrBranch() {
        when(drafts.findByIdAndBranchIdAndCreatedBy("draft-1", "branch-1", "cashier"))
                .thenReturn(Optional.empty());

        assertThrows(ApiException.class, () -> new SaleDraftService(drafts).get("draft-1", "cashier"));
        verify(drafts).findByIdAndBranchIdAndCreatedBy("draft-1", "branch-1", "cashier");
    }

    private SaleDraftRequest request() {
        var item = new SaleDraftItemRequest("medicine-1", 2, "PACK", BigDecimal.ZERO, "0", null,
                "Paracetamol", "Paracetamol", "Tablet", "OTC", new BigDecimal("5"), 10, 100,
                new BigDecimal("50"), null, null);
        return new SaleDraftRequest("Customer", "9876543210", null, null, null, null, null,
                null, false, "CASH", List.of(item));
    }
}
