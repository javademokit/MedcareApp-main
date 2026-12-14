package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.pharmacy.model.Supplier;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.SupplierRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SupplierServiceTest {
    @Mock private SupplierRepository suppliers;
    @Mock private AuditService audit;
    @InjectMocks private SupplierService service;

    @Test
    void savesPanInUppercase() {
        when(suppliers.findAll()).thenReturn(List.of());
        when(suppliers.save(any(Supplier.class))).thenAnswer(call -> call.getArgument(0));
        SupplierRequest request = new SupplierRequest("Example Distributor", "29ABCDE1234F1Z5",
                "KA-861-249970", null, "8095042235", "Bengaluru", false, "abcde1234f");

        Supplier saved = service.create(request, false);

        assertEquals("ABCDE1234F", saved.getPanCardNo());
    }
}
