package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Branch;
import com.pharmacy.model.User;
import com.pharmacy.repo.Repos.BranchRepository;
import com.pharmacy.repo.Repos.UserRepository;
import com.pharmacy.web.Dto.UserCreateRequest;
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
        User user = User.builder().username(username).fullName(fullName)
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

    private UserResponse toResponse(User user) {
        List<String> roles = user.getRoles() == null ? List.of() : user.getRoles().stream().sorted().toList();
        String branchName = user.getBranchId() == null ? null : branches.findById(user.getBranchId())
                .map(Branch::getBranchName).orElse(null);
        return new UserResponse(user.getId(), user.getUsername(), user.getFullName(), roles,
                user.getPharmacistRegNo(), user.isActive(), user.getBranchId(), branchName);
    }
}
