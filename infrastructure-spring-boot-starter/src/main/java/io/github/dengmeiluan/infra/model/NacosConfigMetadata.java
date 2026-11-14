package io.github.dengmeiluan.infra.model;

import lombok.Value;

@Value
public class NacosConfigMetadata {
    String dataId;
    String group;
    String format;
}
