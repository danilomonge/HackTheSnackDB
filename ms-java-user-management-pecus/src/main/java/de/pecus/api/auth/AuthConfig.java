package de.pecus.api.auth;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class AuthConfig implements WebMvcConfigurer {

    private final Sessions sessions;

    AuthConfig(Sessions sessions) {
        this.sessions = sessions;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // After the rate limits, so that flooding is refused before any lookup.
        registry.addInterceptor(new AuthInterceptor(sessions)).order(1);
    }
}
