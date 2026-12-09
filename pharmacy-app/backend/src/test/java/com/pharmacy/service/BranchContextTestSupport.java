package com.pharmacy.service;

import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

final class BranchContextTestSupport {
    private BranchContextTestSupport() {}

    static void setBranch(String branchId) {
        var authentication = new UsernamePasswordAuthenticationToken("test", "",
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        authentication.setDetails(new BranchContext.Details(branchId));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    static void clear() {
        SecurityContextHolder.clearContext();
    }
}
