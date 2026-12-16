package io.github.dengmeiluan.infra.link;

import io.github.dengmeiluan.infra.catalog.InfrastructureConsolePageType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public final class InfrastructureAliyunConsoleTemplateRegistry {

    private final Map<TemplateKey, Template> templates;
    private final Set<String> allowedHosts;

    public InfrastructureAliyunConsoleTemplateRegistry() {
        Map<TemplateKey, Template> entries = new LinkedHashMap<>();
        register(entries, InfrastructureProductType.KAFKA,
                InfrastructureConsolePageType.INSTANCE,
                InfrastructureResourceType.INSTANCE,
                "kafka.console.aliyun.com",
                "/region/{region}/instances",
                Collections.emptyMap());
        register(entries, InfrastructureProductType.KAFKA,
                InfrastructureConsolePageType.TOPIC,
                InfrastructureResourceType.TOPIC,
                "kafkanext.console.aliyun.com",
                "/{region}/instances/{instanceId}/topics",
                Collections.emptyMap());
        register(entries, InfrastructureProductType.KAFKA,
                InfrastructureConsolePageType.CONSUMER_GROUP,
                InfrastructureResourceType.CONSUMER_GROUP,
                "kafkanext.console.aliyun.com",
                "/{region}/instances/{instanceId}/groups",
                Collections.emptyMap());
        register(entries, InfrastructureProductType.ROCKETMQ,
                InfrastructureConsolePageType.INSTANCE,
                InfrastructureResourceType.INSTANCE,
                "ons.console.aliyun.com",
                "/region/{region}/instances",
                singletonQuery("resourceGroupId", ""));
        register(entries, InfrastructureProductType.ROCKETMQ,
                InfrastructureConsolePageType.TOPIC,
                InfrastructureResourceType.TOPIC,
                "ons.console.aliyun.com",
                "/region/{region}/instance/{instanceId}/topics",
                Collections.emptyMap());
        register(entries, InfrastructureProductType.ROCKETMQ,
                InfrastructureConsolePageType.CONSUMER_GROUP,
                InfrastructureResourceType.CONSUMER_GROUP,
                "ons.console.aliyun.com",
                "/region/{region}/instance/{instanceId}/groups",
                Collections.emptyMap());
        register(entries, InfrastructureProductType.ELASTICSEARCH,
                InfrastructureConsolePageType.INSTANCE,
                InfrastructureResourceType.INSTANCE,
                "elasticsearch.console.aliyun.com",
                "/{region}/instances/{instanceId}/base",
                Collections.emptyMap());
        register(entries, InfrastructureProductType.REDIS,
                InfrastructureConsolePageType.INSTANCE,
                InfrastructureResourceType.INSTANCE,
                "kvstore.console.aliyun.com",
                "/Redis/instance/{region}",
                Collections.emptyMap());
        register(entries, InfrastructureProductType.POLARDB,
                InfrastructureConsolePageType.INSTANCE,
                InfrastructureResourceType.INSTANCE,
                "yaochi.console.aliyun.com",
                "/overview",
                singletonQuery("selectMenuProducts", "polardb"));
        this.templates = Collections.unmodifiableMap(entries);
        Set<String> hosts = new LinkedHashSet<>();
        for (Template template : entries.values()) {
            hosts.add(template.getHost());
        }
        this.allowedHosts = Collections.unmodifiableSet(hosts);
    }

    public Optional<Template> find(
            InfrastructureProductType productType,
            InfrastructureConsolePageType pageType,
            InfrastructureResourceType resourceType) {
        if (productType == null || pageType == null || resourceType == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(templates.get(
                new TemplateKey(productType, pageType, resourceType)));
    }

    public Map<TemplateKey, Template> templates() {
        return templates;
    }

    public Set<String> allowedHosts() {
        return allowedHosts;
    }

    private static void register(
            Map<TemplateKey, Template> target,
            InfrastructureProductType productType,
            InfrastructureConsolePageType pageType,
            InfrastructureResourceType resourceType,
            String host,
            String pathTemplate,
            Map<String, String> query) {
        TemplateKey key = new TemplateKey(productType, pageType, resourceType);
        Template previous = target.put(key,
                new Template(host, pathTemplate, query));
        if (previous != null) {
            throw new IllegalStateException("Duplicate Aliyun console template");
        }
    }

    private static Map<String, String> singletonQuery(String name, String value) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put(name, value);
        return Collections.unmodifiableMap(query);
    }

    public static final class TemplateKey {
        private final InfrastructureProductType productType;
        private final InfrastructureConsolePageType pageType;
        private final InfrastructureResourceType resourceType;

        private TemplateKey(
                InfrastructureProductType productType,
                InfrastructureConsolePageType pageType,
                InfrastructureResourceType resourceType) {
            this.productType = productType;
            this.pageType = pageType;
            this.resourceType = resourceType;
        }

        public InfrastructureProductType getProductType() {
            return productType;
        }

        public InfrastructureConsolePageType getPageType() {
            return pageType;
        }

        public InfrastructureResourceType getResourceType() {
            return resourceType;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof TemplateKey)) {
                return false;
            }
            TemplateKey key = (TemplateKey) other;
            return productType == key.productType
                    && pageType == key.pageType
                    && resourceType == key.resourceType;
        }

        @Override
        public int hashCode() {
            int result = productType.hashCode();
            result = 31 * result + pageType.hashCode();
            return 31 * result + resourceType.hashCode();
        }
    }

    public static final class Template {
        private final String host;
        private final String pathTemplate;
        private final Map<String, String> query;

        private Template(
                String host,
                String pathTemplate,
                Map<String, String> query) {
            this.host = host;
            this.pathTemplate = pathTemplate;
            this.query = Collections.unmodifiableMap(new LinkedHashMap<>(query));
        }

        public String getHost() {
            return host;
        }

        public String getPathTemplate() {
            return pathTemplate;
        }

        public Map<String, String> getQuery() {
            return query;
        }
    }
}
