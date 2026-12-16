package io.github.dengmeiluan.infra.provider.model;

import lombok.Value;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Value
public class CloudNamedResource {
    String name;
    Map<String, String> attributes;

    public CloudNamedResource(String name, Map<String, String> attributes) {
        this.name = name;
        this.attributes = attributes == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    @Override
    public String toString() {
        return "CloudNamedResource(name=" + name + ")";
    }
}
