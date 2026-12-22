package de.pecus.api.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.UrlHandlerFilter;

/**
 * Serves {@code /path/} like {@code /path}. Spring MVC stopped doing this by
 * itself, and clients of this API may rely on it.
 */
@Configuration
public class TrailingSlashConfig {

    @Bean
    public UrlHandlerFilter trailingSlashFilter() {
        return UrlHandlerFilter.trailingSlashHandler("/**").wrapRequest().build();
    }
}
