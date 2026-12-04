package com.opspilot.app.security;

import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Validates the bearer access token, binds tenant + principal to the request,
 * and clears both in a finally block so thread pools never leak context.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;

    public JwtAuthenticationFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith("Bearer ")) {
            try {
                JwtService.TokenPrincipal principal = jwtService.parse(header.substring(7));
                CurrentUser user = new CurrentUser(principal.userId(), principal.tenantId(),
                        principal.email(), principal.displayName(), principal.roles(),
                        principal.permissions());
                TenantContext.set(user.tenantId());
                CurrentUserContext.set(user);

                List<SimpleGrantedAuthority> authorities = new ArrayList<>();
                user.permissions().forEach(permission ->
                        authorities.add(new SimpleGrantedAuthority(permission)));
                user.roles().forEach(role ->
                        authorities.add(new SimpleGrantedAuthority("ROLE_" + role)));
                SecurityContextHolder.getContext().setAuthentication(
                        new UsernamePasswordAuthenticationToken(user, null, authorities));
            } catch (JwtException | IllegalArgumentException ex) {
                SecurityContextHolder.clearContext();
            }
        }
        try {
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
            CurrentUserContext.clear();
            SecurityContextHolder.clearContext();
        }
    }
}
