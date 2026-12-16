package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "infrastructure.audit")
public class InfrastructureAuditProperties {
    private String hmacKey;
    private List<String> trustedProxies =
            new ArrayList<String>(TrustedClientIpResolver.DEFAULT_TRUSTED_PROXIES);

    public void setTrustedProxies(List<String> trustedProxies) {
        this.trustedProxies = trustedProxies == null ? new ArrayList<String>() : trustedProxies;
    }

    @Override
    public String toString() {
        return "InfrastructureAuditProperties(configured="
                + (hmacKey != null && !hmacKey.trim().isEmpty()) + ")";
    }
}
