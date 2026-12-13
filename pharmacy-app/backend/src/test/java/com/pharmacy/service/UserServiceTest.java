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
import com.pharmacy.web.Dto.UserRoleRequest;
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

    @Test
    void deactivatesNonAdminAccountAndAuditsChange() {
        User user = User.builder().id("user-2").username("staff").roles(Set.of("PHARMACIST"))
                .active(true).build();
        when(users.findById("user-2")).thenReturn(java.util.Optional.of(user));
        when(users.save(user)).thenReturn(user);

        service.setActive("user-2", false, "admin");

        assertEquals(false, user.isActive());
        verify(audit).log("USER_DEACTIVATED", "User", "user-2", "staff");
    }

    @Test
    void preventsDeactivatingTheOnlyActiveAdmin() {
        User admin = User.builder().id("admin-1").username("owner").roles(Set.of("ADMIN")).active(true).build();
        when(users.findById("admin-1")).thenReturn(java.util.Optional.of(admin));
        when(users.findAll()).thenReturn(java.util.List.of(admin));

        assertThrows(ApiException.class, () -> service.setActive("admin-1", false, "other-admin"));
    }

    @Test
    void changesRoleAndRequiresRegistrationForPharmacists() {
        User user = User.builder().id("user-2").username("staff").roles(Set.of("ADMIN")).active(true).build();
        when(users.findById("user-2")).thenReturn(java.util.Optional.of(user));
        when(users.findAll()).thenReturn(java.util.List.of(user,
                User.builder().id("admin-2").username("owner").roles(Set.of("ADMIN")).active(true).build()));
        when(users.save(user)).thenReturn(user);

        assertThrows(ApiException.class, () -> service.setRole("user-2",
                new UserRoleRequest("PHARMACIST", " "), "owner"));

        service.setRole("user-2", new UserRoleRequest("PHARMACIST", "REG-123"), "owner");

        assertEquals(Set.of("PHARMACIST"), user.getRoles());
        assertEquals("REG-123", user.getPharmacistRegNo());
        verify(audit).log("USER_ROLE_CHANGED", "User", "user-2", "staff: ADMIN -> PHARMACIST");
    }
}
