package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.User;
import com.pharmacy.model.Branch;
import com.pharmacy.repo.Repos.BranchRepository;
import com.pharmacy.repo.Repos.UserRepository;
import com.pharmacy.web.Dto.UserCreateRequest;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {
    @Mock private UserRepository users;
    @Mock private BranchRepository branches;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private AuditService audit;
    private UserService service;

    @BeforeEach
    void setUp() {
        service = new UserService(users, branches, passwordEncoder, audit);
    }

    @Test
    void createsAdminWithNormalizedUsernameAndEncodedPassword() {
        when(branches.findById("branch-1")).thenReturn(java.util.Optional.of(
                Branch.builder().id("branch-1").branchName("Main").active(true).build()));
        when(users.existsByUsernameIgnoreCase("newadmin")).thenReturn(false);
        when(passwordEncoder.encode("securepass")).thenReturn("hashed-password");
        when(users.save(any(User.class))).thenAnswer(call -> {
            User saved = call.getArgument(0);
            saved.setId("user-1");
            return saved;
        });

        service.create(new UserCreateRequest(" NewAdmin ", "securepass", "New Admin", "ADMIN", null, "branch-1"));

        ArgumentCaptor<User> user = ArgumentCaptor.forClass(User.class);
        verify(users).save(user.capture());
        assertEquals("newadmin", user.getValue().getUsername());
        assertEquals("hashed-password", user.getValue().getPasswordHash());
        assertEquals(Set.of("ADMIN"), user.getValue().getRoles());
        assertEquals("branch-1", user.getValue().getBranchId());
        assertEquals(null, user.getValue().getPharmacistRegNo());
        verify(audit).log("USER_CREATED", "User", "user-1", "newadmin (ADMIN)");
    }

    @Test
    void pharmacistMustHaveRegistrationNumber() {
        assertThrows(ApiException.class, () -> service.create(
                new UserCreateRequest("pharmacist2", "securepass", "New Pharmacist", "PHARMACIST", "  ", "branch-1")));
    }

    @Test
    void rejectsDuplicateUsernamesWithoutSaving() {
        when(users.existsByUsernameIgnoreCase("existing")).thenReturn(true);

        assertThrows(ApiException.class, () -> service.create(
                new UserCreateRequest("Existing", "securepass", "Existing User", "ADMIN", null, "branch-1")));
    }
}
