package io.github.dengmeiluan.infra.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "infrastructure.audit")
public class InfrastructureAuditProperties {
    private String hmacKey;

    @Override
    public String toString() {
        return "InfrastructureAuditProperties(configured="
                + (hmacKey != null && !hmacKey.trim().isEmpty()) + ")";
    }
}
