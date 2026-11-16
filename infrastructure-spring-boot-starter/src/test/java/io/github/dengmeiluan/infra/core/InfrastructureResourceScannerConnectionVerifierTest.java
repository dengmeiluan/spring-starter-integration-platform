package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScannerRegistry;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class InfrastructureResourceScannerConnectionVerifierTest {

    private static final Instant NOW = Instant.parse("2026-07-28T03:00:00Z");

    @Test
    void delegatesOnlyDatabaseProductsThatHaveANacosReadOnlyScannerPath() {
        InfrastructureResourceScannerConnectionVerifier verifier = verifier(
                new RecordingScanner(null));

        assertEquals(new LinkedHashSet<>(java.util.Arrays.asList(
                "MYSQL", "POSTGRESQL", "POLARDB_MYSQL",
                "POLARDB_POSTGRESQL", "RDS", "POLARDB")),
                verifier.supportedProductTypes());
    }

    @Test
    void delegatesOnlyAnInstanceResourceVerificationToTheTypedScanner() {
        RecordingScanner scanner = new RecordingScanner(InfrastructureVerificationResult.builder()
                .status(InfrastructureVerificationStatus.FOUND)
                .attemptedAt(NOW)
                .durationMillis(7L)
                .build());
        InfrastructureResourceScannerConnectionVerifier verifier = verifier(scanner);
        ResolvedInfrastructureConnection connection = connection();

        ConnectionVerificationResult result = verifier.verify(connection, context(
                () -> false, NOW.plusSeconds(5)));

        assertEquals("REACHABLE", result.getConnectivityStatus());
        assertEquals(7L, result.getLatencyMs());
        assertSame(connection.getSource(), scanner.source.getConnectionLocator());
        assertEquals(InfrastructureProviderType.NACOS, scanner.source.getProviderType());
        assertEquals(InfrastructureProductType.MYSQL, scanner.source.getProductType());
        assertEquals(InfrastructureResourceType.INSTANCE, scanner.target.getResourceType());
        assertEquals(connection.getSource().getInstanceId(), scanner.target.getResourceName());
        assertEquals(InfrastructureVerifyScope.RESOURCE_ONLY, scanner.scope);
        assertEquals(1, scanner.calls.get());
    }

    @Test
    void usesConfiguredRegistrationAliasForNacosPolicyIdentity() {
        RecordingScanner scanner = new RecordingScanner(
                InfrastructureVerificationResult.builder()
                        .status(InfrastructureVerificationStatus.FOUND)
                        .attemptedAt(NOW)
                        .durationMillis(1L)
                        .build());

        verifier(scanner).verify(connection(), context(
                () -> false, NOW.plusSeconds(5)));

        assertEquals("qa", scanner.source.getRegistrationAlias());
    }

    @Test
    void cancellationAndDeadlineStopBeforeTheScannerBoundary() {
        RecordingScanner scanner = new RecordingScanner(null);
        InfrastructureResourceScannerConnectionVerifier verifier = verifier(scanner);

        ConnectionVerificationResult cancelled = verifier.verify(connection(), context(
                () -> true, NOW.plusSeconds(5)));
        ConnectionVerificationResult timedOut = verifier.verify(connection(), context(
                () -> false, NOW.minusMillis(1)));

        assertEquals("POLICY_BLOCKED", cancelled.getConnectivityStatus());
        assertEquals("JOB_CANCELLED", cancelled.getReasonCode());
        assertEquals("UNREACHABLE", timedOut.getConnectivityStatus());
        assertEquals("JOB_TIMEOUT", timedOut.getReasonCode());
        assertEquals(0, scanner.calls.get());
    }

    @Test
    void scannerFailuresMapToSafeDiagnosticStatesWithoutRawMessages() {
        RecordingScanner scanner = new RecordingScanner(InfrastructureVerificationResult.builder()
                .status(InfrastructureVerificationStatus.PARTIAL)
                .errorCode(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED)
                .attemptedAt(NOW)
                .durationMillis(4L)
                .build());

        ConnectionVerificationResult result = verifier(scanner).verify(
                connection(), context(() -> false, NOW.plusSeconds(5)));

        assertEquals("PERMISSION_LIMITED", result.getConnectivityStatus());
        assertEquals("AUTH_PERMISSION_LIMITED", result.getReasonCode());
        assertNotNull(result.getMessage());
        assertEquals(1, scanner.calls.get());
    }

    @Test
    void incompleteReadOnlyCredentialShapeIsNotReportedAsAuthPermissionLimited() {
        // 20260921 校准：READONLY_CREDENTIAL_REQUIRED = 只读凭据形态不完整
        // （如 ro_user/ro_passwd 在而 ro_host 缺的混合形态）——探针根本没连上，
        // 不能译成「可连接但查询权限受限」（该叙事与事实不符且永远无法自愈）。
        RecordingScanner scanner = new RecordingScanner(InfrastructureVerificationResult.builder()
                .status(InfrastructureVerificationStatus.PARTIAL)
                .errorCode(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED)
                .attemptedAt(NOW)
                .durationMillis(4L)
                .build());

        ConnectionVerificationResult result = verifier(scanner).verify(
                connection(), context(() -> false, NOW.plusSeconds(5)));

        assertEquals("PERMISSION_LIMITED", result.getConnectivityStatus());
        assertEquals("READONLY_CREDENTIAL_INCOMPLETE", result.getReasonCode());
        assertNotNull(result.getMessage());
    }

    private static InfrastructureResourceScannerConnectionVerifier verifier(RecordingScanner scanner) {
        InfrastructureResourceScannerRegistry registry =
                new InfrastructureResourceScannerRegistry(Collections.singletonList(scanner));
        InfrastructurePropertiesFixture fixture = new InfrastructurePropertiesFixture();
        return new InfrastructureResourceScannerConnectionVerifier(
                registry, new InfrastructureSourceMetadataEnricher(fixture.properties));
    }

    private static ConnectionVerificationContext context(
            java.util.function.BooleanSupplier cancellation,
            Instant deadline) {
        return new ConnectionVerificationContext(
                "request-1", "job-1", deadline, cancellation,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static ResolvedInfrastructureConnection connection() {
        SourceLocator source = new SourceLocator(
                "connection-1", "source-1", "cn-test", "mse-test",
                "Test instance", "namespace-1", "Test namespace",
                "DEFAULT_GROUP", "connections.yml", "YAML",
                "DATABASE", "MYSQL");
        return new ResolvedInfrastructureConnection(
                source, "Test connection", "masked", "masked",
                SecretState.AVAILABLE, "SUCCESS", null,
                Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap());
    }

    private static final class InfrastructurePropertiesFixture {
        private final io.github.dengmeiluan.infra.config.InfrastructureModuleProperties properties =
                new io.github.dengmeiluan.infra.config.InfrastructureModuleProperties();

        private InfrastructurePropertiesFixture() {
            io.github.dengmeiluan.infra.config.InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                    new io.github.dengmeiluan.infra.config.InfrastructureModuleProperties.NacosDataPlaneInstance();
            registration.setEnabled(true);
            registration.setEnvironment("qa");
            registration.setProviderType("ALIYUN");
            registration.setRegionId("cn-test");
            registration.setInstanceId("mse-test");
            registration.setInstanceName("Test instance");
            registration.setServerAddress("nacos.example.invalid:8848");
            registration.setNamespaceIds(Collections.singletonList("namespace-1"));
            properties.setNacosDataPlaneInstances(
                    Collections.singletonMap("qa", registration));
        }
    }

    private static final class RecordingScanner implements InfrastructureResourceScanner {
        private final InfrastructureVerificationResult result;
        private final AtomicInteger calls = new AtomicInteger();
        private InfrastructureSource source;
        private InfrastructureVerificationTarget target;
        private InfrastructureVerifyScope scope;

        private RecordingScanner(InfrastructureVerificationResult result) {
            this.result = result;
        }

        @Override
        public Set<InfrastructureProductType> productTypes() {
            return Collections.singleton(InfrastructureProductType.MYSQL);
        }

        @Override
        public io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch scan(
                InfrastructureSource source,
                Set<InfrastructureResourceType> requestedResourceTypes) {
            throw new AssertionError("Connection verification must not run a resource scan");
        }

        @Override
        public InfrastructureVerificationResult verify(
                InfrastructureSource source,
                InfrastructureVerificationTarget target,
                InfrastructureVerifyScope scope) {
            calls.incrementAndGet();
            this.source = source;
            this.target = target;
            this.scope = scope;
            return result;
        }
    }
}
