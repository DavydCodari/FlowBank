package com.davyd.security.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

public class AuthenticationRateLimitFilter extends OncePerRequestFilter {
    private static final long WINDOW_MILLIS = 60_000;
    private static final int MAX_REQUESTS = 30;
    private static final int MAX_BUCKETS = 10_000;

    private final Clock clock;
    private final Map<String, Bucket> buckets = new HashMap<>();

    public AuthenticationRateLimitFilter(Clock clock) {
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        if (!"POST".equals(request.getMethod()) ||
                (!"/auth/login".equals(path) && !"/auth/register".equals(path))) {
            chain.doFilter(request, response);
            return;
        }

        long retryAfter = reserve(path + "|" + request.getRemoteAddr());
        if (retryAfter > 0) {
            response.setStatus(429);
            response.setHeader("Retry-After", Long.toString(retryAfter));
            return;
        }
        chain.doFilter(request, response);
    }

    private synchronized long reserve(String key) {
        long now = clock.millis();
        buckets.entrySet().removeIf(entry -> now >= entry.getValue().expiresAt());
        Bucket bucket = buckets.get(key);
        if (bucket == null) {
            // Fail closed rather than let unbounded distinct IPs consume memory.
            if (buckets.size() >= MAX_BUCKETS) return 60;
            buckets.put(key, new Bucket(now + WINDOW_MILLIS, 1));
            return 0;
        }
        if (bucket.count() >= MAX_REQUESTS) {
            return Math.max(1, (bucket.expiresAt() - now + 999) / 1000);
        }
        buckets.put(key, new Bucket(bucket.expiresAt(), bucket.count() + 1));
        return 0;
    }

    private record Bucket(long expiresAt, int count) { }
}
