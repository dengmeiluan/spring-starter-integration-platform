package io.github.dengmeiluan.infra.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "infrastructure.self-hosted-rocket-mq")
public class InfrastructureSelfHostedRocketMqProperties {
    private boolean enabled = false;
    private String username;
    private String password;
    private Map<String, SelfHostedRocketMqClusterRegistration> clusters = Collections.emptyMap();

    public void setClusters(Map<String, SelfHostedRocketMqClusterRegistration> clusters) {
        this.clusters = clusters == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(clusters));
    }

    @Override
    public String toString() {
        return "InfrastructureSelfHostedRocketMqProperties(enabled=" + enabled + ")";
    }
}
