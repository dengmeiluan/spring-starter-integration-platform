package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScannerRegistry;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

@Component
public class InfrastructureResourceScannerConnectionVerifier implements InfrastructureConnectionVerifier {

    private static final Set<String> PRODUCTS = supportedProducts();

    private final InfrastructureResourceScannerRegistry scannerRegistry;
    private final InfrastructureSourceMetadataEnricher metadataEnricher;
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();

    public InfrastructureResourceScannerConnectionVerifier(
            InfrastructureResourceScannerRegistry scannerRegistry,
            InfrastructureSourceMetadataEnricher metadataEnricher) {
        if (scannerRegistry == null || metadataEnricher == null) {
            throw new IllegalArgumentException("Resource scanner verifier dependencies are required");
        }
        this.scannerRegistry = scannerRegistry;
        this.metadataEnricher = metadataEnricher;
    }

    @Override
    public Set<String> supportedProductTypes() {
        return PRODUCTS;
    }

    @Override
    public ConnectionVerificationResult verify(
            ResolvedInfrastructureConnection connection,
            ConnectionVerificationContext context) {
        if (connection == null || context == null) {
            throw new IllegalArgumentException("Verification connection and context are required");
        }
        ConnectionVerificationResult stopped = stopped(context);
        if (stopped != null) {
            return stopped;
        }
        Instant started = context.getClock().instant();
        try {
            InfrastructureProductType product = InfrastructureProductType.require(
                    connection.getProductType());
            InfrastructureSource source = source(connection, product);
            InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                    .productType(product)
                    .resourceType(InfrastructureResourceType.INSTANCE)
                    .resourceName(source.getInstanceId())
                    .build();
            InfrastructureResourceScanner scanner = scannerRegistry.require(product);
            InfrastructureVerificationResult result = scanner.verify(
                    source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
            stopped = stopped(context);
            return stopped == null
                    ? map(result, context, elapsed(started, context))
                    : stopped;
        } catch (InfrastructureCatalogException exception) {
            return mapError(exception.getErrorCode(), context, elapsed(started, context));
        } catch (RuntimeException exception) {
            return diagnostic("UNREACHABLE", "TARGET_UNREACHABLE",
                    "Read-only verification could not reach the target",
                    context, elapsed(started, context));
        }
    }

    private InfrastructureSource source(
            ResolvedInfrastructureConnection connection,
            InfrastructureProductType product) {
        SourceLocator locator = connection.getSource();
        InfrastructureSourceMetadata metadata = metadataEnricher.enrich(locator);
        if (metadata.getReasonCode() != null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment(metadata.getEnvironment())
                .regionId(locator.getRegionId())
                .productType(product)
                .registrationAlias(metadata.getRegistrationAlias())
                .instanceId(locator.getInstanceId())
                .instanceName(metadata.getInstanceName())
                .namespaceId(locator.getNamespaceId())
                .namespaceName(metadata.getNamespaceName())
                .group(locator.getGroup())
                .dataId(locator.getDataId())
                .connectionLocator(locator)
                .safeAttributes(Collections.emptyMap())
                .build();
        return InfrastructureSource.builder()
                .sourceKey(keyFactory.sourceKey(source))
                .providerType(source.getProviderType())
                .environment(source.getEnvironment())
                .regionId(source.getRegionId())
                .productType(source.getProductType())
                .registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName())
                .namespaceId(source.getNamespaceId())
                .namespaceName(source.getNamespaceName())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .connectionLocator(source.getConnectionLocator())
                .safeAttributes(source.getSafeAttributes())
                .build();
    }

    private ConnectionVerificationResult map(
            InfrastructureVerificationResult result,
            ConnectionVerificationContext context,
            long fallbackLatency) {
        if (result == null) {
            return diagnostic("UNREACHABLE", "TARGET_UNREACHABLE",
                    "Read-only verification returned no result",
                    context, fallbackLatency);
        }
        long latency = Math.max(0L, result.getDurationMillis());
        if (result.getStatus() == InfrastructureVerificationStatus.FOUND) {
            return diagnostic("REACHABLE", null,
                    "Read-only verification succeeded", context, latency);
        }
        return mapError(result.getErrorCode(), context,
                latency == 0L ? fallbackLatency : latency);
    }

    private ConnectionVerificationResult mapError(
            InfrastructureCatalogErrorCode error,
            ConnectionVerificationContext context,
            long latency) {
        if (error == InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED) {
            // 20260921 校准：只读凭据形态不完整（如 ro_user/ro_passwd 在而 ro_host 缺
            // 的混合形态）时探针根本没连上，不能译成「可连接但查询权限受限」——
            // 那个叙事与事实不符，用户补权限永远无法自愈。真实权限失败
            // （READONLY_VERIFICATION_FAILED，如 PG ops 侧缺库级授权）维持原映射。
            return diagnostic("PERMISSION_LIMITED", "READONLY_CREDENTIAL_INCOMPLETE",
                    "Read-only credential shape is incomplete; read-only verification was not attempted",
                    context, latency);
        }
        if (error == InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED) {
            return diagnostic("PERMISSION_LIMITED", "AUTH_PERMISSION_LIMITED",
                    "Validated read-only access is unavailable",
                    context, latency);
        }
        if (error == InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN
                || error == InfrastructureCatalogErrorCode.SOURCE_DISABLED
                || error == InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID
                || error == InfrastructureCatalogErrorCode.INVALID_REQUEST) {
            return diagnostic("POLICY_BLOCKED", "VERIFICATION_POLICY_BLOCKED",
                    "Read-only verification is blocked by the configured scope",
                    context, latency);
        }
        if (error == InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE) {
            return diagnostic("UNSUPPORTED", "VERIFICATION_PRODUCT_UNSUPPORTED",
                    "This product does not have a read-only verifier",
                    context, latency);
        }
        return diagnostic("UNREACHABLE", "TARGET_UNREACHABLE",
                "Read-only verification could not reach the target",
                context, latency);
    }

    private ConnectionVerificationResult stopped(ConnectionVerificationContext context) {
        if (context.isCancellationRequested()) {
            return diagnostic("POLICY_BLOCKED", "JOB_CANCELLED",
                    "Verification was cancelled at a safe boundary", context, 0L);
        }
        if (context.isExpired()) {
            return diagnostic("UNREACHABLE", "JOB_TIMEOUT",
                    "Verification exceeded its deadline", context, 0L);
        }
        return null;
    }

    private ConnectionVerificationResult diagnostic(
            String status,
            String reasonCode,
            String message,
            ConnectionVerificationContext context,
            long latency) {
        return ConnectionVerificationResult.builder()
                .connectivityStatus(status)
                .reasonCode(reasonCode)
                .verifiedAt(context.getClock().instant())
                .latencyMs(Math.max(0L, latency))
                .message(message)
                .build();
    }

    private long elapsed(Instant started, ConnectionVerificationContext context) {
        return Math.max(0L, Duration.between(started, context.getClock().instant()).toMillis());
    }

    private static Set<String> supportedProducts() {
        Set<String> products = new LinkedHashSet<>(Arrays.asList(
                InfrastructureProductType.MYSQL.name(),
                InfrastructureProductType.POSTGRESQL.name(),
                InfrastructureProductType.POLARDB_MYSQL.name(),
                InfrastructureProductType.POLARDB_POSTGRESQL.name(),
                InfrastructureProductType.RDS.name(),
                InfrastructureProductType.POLARDB.name()));
        return Collections.unmodifiableSet(products);
    }
}
