package de.pecus.api.limits;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Per-client limits per minute for the nutrition endpoint, the translation
 * endpoint and all writes. Other reads are not limited. An interceptor rather
 * than a filter, so that a 429 still carries the CORS headers.
 */
public class RateLimitInterceptor implements HandlerInterceptor {

    private static final long MINUTE = 60_000;

    private final FixedWindowLimiter nutrition;
    private final FixedWindowLimiter translate;
    private final FixedWindowLimiter writes;

    public RateLimitInterceptor(int nutritionPerMinute, int translatePerMinute, int writesPerMinute, Clock clock) {
        this.nutrition = new FixedWindowLimiter(nutritionPerMinute, MINUTE, clock);
        this.translate = new FixedWindowLimiter(translatePerMinute, MINUTE, clock);
        this.writes = new FixedWindowLimiter(writesPerMinute, MINUTE, clock);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        FixedWindowLimiter limiter = limiterFor(request);
        if (limiter == null) {
            return true;
        }
        long retryAfter = limiter.tryAcquire(clientAddress(request));
        if (retryAfter == 0) {
            return true;
        }
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"detail\":\"Too many requests. Please wait a moment and try again.\"}");
        return false;
    }

    private FixedWindowLimiter limiterFor(HttpServletRequest request) {
        String method = request.getMethod();
        if ("OPTIONS".equals(method)) {
            return null;
        }
        // The matched mapping, so that spelling variants of a path cannot slip past.
        String route = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        if (route.startsWith("/api/nutrition")) {
            return nutrition;
        }
        if (route.startsWith("/api/translate")) {
            return translate;
        }
        return "GET".equals(method) || "HEAD".equals(method) ? null : writes;
    }

    /**
     * Render serves all traffic through Cloudflare, which overwrites
     * CF-Connecting-IP with the caller's address. X-Forwarded-For is only the
     * fallback: callers can put their own entries in front of it.
     */
    static String clientAddress(HttpServletRequest request) {
        String address = request.getHeader("CF-Connecting-IP");
        if (address == null || address.trim().isEmpty()) {
            String forwarded = request.getHeader("X-Forwarded-For");
            address = forwarded == null ? "" : forwarded.split(",", 2)[0];
        }
        address = address.trim();
        if (address.isEmpty()) {
            address = String.valueOf(request.getRemoteAddr());
        }
        return address.length() > 64 ? address.substring(0, 64) : address;
    }
}
