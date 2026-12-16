package io.github.dengmeiluan.infra.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnWebApplication
@ConditionalOnClass(name = "jakarta.servlet.Filter")
public class InfrastructureInteractiveRouteFilterRegistration {

    @Bean
    public FilterRegistrationBean<InfrastructureInteractiveRouteFilter> infrastructureInteractiveRouteFilter() {
        FilterRegistrationBean<InfrastructureInteractiveRouteFilter> registration =
                new FilterRegistrationBean<InfrastructureInteractiveRouteFilter>();
        registration.setFilter(new InfrastructureInteractiveRouteFilter());
        registration.addUrlPatterns("/*");
        registration.setOrder(SecurityProperties.DEFAULT_FILTER_ORDER - 2);
        return registration;
    }
}
