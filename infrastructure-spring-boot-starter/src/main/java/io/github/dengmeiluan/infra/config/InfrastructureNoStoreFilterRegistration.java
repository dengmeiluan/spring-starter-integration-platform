package io.github.dengmeiluan.infra.config;

import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class InfrastructureNoStoreFilterRegistration {

    @Bean
    public FilterRegistrationBean<InfrastructureNoStoreFilter> infrastructureNoStoreFilter() {
        FilterRegistrationBean<InfrastructureNoStoreFilter> registration =
                new FilterRegistrationBean<>();
        registration.setFilter(new InfrastructureNoStoreFilter());
        registration.addUrlPatterns("/*");
        registration.setOrder(SecurityProperties.DEFAULT_FILTER_ORDER - 1);
        return registration;
    }
}
