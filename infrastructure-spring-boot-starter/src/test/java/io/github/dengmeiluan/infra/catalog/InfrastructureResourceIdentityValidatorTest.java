package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.common.BizException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.text.Normalizer;
import java.time.Instant;
import java.util.Collections;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InfrastructureResourceIdentityValidatorTest {

    private static final String SYNTHETIC_CREDENTIAL =
            "credential=synthetic-readonly-password";

    private final InfrastructureResourceIdentityValidator validator =
            new InfrastructureResourceIdentityValidator();

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidSourceCases")
    void rejectsInvalidSourceIdentity(String description, Consumer<InfrastructureSource.InfrastructureSourceBuilder> mutation) {
        InfrastructureSource.InfrastructureSourceBuilder builder = validNacosSourceBuilder();
        mutation.accept(builder);

        assertThrows(BizException.class, () -> validator.validateSource(builder.build()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidResourceCases")
    void rejectsInvalidResourceIdentity(
            String description,
            InfrastructureResourceType resourceType,
            String resourceName,
            String parentPath) {
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(resourceType)
                .resourceName(resourceName)
                .parentPath(parentPath)
                .safeAttributes(Collections.emptyMap())
                .build();

        assertThrows(BizException.class, () -> validator.validateResource(resource));
    }

    @Test
    void acceptsMaximumClosedIdentityLengths() {
        InfrastructureSource source = validNacosSourceBuilder()
                .environment("uat")
                .regionId(repeat('r', 64))
                .instanceId(repeat('i', 256))
                .clusterAlias(repeat('c', 256))
                .namespaceId(repeat('n', 256))
                .namespaceName(repeat('d', 256))
                .group(repeat('g', 256))
                .dataId(repeat('x', 256))
                .build();
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName(repeat('t', 512))
                .parentPath(repeat('p', 1024))
                .safeAttributes(Collections.emptyMap())
                .build();

        validator.validateSource(source);
        validator.validateResource(resource);
    }

    @Test
    void namespaceNameIsNfcTrimmedButCaseSensitiveAndMustMatchRegistration() {
        String decomposed = Normalizer.normalize("Caf\u00e9", Normalizer.Form.NFD);

        assertEquals("Caf\u00e9", validator.validateNamespaceName(" Caf\u00e9 ", decomposed));
        assertThrows(BizException.class,
                () -> validator.validateNamespaceName("Caf\u00e9", "caf\u00e9"));
        assertThrows(BizException.class,
                () -> validator.validateNamespaceName("Caf\u00e9", "different"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", " ", "line\rbreak", "line\nbreak", "bad\u0000name",
            "https://catalog.invalid/path", "user:pass@catalog.invalid", "password=synthetic",
            " https://catalog.invalid/path ", " user:pass@catalog.invalid ", " token=synthetic "
    })
    void rejectsUnsafeNamespaceDisplayNames(String value) {
        assertThrows(BizException.class, () -> validator.validateNamespaceName(value, null));
    }

    @Test
    void unknownProductValuesFailClosedWithFixedError() {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> InfrastructureProductType.require("unknown-product"));

        assertEquals(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE, exception.getErrorCode());
        assertEquals(exception.getErrorCode().getSafeMessage(), exception.getMessage());
    }

    @ParameterizedTest
    @MethodSource("unsafeErrorSummaries")
    void scanBatchRejectsCallerControlledErrorSummaries(String errorSummary) {
        assertThrows(BizException.class, () -> InfrastructureScanBatch.builder()
                .status(InfrastructureScanStatus.FAILED)
                .resources(Collections.emptyList())
                .errorCode(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED)
                .errorSummary(errorSummary)
                .attemptedAt(Instant.EPOCH)
                .build());
    }

    @Test
    void scanBatchToStringOmitsSummaryAndResourceDetails() {
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("synthetic-resource-name")
                .parentPath("synthetic-parent")
                .safeAttributes(Collections.singletonMap("displayName", "synthetic-safe-attribute"))
                .build();
        InfrastructureCatalogErrorCode errorCode = InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
        InfrastructureScanBatch batch = InfrastructureScanBatch.builder()
                .status(InfrastructureScanStatus.PARTIAL)
                .resources(Collections.singletonList(resource))
                .errorCode(errorCode)
                .errorSummary(errorCode.getSafeMessage())
                .attemptedAt(Instant.EPOCH)
                .durationMillis(1L)
                .build();

        assertFalse(batch.toString().contains(errorCode.getSafeMessage()));
        assertFalse(batch.toString().contains("synthetic-resource-name"));
        assertFalse(batch.toString().contains("synthetic-safe-attribute"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("credentialIdentityCases")
    void credentialKeywordFailsWithFixedSafeError(
            String description, Consumer<InfrastructureResourceIdentityValidator> validation) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, () -> validation.accept(validator));

        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, exception.getErrorCode());
        assertEquals(exception.getErrorCode().getSafeMessage(), exception.getMessage());
        assertFalse(exception.toString().contains("synthetic-readonly-password"));
    }

    private static Stream<Arguments> invalidSourceCases() {
        return Stream.of(
                Arguments.of("null provider", mutation(builder -> builder.providerType(null))),
                Arguments.of("null product", mutation(builder -> builder.productType(null))),
                Arguments.of("blank environment", mutation(builder -> builder.environment(" "))),
                Arguments.of("environment too long", mutation(builder -> builder.environment(repeat('e', 33)))),
                Arguments.of("Region too long", mutation(builder -> builder.regionId(repeat('r', 65)))),
                Arguments.of("instance too long", mutation(builder -> builder.instanceId(repeat('i', 257)))),
                Arguments.of("cluster too long", mutation(builder -> builder.clusterAlias(repeat('c', 257)))),
                Arguments.of("Namespace coordinate too long", mutation(builder -> builder.namespaceId(repeat('n', 257)))),
                Arguments.of("Namespace display too long", mutation(builder -> builder.namespaceName(repeat('d', 257)))),
                Arguments.of("Group too long", mutation(builder -> builder.group(repeat('g', 257)))),
                Arguments.of("Data ID too long", mutation(builder -> builder.dataId(repeat('x', 257)))),
                Arguments.of("control", mutation(builder -> builder.instanceId("bad\u0001id"))),
                Arguments.of("CRLF", mutation(builder -> builder.dataId("bad\r\nid"))),
                Arguments.of("URL", mutation(builder -> builder.namespaceId("https://catalog.invalid"))),
                Arguments.of("userinfo", mutation(builder -> builder.group("user:pass@host"))),
                Arguments.of("credential shaped", mutation(builder -> builder.dataId("token=synthetic"))),
                Arguments.of("whitespace URL", mutation(builder -> builder.namespaceId(" https://catalog.invalid "))),
                Arguments.of("whitespace userinfo", mutation(builder -> builder.group(" user:pass@host "))),
                Arguments.of("whitespace credential", mutation(builder -> builder.dataId(" token=synthetic "))),
                Arguments.of("Group wildcard", mutation(builder -> builder.group("DATABASE_*"))),
                Arguments.of("Data ID wildcard", mutation(builder -> builder.dataId("database-?"))));
    }

    private static Stream<Arguments> invalidResourceCases() {
        return Stream.of(
                Arguments.of("unknown enum", null, "table-a", "schema-a"),
                Arguments.of("blank name", InfrastructureResourceType.TABLE, " ", "schema-a"),
                Arguments.of("name too long", InfrastructureResourceType.TABLE, repeat('t', 513), "schema-a"),
                Arguments.of("parent too long", InfrastructureResourceType.TABLE, "table-a", repeat('p', 1025)),
                Arguments.of("control", InfrastructureResourceType.TABLE, "bad\u0001table", "schema-a"),
                Arguments.of("CRLF", InfrastructureResourceType.TABLE, "table-a", "bad\r\npath"),
                Arguments.of("URL", InfrastructureResourceType.TABLE, "https://catalog.invalid", "schema-a"),
                Arguments.of("userinfo", InfrastructureResourceType.TABLE, "user:pass@host", "schema-a"),
                Arguments.of("credential", InfrastructureResourceType.TABLE, "password=synthetic", "schema-a"),
                Arguments.of("whitespace URL", InfrastructureResourceType.TABLE,
                        " https://catalog.invalid ", "schema-a"),
                Arguments.of("whitespace userinfo", InfrastructureResourceType.TABLE,
                        " user:pass@host ", "schema-a"),
                Arguments.of("whitespace credential", InfrastructureResourceType.TABLE,
                        " password=synthetic ", "schema-a"));
    }

    private static Stream<String> unsafeErrorSummaries() {
        return Stream.of(
                "synthetic-readonly-password",
                "username=synthetic-user",
                "user:pass@catalog.invalid",
                "Bearer synthetic-token",
                new IllegalStateException("synthetic transport failure").toString());
    }

    private static Stream<Arguments> credentialIdentityCases() {
        return Stream.of(
                Arguments.of("resource name credential", identityValidation(validation -> validation.validateResource(
                        resource(SYNTHETIC_CREDENTIAL, "schema-a")))),
                Arguments.of("parent path credential", identityValidation(validation -> validation.validateResource(
                        resource("table-a", SYNTHETIC_CREDENTIAL)))),
                Arguments.of("Nacos Group credential", identityValidation(validation -> validation.validateSource(
                        validNacosSourceBuilder().group(SYNTHETIC_CREDENTIAL).build()))),
                Arguments.of("Nacos Data ID credential", identityValidation(validation -> validation.validateSource(
                        validNacosSourceBuilder().dataId(SYNTHETIC_CREDENTIAL).build()))));
    }

    private static Consumer<InfrastructureResourceIdentityValidator> identityValidation(
            Consumer<InfrastructureResourceIdentityValidator> validation) {
        return validation;
    }

    private static ScannedInfrastructureResource resource(String resourceName, String parentPath) {
        return ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName(resourceName)
                .parentPath(parentPath)
                .safeAttributes(Collections.emptyMap())
                .build();
    }

    private static InfrastructureSource.InfrastructureSourceBuilder validNacosSourceBuilder() {
        return InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("uat")
                .regionId("cn-test-1")
                .productType(InfrastructureProductType.MYSQL)
                .registrationAlias("trusted-nacos")
                .instanceId("mse-stable-a")
                .instanceName("Database A")
                .clusterAlias("mse-stable-a")
                .namespaceId("namespace-a")
                .namespaceName("Namespace A")
                .group("DATABASE_GROUP")
                .dataId("database-a")
                .safeAttributes(Collections.singletonMap("displayName", "Database A"));
    }

    private static Consumer<InfrastructureSource.InfrastructureSourceBuilder> mutation(
            Consumer<InfrastructureSource.InfrastructureSourceBuilder> mutation) {
        return mutation;
    }

    private static String repeat(char value, int length) {
        StringBuilder result = new StringBuilder(length);
        for (int index = 0; index < length; index++) {
            result.append(value);
        }
        return result.toString();
    }

    @Test
    void topicAndConsumerGroupMayCarryConfirmedShardPatterns() {
        ScannedInfrastructureResource topic = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TOPIC)
                .resourceName("bond_price_mix_trade_flow_2023_03")
                .logicalResourceName("bond_price_mix_trade_flow")
                .shardPattern(InfrastructureShardPattern.MONTH)
                .safeAttributes(Collections.emptyMap())
                .build();
        validator.validateLogicalMetadata(topic);

        ScannedInfrastructureResource group = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.CONSUMER_GROUP)
                .resourceName("bond_price_consumer_group-bond_price_mix_trade_flow_2023_03")
                .logicalResourceName(
                        "bond_price_consumer_group-bond_price_mix_trade_flow")
                .shardPattern(InfrastructureShardPattern.MONTH)
                .safeAttributes(Collections.emptyMap())
                .build();
        validator.validateLogicalMetadata(group);
    }

    @Test
    void nonTableMiddlewareStillRejectsShardPatterns() {
        ScannedInfrastructureResource index = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.INDEX)
                .resourceName("log-2026.09")
                .logicalResourceName("log")
                .shardPattern(InfrastructureShardPattern.MONTH)
                .safeAttributes(Collections.emptyMap())
                .build();
        assertThrows(BizException.class,
                () -> validator.validateLogicalMetadata(index));
    }
}
