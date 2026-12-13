package com.pharmacy.config;

import com.pharmacy.repo.Repos.BranchRepository;
import com.pharmacy.repo.Repos.UserRepository;
import com.pharmacy.service.BranchContext;
import com.pharmacy.model.User;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {
    private final JwtService jwt;
    private final BranchRepository branches;
    private final UserRepository users;

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String h = req.getHeader("Authorization");
        if (h != null && h.startsWith("Bearer ")) {
            try {
                Claims c = jwt.parse(h.substring(7));
                User user = users.findByUsername(c.getSubject())
                        .filter(User::isActive).orElseThrow();
                List<String> roles = user.getRoles() == null ? List.of() : List.copyOf(user.getRoles());
                String branchId = user.getBranchId() == null
                        ? c.get("branchId", String.class) : user.getBranchId();
                String requestedBranchId = req.getHeader("X-Branch-Id");
                if (roles.contains("ADMIN") && requestedBranchId != null && !requestedBranchId.isBlank()
                        && branches.existsById(requestedBranchId)) branchId = requestedBranchId;
                var auth = new UsernamePasswordAuthenticationToken(c.getSubject(), null,
                        roles.stream().map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList());
                auth.setDetails(new BranchContext.Details(branchId));
                SecurityContextHolder.getContext().setAuthentication(auth);
            } catch (Exception ignored) {
                SecurityContextHolder.clearContext();
            }
        }
        chain.doFilter(req, res);
    }
}
