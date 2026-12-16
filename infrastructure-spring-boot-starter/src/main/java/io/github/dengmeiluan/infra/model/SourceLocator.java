package io.github.dengmeiluan.infra.model;

import lombok.Value;

@Value
public class SourceLocator {
    String connectionId;
    String connectionSourceKey;
    String regionId;
    String instanceId;
    String instanceName;
    String namespaceId;
    String namespace;
    String group;
    String dataId;
    String configFormat;
    String category;
    String productType;
}
