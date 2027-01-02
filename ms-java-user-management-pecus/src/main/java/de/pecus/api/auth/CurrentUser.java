package de.pecus.api.auth;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/** The logged-in user of the current request, or null; set by {@link AuthInterceptor}. */
public final class CurrentUser {

    static final String ATTRIBUTE = CurrentUser.class.getName();

    private CurrentUser() {
    }

    public static Long id() {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        return request == null ? null : (Long) request.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
    }
}
