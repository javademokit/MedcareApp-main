package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Branch;
import com.pharmacy.model.User;
import com.pharmacy.repo.Repos.BranchRepository;
import com.pharmacy.repo.Repos.UserRepository;
import com.pharmacy.web.Dto.UserCreateRequest;
import com.pharmacy.web.Dto.UserActiveRequest;
import com.pharmacy.web.Dto.UserRoleRequest;
import com.pharmacy.web.Dto.UserResponse;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UserService {
    private static final Set<String> ALLOWED_ROLES = Set.of("ADMIN", "PHARMACIST");

    private final UserRepository users;
    private final BranchRepository branches;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;

    public List<UserResponse> list() {
        return users.findAll().stream().map(this::toResponse)
                .sorted(Comparator.comparing(UserResponse::username)).toList();
    }

    public UserResponse create(UserCreateRequest request) {
        String username = request.username().trim().toLowerCase(Locale.ROOT);
        String fullName = request.fullName().trim();
        String role = request.role().trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_ROLES.contains(role)) throw ApiException.bad("Only Admin and Pharmacist accounts can be created");

        String pharmacistRegNo = request.pharmacistRegNo() == null ? "" : request.pharmacistRegNo().trim();
        if ("PHARMACIST".equals(role) && pharmacistRegNo.isBlank())
            throw ApiException.bad("Pharmacist registration number is required");
        if (users.existsByUsernameIgnoreCase(username)) throw ApiException.conflict("Username is already in use");

        Branch branch = branches.findById(request.branchId()).filter(Branch::isActive)
                .orElseThrow(() -> ApiException.bad("Select an active pharmacy branch."));
        String photo = request.profilePhoto() == null ? "" : request.profilePhoto().trim();
        if (!photo.isEmpty() && !photo.matches("(?s)data:image/(png|jpeg|webp);base64,[A-Za-z0-9+/=]+"))
            throw ApiException.bad("Profile picture must be a PNG, JPG or WebP image.");
        User user = User.builder().username(username).fullName(fullName).profilePhoto(photo.isEmpty() ? null : photo)
                .passwordHash(passwordEncoder.encode(request.password())).roles(Set.of(role))
                .branchId(branch.getId())
                .pharmacistRegNo("PHARMACIST".equals(role) ? pharmacistRegNo : null).active(true).build();
        User saved;
        try {
            saved = users.save(user);
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("Username is already in use");
        }

        audit.log("USER_CREATED", "User", saved.getId(), username + " (" + role + ")");
        return toResponse(saved);
    }

    public UserResponse setActive(String id, boolean active, String actor) {
        User user = users.findById(id).orElseThrow(() -> ApiException.notFound("User account not found."));
        rejectSelfChange(user, actor);
        if (!active && user.isActive() && hasRole(user, "ADMIN")) {
            requireAnotherActiveAdmin(user);
        }
        if (user.isActive() != active) {
            user.setActive(active);
            users.save(user);
            audit.log(active ? "USER_ACTIVATED" : "USER_DEACTIVATED", "User", user.getId(),
                    user.getUsername());
        }
        return toResponse(user);
    }

    public UserResponse setRole(String id, UserRoleRequest request, String actor) {
        User user = users.findById(id).orElseThrow(() -> ApiException.notFound("User account not found."));
        rejectSelfChange(user, actor);
        String role = request.role().trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_ROLES.contains(role)) throw ApiException.bad("Only Admin and Pharmacist roles can be assigned.");
        String pharmacistRegNo = request.pharmacistRegNo() == null ? "" : request.pharmacistRegNo().trim();
        if ("PHARMACIST".equals(role) && pharmacistRegNo.isBlank()) {
            throw ApiException.bad("Pharmacist registration number is required.");
        }

        String currentRole = user.getRoles() == null || user.getRoles().isEmpty()
                ? "" : user.getRoles().iterator().next();
        if (user.isActive() && "ADMIN".equals(currentRole) && !"ADMIN".equals(role)) {
            requireAnotherActiveAdmin(user);
        }
        boolean pharmacistRegChanged = "PHARMACIST".equals(role)
                ? !pharmacistRegNo.equals(user.getPharmacistRegNo())
                : user.getPharmacistRegNo() != null;
        if (!role.equals(currentRole) || pharmacistRegChanged) {
            user.setRoles(Set.of(role));
            user.setPharmacistRegNo("PHARMACIST".equals(role) ? pharmacistRegNo : null);
            users.save(user);
            audit.log("USER_ROLE_CHANGED", "User", user.getId(), user.getUsername() + ": "
                    + (currentRole.isBlank() ? "none" : currentRole) + " -> " + role);
        }
        return toResponse(user);
    }

    private void rejectSelfChange(User user, String actor) {
        if (user.getUsername() != null && user.getUsername().equalsIgnoreCase(actor)) {
            throw ApiException.bad("You cannot change your own account status or role.");
        }
    }

    private void requireAnotherActiveAdmin(User user) {
        boolean anotherActiveAdmin = users.findAll().stream()
                .anyMatch(candidate -> !user.getId().equals(candidate.getId())
                        && candidate.isActive() && hasRole(candidate, "ADMIN"));
        if (!anotherActiveAdmin) {
            throw ApiException.conflict("At least one active Admin account must remain.");
        }
    }

    private static boolean hasRole(User user, String role) {
        return user.getRoles() != null && user.getRoles().contains(role);
    }

    private UserResponse toResponse(User user) {
        List<String> roles = user.getRoles() == null ? List.of() : user.getRoles().stream().sorted().toList();
        String branchName = user.getBranchId() == null ? null : branches.findById(user.getBranchId())
                .map(Branch::getBranchName).orElse(null);
        return new UserResponse(user.getId(), user.getUsername(), user.getFullName(), roles,
                user.getPharmacistRegNo(), user.isActive(), user.getBranchId(), branchName, user.getProfilePhoto());
    }
}
