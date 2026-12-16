package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import lombok.Getter;
import lombok.Setter;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

@Getter
@Setter
public class AliyunCatalogSourceRegistration {
    private boolean enabled = false;
    private String environment;
    private String regionId;
    private InfrastructureProductType productType;
    private Set<String> instanceIds = Collections.emptySet();

    public void setInstanceIds(Set<String> instanceIds) {
        this.instanceIds = instanceIds == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(instanceIds));
    }
}
