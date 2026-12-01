package dev.payvouch.spring;

import dev.payvouch.core.security.ContentSecurityPolicy;
import dev.payvouch.core.security.InputLimits;
import dev.payvouch.core.security.VelocityLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * API and checkout hardening filter (PV-38). Adds security headers, CSP,
 * and velocity limits. Cannot be silently disabled in production.
 */
public class PayVouchSecurityFilter extends OncePerRequestFilter {
    private final VelocityLimiter limiter;
    private final boolean isProduction;

    public PayVouchSecurityFilter() {
        this(null, true);
    }

    public PayVouchSecurityFilter(VelocityLimiter limiter, boolean isProduction) {
        this.limiter = limiter != null ? limiter
                : new VelocityLimiter(100, Duration.ofMinutes(1));
        this.isProduction = isProduction;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        // Velocity limit by IP.
        String ip = request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
        if (!limiter.isAllowed(ip, Instant.now())) {
            response.setStatus(429); // Too Many Requests (no servlet constant)
            response.getWriter().write("Too many requests");
            return;
        }

        // Security headers.
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("X-XSS-Protection", "1; mode=block");
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        response.setHeader("Content-Security-Policy", ContentSecurityPolicy.build());
        if (isProduction)
            response.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");

        // Input limits: reject oversized bodies.
        long contentLength = request.getContentLengthLong();
        if (contentLength > InputLimits.MAX_BODY_SIZE) {
            response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
            response.getWriter().write("Request too large");
            return;
        }

        filterChain.doFilter(request, response);
    }
}
