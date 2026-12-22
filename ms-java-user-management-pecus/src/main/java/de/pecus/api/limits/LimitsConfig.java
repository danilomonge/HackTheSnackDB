package de.pecus.api.limits;

import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Rate and size limits of the public API (app.limits.*). */
@Configuration
public class LimitsConfig implements WebMvcConfigurer {

    private final RateLimitInterceptor rateLimits;
    private final int maxBodyBytes;

    public LimitsConfig(@Value("${app.limits.nutrition-per-minute:60}") int nutritionPerMinute,
                        @Value("${app.limits.translate-per-minute:60}") int translatePerMinute,
                        @Value("${app.limits.writes-per-minute:400}") int writesPerMinute,
                        @Value("${app.limits.max-body-bytes:65536}") int maxBodyBytes) {
        this.rateLimits = new RateLimitInterceptor(nutritionPerMinute, translatePerMinute, writesPerMinute,
                Clock.systemUTC());
        this.maxBodyBytes = maxBodyBytes;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(rateLimits);
    }

    @Bean
    public RequestSizeLimitFilter requestSizeLimitFilter() {
        return new RequestSizeLimitFilter(maxBodyBytes);
    }
}
