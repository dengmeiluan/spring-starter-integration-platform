package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import lombok.Getter;
import lombok.Setter;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

@Getter
@Setter
public class NacosCatalogSourceRegistration {
    private boolean enabled = false;
    private String environment;
    private String regionId;
    private String mseInstanceId;
    private String namespaceId;
    private String namespaceName;
    private Map<String, Set<String>> allowedGroupDataIds = Collections.emptyMap();
    private Set<InfrastructureProductType> allowedProducts = Collections.emptySet();

    public void setAllowedGroupDataIds(Map<String, Set<String>> allowedGroupDataIds) {
        if (allowedGroupDataIds == null || allowedGroupDataIds.isEmpty()) {
            this.allowedGroupDataIds = Collections.emptyMap();
            return;
        }
        Map<String, Set<String>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> entry : allowedGroupDataIds.entrySet()) {
            Set<String> values = entry.getValue() == null
                    ? Collections.emptySet()
                    : Collections.unmodifiableSet(new LinkedHashSet<>(entry.getValue()));
            copy.put(entry.getKey(), values);
        }
        this.allowedGroupDataIds = Collections.unmodifiableMap(copy);
    }

    public void setAllowedProducts(Set<InfrastructureProductType> allowedProducts) {
        this.allowedProducts = allowedProducts == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(allowedProducts));
    }
}
