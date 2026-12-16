package io.github.dengmeiluan.infra.scanner;

import com.alibaba.nacos.api.naming.NamingFactory;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.alibaba.nacos.api.naming.pojo.ListView;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.catalog.SafeResourceAttributeValidator;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * 第五十五轮（Nacos 立项批次 2）：Nacos 服务注册表扫描器——把 Nacos 自身作为
 * 产品（CONFIG_CENTER 类目），经 NamingService 枚举服务与实例健康，产出
 * SERVICE 资源。providerType=NACOS（nacos-client 直连）；ALIYUN/MSE 来源的
 * naming 网关方法缺位，保持 fail-closed（与 RabbitMQ 云网关同纪律）。
 * NamingService 工厂经 seam 注入（静态 NamingFactory 不可 mock，测试传 fake）。
 */
@Component
public class InfrastructureNacosServiceResourceScanner implements InfrastructureResourceScanner {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureNacosServiceResourceScanner.class);

    private static final Set<InfrastructureResourceType> RESOURCE_TYPES =
            Collections.unmodifiableSet(EnumSet.of(InfrastructureResourceType.SERVICE));

    private static final int MAX_SERVICES = 200;
    private static final int PAGE_SIZE = 100;

    private final InfrastructureResourcePolicy policy;
    private final InfrastructureConnectionResolver resolver;
    private final InfrastructureModuleProperties properties;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();
    private final SafeResourceAttributeValidator attributeValidator =
            new SafeResourceAttributeValidator();

    /** 测试 seam：默认 nacos-client 静态工厂。 */
    private NamingServiceFactory namingServiceFactory = NamingFactory::createNamingService;

    /** NamingService 工厂 seam（包私有，测试覆写）。 */
    interface NamingServiceFactory {
        NamingService create(Properties properties) throws NacosException;
    }

    void setNamingServiceFactory(NamingServiceFactory factory) {
        this.namingServiceFactory = factory;
    }

    public InfrastructureNacosServiceResourceScanner(
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver resolver,
            InfrastructureModuleProperties properties) {
        if (policy == null || resolver == null || properties == null) {
            throw new IllegalArgumentException("Nacos scanner dependencies are required");
        }
        this.policy = policy;
        this.resolver = resolver;
        this.properties = properties;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.NACOS);
    }

    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        if (productType == InfrastructureProductType.NACOS) {
            return RESOURCE_TYPES;
        }
        return null;
    }

    @Override
    public InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        Instant started = Instant.now();
        if (source == null
                || source.getProviderType() != InfrastructureProviderType.NACOS) {
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }
        Set<InfrastructureResourceType> requested = EnumSet.copyOf(
                requestedResourceTypes == null
                        ? Collections.<InfrastructureResourceType>emptySet()
                        : requestedResourceTypes);
        requested.retainAll(RESOURCE_TYPES);
        if (requested.isEmpty()) {
            return InfrastructureScanBatch.success(new ArrayList<>(), started,
                    elapsed(started));
        }
        if (source.getConnectionLocator() == null) {
            log.warn("[NACOS-SERVICE-SCAN] skipped sourceKey={} locator=null",
                    source.getSourceKey());
            return InfrastructureScanBatch.partial(new ArrayList<>(),
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, started,
                    elapsed(started));
        }
        List<ScannedInfrastructureResource> resources = new ArrayList<>();
        Set<String> identities = new LinkedHashSet<>();
        InfrastructureCatalogErrorCode error = resolver.withResolvedConnection(
                source.getConnectionLocator(), connection -> {
                    if (connection == null) {
                        log.warn("[NACOS-SERVICE-SCAN] resolved connection is NULL "
                                + "sourceKey={}", source.getSourceKey());
                        return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                    }
                    Map<String, String> fields = connection.getSafeFields();
                    String host = fields.get("host");
                    String port = fields.get("port");
                    if (!hasText(host) || !digitsOnly(port)) {
                        log.warn("[NACOS-SERVICE-SCAN] host/port unavailable "
                                + "sourceKey={} fields={}", source.getSourceKey(),
                                fields.keySet());
                        return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                    }
                    String namespace = trimToNull(fields.get("namespace"));
                    String username = trimToNull(fields.get("username"));
                    char[] password = connection.supportsReveal("password")
                            ? connection.reveal("password").toCharArray()
                            : new char[0];
                    try {
                        NamingService naming = namingServiceFactory.create(
                                namingProperties(host, port, namespace, username, password));
                        int scanned = enumerateServices(resources, identities, source,
                                naming);
                        log.info("[NACOS-SERVICE-SCAN] completed sourceKey={} services={}",
                                source.getSourceKey(), scanned);
                        return null;
                    } catch (NacosException exception) {
                        log.warn("[NACOS-SERVICE-SCAN] naming API failed sourceKey={} "
                                        + "errCode={} msg={}", source.getSourceKey(),
                                exception.getErrCode(), exception.getMessage());
                        return InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
                    } finally {
                        java.util.Arrays.fill(password, '\0');
                    }
                });
        if (error == null) {
            return InfrastructureScanBatch.success(resources, started,
                    elapsed(started));
        }
        return InfrastructureScanBatch.partial(resources, error, started,
                elapsed(started));
    }

    private int enumerateServices(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureSource source,
            NamingService naming) throws NacosException {
        List<String> services = new ArrayList<>();
        int pageNo = 1;
        while (services.size() < MAX_SERVICES) {
            ListView<String> page = naming.getServicesOfServer(pageNo, PAGE_SIZE);
            List<String> data = page == null ? null : page.getData();
            if (data == null || data.isEmpty()) {
                break;
            }
            services.addAll(data);
            if ((long) pageNo * PAGE_SIZE >= page.getCount()) {
                break;
            }
            pageNo += 1;
        }
        if (services.size() > MAX_SERVICES) {
            services.subList(MAX_SERVICES, services.size()).clear();
            log.warn("[NACOS-SERVICE-SCAN] truncated at {} services sourceKey={}",
                    MAX_SERVICES, source.getSourceKey());
        }
        for (String serviceName : services) {
            List<Instance> instances = naming.getAllInstances(serviceName);
            int healthy = 0;
            for (Instance instance : instances) {
                if (instance.isHealthy()) {
                    healthy += 1;
                }
            }
            append(resources, identities,
                    service(source, serviceName, instances.size(), healthy));
        }
        return services.size();
    }

    private Properties namingProperties(String host, String port, String namespace,
                                        String username, char[] password) {
        Properties namingProperties = new Properties();
        namingProperties.setProperty("serverAddr", host + ":" + port);
        if (namespace != null) {
            namingProperties.setProperty("namespace", namespace);
        }
        if (username != null) {
            namingProperties.setProperty("username", username);
        }
        if (password.length > 0) {
            namingProperties.setProperty("password", new String(password));
        }
        return namingProperties;
    }

    private ScannedInfrastructureResource service(
            InfrastructureSource source, String serviceName,
            int instanceCount, int healthyCount) {
        Map<String, String> attributes = new java.util.LinkedHashMap<>();
        attributes.put("instanceCount", String.valueOf(instanceCount));
        attributes.put("healthyInstanceCount", String.valueOf(healthyCount));
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.SERVICE)
                .resourceName(serviceName)
                .parentPath(null)
                .safeAttributes(attributeValidator.validate(
                        InfrastructureProductType.NACOS,
                        InfrastructureResourceType.SERVICE, attributes))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    private void append(List<ScannedInfrastructureResource> resources,
                        Set<String> identities,
                        ScannedInfrastructureResource resource) {
        if (resource == null
                || !identities.add(resource.getResourceType() + ":"
                    + resource.getResourceName())) {
            return;
        }
        resources.add(resource);
    }

    @Override
    public InfrastructureVerificationResult verify(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerifyScope scope) {
        Instant started = Instant.now();
        if (source == null
                || source.getProviderType() != InfrastructureProviderType.NACOS
                || target == null
                || target.getResourceType() != InfrastructureResourceType.SERVICE
                || !hasText(target.getResourceName())) {
            return result(source, target,
                    InfrastructureVerificationStatus.FAILED,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, null, started);
        }
        if (source.getConnectionLocator() == null) {
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, null, started);
        }
        return resolver.withResolvedConnection(source.getConnectionLocator(),
                connection -> {
                    if (connection == null) {
                        return result(source, target,
                                InfrastructureVerificationStatus.FAILED,
                                InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                                null, started);
                    }
                    Map<String, String> fields = connection.getSafeFields();
                    String host = fields.get("host");
                    String port = fields.get("port");
                    if (!hasText(host) || !digitsOnly(port)) {
                        return result(source, target,
                                InfrastructureVerificationStatus.FAILED,
                                InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                                null, started);
                    }
                    String namespace = trimToNull(fields.get("namespace"));
                    String username = trimToNull(fields.get("username"));
                    char[] password = connection.supportsReveal("password")
                            ? connection.reveal("password").toCharArray()
                            : new char[0];
                    try {
                        NamingService naming = namingServiceFactory.create(
                                namingProperties(host, port, namespace, username,
                                        password));
                        List<Instance> instances =
                                naming.getAllInstances(target.getResourceName());
                        int healthy = 0;
                        for (Instance instance : instances) {
                            if (instance.isHealthy()) {
                                healthy += 1;
                            }
                        }
                        String detail = instances.isEmpty()
                                ? "服务存在但无实例（可能全部下线）"
                                : "实例 " + instances.size() + " 个，健康 " + healthy + " 个";
                        Map<String, String> attributes = new java.util.LinkedHashMap<>();
                        attributes.put("displayName", detail);
                        attributes.put("instanceCount", String.valueOf(instances.size()));
                        attributes.put("healthyInstanceCount", String.valueOf(healthy));
                        ScannedInfrastructureResource resource =
                                ScannedInfrastructureResource.builder()
                                        .resourceType(InfrastructureResourceType.SERVICE)
                                        .resourceName(target.getResourceName())
                                        .parentPath(null)
                                        .safeAttributes(attributeValidator.validate(
                                                InfrastructureProductType.NACOS,
                                                InfrastructureResourceType.SERVICE,
                                                attributes))
                                        .build();
                        identityValidator.validateResource(resource);
                        return result(source, target,
                                InfrastructureVerificationStatus.FOUND,
                                null, resource, started);
                    } catch (NacosException exception) {
                        return result(source, target,
                                InfrastructureVerificationStatus.FAILED,
                                InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                                null, started);
                    } finally {
                        java.util.Arrays.fill(password, '\0');
                    }
                });
    }

    private InfrastructureVerificationResult result(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerificationStatus status,
            InfrastructureCatalogErrorCode error,
            ScannedInfrastructureResource resource,
            Instant started) {
        return InfrastructureVerificationResult.builder()
                .status(status).sourceKey(source.getSourceKey())
                .resourceKey(target.getResourceKey()).resource(resource)
                .errorCode(error).attemptedAt(started)
                .durationMillis(elapsed(started)).build();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean digitsOnly(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        for (char c : value.toCharArray()) {
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static long elapsed(Instant started) {
        return Math.max(0, Instant.now().toEpochMilli() - started.toEpochMilli());
    }
}
