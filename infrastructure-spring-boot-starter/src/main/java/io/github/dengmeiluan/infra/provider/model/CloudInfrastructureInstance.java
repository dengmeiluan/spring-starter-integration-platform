package io.github.dengmeiluan.infra.provider.model;

import lombok.Value;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Value
public class CloudInfrastructureInstance {
    String instanceId;
    String instanceName;
    String status;
    String version;
    String specification;
    Map<String, String> attributes;

    public CloudInfrastructureInstance(
            String instanceId,
            String instanceName,
            String status,
            String version,
            String specification,
            Map<String, String> attributes) {
        this.instanceId = instanceId;
        this.instanceName = instanceName;
        this.status = status;
        this.version = version;
        this.specification = specification;
        this.attributes = attributes == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    @Override
    public String toString() {
        return "CloudInfrastructureInstance(instanceId=" + instanceId + ")";
    }
}
