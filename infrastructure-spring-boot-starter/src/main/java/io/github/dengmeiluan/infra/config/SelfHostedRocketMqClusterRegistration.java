package io.github.dengmeiluan.infra.config;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SelfHostedRocketMqClusterRegistration {
    private boolean enabled = false;
    private String environment;
    private String regionId;
    private String instanceId;
    private String baseUri;
}
