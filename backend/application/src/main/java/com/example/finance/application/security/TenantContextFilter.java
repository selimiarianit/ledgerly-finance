package com.example.finance.application.security;

import com.example.finance.core.TenantContext;
import com.example.finance.core.TenantIdentity;
import com.example.finance.identity.TenantMembershipService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

public class TenantContextFilter extends OncePerRequestFilter {
    private final TenantMembershipService memberships;

    public TenantContextFilter(TenantMembershipService memberships) {
        this.memberships = memberships;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        if (!request.getRequestURI().startsWith("/api/")) {
            filterChain.doFilter(request, response);
            return;
        }

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Authentication is required");
            return;
        }

        UUID tenantId;
        try {
            tenantId = UUID.fromString(request.getHeader("X-Tenant-Id"));
        } catch (IllegalArgumentException | NullPointerException exception) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "A valid X-Tenant-Id is required");
            return;
        }

        final TenantIdentity identity;
        try {
            identity = memberships.requireMembership(tenantId, authentication.getName());
        } catch (EmptyResultDataAccessException exception) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "User is not a member of this tenant");
            return;
        }

        var scopedAuthentication = new UsernamePasswordAuthenticationToken(
            authentication.getPrincipal(),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_" + identity.role()))
        );
        scopedAuthentication.setDetails(authentication.getDetails());
        SecurityContextHolder.getContext().setAuthentication(scopedAuthentication);

        try (TenantContext.Scope ignored = TenantContext.open(identity)) {
            filterChain.doFilter(request, response);
        }
    }
}
