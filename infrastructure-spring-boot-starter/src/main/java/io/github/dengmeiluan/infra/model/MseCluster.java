package io.github.dengmeiluan.infra.model;

import lombok.Value;

@Value
public class MseCluster {
    String instanceId;
    String name;
    String regionId;
}
