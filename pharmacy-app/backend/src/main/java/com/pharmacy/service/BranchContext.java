package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public final class BranchContext {
    private BranchContext() {}

    public record Details(String branchId) {}

    public static String requireBranchId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getDetails() instanceof Details details)
                || details.branchId() == null || details.branchId().isBlank()) {
            throw ApiException.forbidden("Select a pharmacy branch before using branch operations.");
        }
        return details.branchId();
    }
}
