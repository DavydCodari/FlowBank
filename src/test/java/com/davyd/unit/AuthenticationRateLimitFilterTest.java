package com.davyd.unit;

import com.davyd.security.config.AuthenticationRateLimitFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class AuthenticationRateLimitFilterTest {
    @Test
    void limitsEachAddressAndEndpointAndResetsAfterWindow() throws Exception {
        MutableClock clock = new MutableClock();
        var filter = new AuthenticationRateLimitFilter(clock);
        for (int i = 0; i < 30; i++) {
            assertEquals(200, send(filter, "POST", "/auth/login", "192.0.2.1").getStatus());
        }
        var limited = send(filter, "POST", "/auth/login", "192.0.2.1");
        assertEquals(429, limited.getStatus());
        assertEquals("60", limited.getHeader("Retry-After"));
        assertEquals(200, send(filter, "POST", "/auth/login", "192.0.2.2").getStatus());
        assertEquals(200, send(filter, "POST", "/auth/register", "192.0.2.1").getStatus());
        assertEquals(200, send(filter, "GET", "/auth/login", "192.0.2.1").getStatus());
        clock.now = clock.now.plusSeconds(60);
        assertEquals(200, send(filter, "POST", "/auth/login", "192.0.2.1").getStatus());
    }

    private MockHttpServletResponse send(AuthenticationRateLimitFilter filter, String method, String path, String ip)
            throws Exception {
        var request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        request.setRemoteAddr(ip);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private static class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { throw new UnsupportedOperationException(); }
        @Override public Instant instant() { return now; }
    }
}
