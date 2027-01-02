package de.pecus.api.auth;

import java.io.IOException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/** Reading needs no login, but a login is noted: it shows the user's private products. Every write outside /auth needs one. */
class AuthInterceptor implements HandlerInterceptor {

    /** Carries a one-time ticket instead of the login (ProductDetails). */
    private static final String UPLOAD_ROUTE = "/product/photo/{ticket}";

    private final Sessions sessions;

    AuthInterceptor(Sessions sessions) {
        this.sessions = sessions;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        String method = request.getMethod();
        String route = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        if (!(handler instanceof HandlerMethod) || route.startsWith("/auth/")
                || UPLOAD_ROUTE.equals(route) || "OPTIONS".equals(method)) {
            return true;
        }
        Long user = sessions.userOf(request.getHeader(HttpHeaders.AUTHORIZATION));
        if ("GET".equals(method) || "HEAD".equals(method)) {
            request.setAttribute(CurrentUser.ATTRIBUTE, user);
            return true;
        }
        if (user == null) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"detail\":\"Please log in.\"}");
            return false;
        }
        request.setAttribute(CurrentUser.ATTRIBUTE, user);
        return true;
    }
}
