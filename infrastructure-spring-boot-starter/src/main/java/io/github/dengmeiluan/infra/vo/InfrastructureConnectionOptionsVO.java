package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureConnectionOptionsVO {
    List<String> regions;
    List<String> instances;
    List<String> namespaces;
    List<String> groups;
    List<String> categories;
    List<String> productTypes;
    List<String> environments;
    List<String> providerTypes;
    List<String> architectureTypes;
    List<String> accessModes;
    List<String> parseStatuses;
    List<String> connectivityStatuses;
    List<String> exportFormats;

    public InfrastructureConnectionOptionsVO(List<String> regions,
                                             List<String> instances,
                                             List<String> namespaces,
                                             List<String> groups,
                                             List<String> categories,
                                             List<String> productTypes) {
        this(regions, instances, namespaces, groups, categories, productTypes,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList());
    }

    public InfrastructureConnectionOptionsVO(List<String> regions,
                                             List<String> instances,
                                             List<String> namespaces,
                                             List<String> groups,
                                             List<String> categories,
                                             List<String> productTypes,
                                             List<String> environments,
                                             List<String> providerTypes,
                                             List<String> architectureTypes,
                                             List<String> accessModes,
                                             List<String> parseStatuses,
                                             List<String> connectivityStatuses,
                                             List<String> exportFormats) {
        this.regions = immutableCopy(regions);
        this.instances = immutableCopy(instances);
        this.namespaces = immutableCopy(namespaces);
        this.groups = immutableCopy(groups);
        this.categories = immutableCopy(categories);
        this.productTypes = immutableCopy(productTypes);
        this.environments = immutableCopy(environments);
        this.providerTypes = immutableCopy(providerTypes);
        this.architectureTypes = immutableCopy(architectureTypes);
        this.accessModes = immutableCopy(accessModes);
        this.parseStatuses = immutableCopy(parseStatuses);
        this.connectivityStatuses = immutableCopy(connectivityStatuses);
        this.exportFormats = immutableCopy(exportFormats);
    }

    private static List<String> immutableCopy(List<String> values) {
        return Collections.unmodifiableList(new ArrayList<>(
                values == null ? Collections.emptyList() : values));
    }
}
