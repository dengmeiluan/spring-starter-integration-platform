package io.github.dengmeiluan.infra.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalogKeyProjection;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InfrastructureResourceCatalogServiceImplTest {

    private static final Instant ATTEMPTED_AT = Instant.parse("2026-07-21T10:00:00Z");
    private static final LocalDateTime UPDATE_TIME = LocalDateTime.ofInstant(ATTEMPTED_AT, ZoneOffset.UTC);

    @Mock
    private InfrastructureResourceCatalogMapper catalogMapper;

    @Mock
    private InfrastructureResourceScanStateMapper scanStateMapper;

    private InfrastructureResourceIdentityValidator identityValidator;
    private SafeResourceAttributeValidator safeValidator;
    private InfrastructureResourceKeyFactory keyFactory;
    private ObjectMapper objectMapper;
    private InfrastructureSource source;
    private InfrastructureCatalogRuntime runtime;
    private InfrastructureResourceCatalogServiceImpl service;

    @BeforeEach
    void setUp() {
        identityValidator = new InfrastructureResourceIdentityValidator();
        safeValidator = new SafeResourceAttributeValidator();
        keyFactory = mock(InfrastructureResourceKeyFactory.class);
        objectMapper = new ObjectMapper();
        source = source();
        runtime = new InfrastructureCatalogRuntime(new MockEnvironment());
        lenient().when(keyFactory.sourceKey(source)).thenReturn(source.getSourceKey());
        service = new InfrastructureResourceCatalogServiceImpl(
                catalogMapper, scanStateMapper, identityValidator, safeValidator,
                keyFactory, objectMapper, runtime);
    }

    @Test
    void partialPersistsSafeResourcesWithoutChangingMissingState() {
        ScannedInfrastructureResource instance = resource(
                InfrastructureResourceType.INSTANCE, "registered-instance", "");
        InfrastructureResourceCatalogKeyProjection old = existingKey("resource-old");
        when(keyFactory.resourceKey(source, instance)).thenReturn("resource-instance");
        lenient().when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey()))
                .thenReturn(Collections.singletonList(old));

        service.reconcile(source, InfrastructureScanBatch.partial(
                Collections.singletonList(instance),
                InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L));

        ArgumentCaptor<List<InfrastructureResourceCatalog>> rows = ArgumentCaptor.forClass(List.class);
        verify(catalogMapper).upsertBatch(rows.capture());
        assertEquals(1, rows.getValue().size());
        InfrastructureResourceCatalog row = rows.getValue().get(0);
        assertEquals(InfrastructureCatalogOrigin.REAL, row.getCatalogOrigin());
        assertEquals("resource-instance", row.getResourceKey());
        assertEquals(source.getSourceKey(), row.getSourceKey());
        assertEquals(source.getProviderType(), row.getProviderType());
        assertEquals(source.getEnvironment(), row.getEnvironment());
        assertEquals(source.getRegionId(), row.getRegionId());
        assertEquals(source.getProductType(), row.getProductType());
        assertEquals(instance.getResourceType(), row.getResourceType());
        assertEquals(instance.getResourceName(), row.getResourceName());
        assertEquals(instance.getParentPath(), row.getParentPath());
        assertEquals(source.getRegistrationAlias(), row.getRegistrationAlias());
        assertEquals(source.getInstanceId(), row.getInstanceId());
        assertEquals(source.getInstanceName(), row.getInstanceName());
        assertEquals(source.getNamespaceId(), row.getNamespaceId());
        assertEquals(source.getNamespaceName(), row.getNamespaceName());
        assertEquals(source.getGroup(), row.getConfigGroup());
        assertEquals(source.getDataId(), row.getDataId());
        assertTrue(row.getActive());
        assertEquals(Integer.valueOf(0), row.getConsecutiveMissingCount());
        assertEquals(UPDATE_TIME, row.getFirstSeenAt());
        assertEquals(UPDATE_TIME, row.getLastSeenAt());
        assertNull(row.getLastVerifiedAt());
        assertEquals(UPDATE_TIME, row.getCreateTime());
        assertEquals(UPDATE_TIME, row.getUpdateTime());
        assertEquals("{}", row.getSafeAttributes());
        verify(catalogMapper, never()).selectActiveBySourceKey(any(), anyString());
        verify(catalogMapper, never()).resetMissing(any(), anyList(), any());
        verify(catalogMapper, never()).incrementMissing(any(), anyList(), any());
        verify(catalogMapper, never()).markInactive(any(), anyList(), anyInt(), any());
        ArgumentCaptor<InfrastructureResourceScanState> state =
                ArgumentCaptor.forClass(InfrastructureResourceScanState.class);
        verify(scanStateMapper).upsert(state.capture());
        assertEquals(InfrastructureCatalogOrigin.REAL,
                state.getValue().getCatalogOrigin());
        assertEquals(InfrastructureScanStatus.PARTIAL, state.getValue().getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, state.getValue().getErrorCode());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL.getSafeMessage(),
                state.getValue().getErrorSummary());
        assertEquals(UPDATE_TIME, state.getValue().getLastAttemptAt());
        assertNull(state.getValue().getLastSuccessAt());
        assertEquals(Integer.valueOf(1), state.getValue().getResourceCount());
    }

    @Test
    void partialPersistsValidatedLogicalTableMetadata() {
        String fingerprint = repeat('c', 64);
        String familyKey = repeat('d', 64);
        ScannedInfrastructureResource shard = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("orders_00")
                .logicalResourceName("orders")
                .parentPath("trade")
                .structureFingerprint(fingerprint)
                .shardPattern(InfrastructureShardPattern.NUMERIC_SLOT)
                .safeAttributes(Collections.emptyMap())
                .build();
        when(keyFactory.resourceKey(source, shard)).thenReturn("resource-orders-00");
        when(keyFactory.logicalFamilyKey(
                source.getProductType(), shard.getResourceType(),
                shard.getParentPath(), shard.getLogicalResourceName()))
                .thenReturn(familyKey);

        service.reconcile(source, InfrastructureScanBatch.partial(
                Collections.singletonList(shard),
                InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<InfrastructureResourceCatalog>> rows =
                ArgumentCaptor.forClass(List.class);
        verify(catalogMapper).upsertBatch(rows.capture());
        InfrastructureResourceCatalog row = rows.getValue().get(0);
        assertEquals("orders", row.getLogicalResourceName());
        assertEquals(familyKey, row.getLogicalFamilyKey());
        assertEquals(fingerprint, row.getStructureFingerprint());
        assertEquals(InfrastructureShardPattern.NUMERIC_SLOT, row.getShardPattern());
    }

    @Test
    void malformedStructureFingerprintFailsBeforeMapperWrite() {
        ScannedInfrastructureResource shard = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("orders_00")
                .logicalResourceName("orders")
                .parentPath("trade")
                .structureFingerprint("NOT-A-SHA256")
                .shardPattern(InfrastructureShardPattern.NUMERIC_SLOT)
                .safeAttributes(Collections.emptyMap())
                .build();

        assertThrows(InfrastructureCatalogException.class, () -> service.reconcile(
                source, InfrastructureScanBatch.partial(
                        Collections.singletonList(shard),
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L)));

        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void physicalOnlyResourceCannotClaimAnotherLogicalName() {
        ScannedInfrastructureResource inconsistent = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("orders_00")
                .logicalResourceName("orders")
                .parentPath("trade")
                .shardPattern(InfrastructureShardPattern.PHYSICAL_ONLY)
                .safeAttributes(Collections.emptyMap())
                .build();

        assertThrows(InfrastructureCatalogException.class, () -> service.reconcile(
                source, InfrastructureScanBatch.partial(
                        Collections.singletonList(inconsistent),
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L)));

        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void partialValidationFailureDoesNotWriteAnything() {
        final ScannedInfrastructureResource unsafe = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName("registered-instance")
                .parentPath("")
                .safeAttributes(Collections.singletonMap("password", "synthetic-secret"))
                .build();

        assertThrows(InfrastructureCatalogException.class, () -> service.reconcile(
                source, InfrastructureScanBatch.partial(
                        Collections.singletonList(unsafe),
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L)));

        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void serializerFailureIsFixedAndOccursBeforeAnyMapperWrite() throws Exception {
        ObjectMapper failingMapper = mock(ObjectMapper.class);
        when(failingMapper.writeValueAsString(any()))
                .thenThrow(new IllegalStateException("synthetic-secret-text"));
        service = new InfrastructureResourceCatalogServiceImpl(
                catalogMapper, scanStateMapper, identityValidator, safeValidator,
                keyFactory, failingMapper, runtime);
        ScannedInfrastructureResource instance = resource(
                InfrastructureResourceType.INSTANCE, "registered-instance", "");
        when(keyFactory.resourceKey(source, instance)).thenReturn("resource-instance");

        InfrastructureCatalogException exception = assertThrows(InfrastructureCatalogException.class,
                () -> service.reconcile(source, InfrastructureScanBatch.partial(
                        Collections.singletonList(instance),
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L)));

        assertEquals(InfrastructureCatalogErrorCode.INTERNAL_ERROR, exception.getErrorCode());
        assertFalse(exception.toString().contains("synthetic-secret-text"));
        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void laterPartialIdentityFailureRejectsTheWholeBatchBeforeAnyWrite() {
        ScannedInfrastructureResource valid = resource(
                InfrastructureResourceType.INSTANCE, "registered-instance", "");
        ScannedInfrastructureResource invalid = resource(
                InfrastructureResourceType.TABLE, "password=synthetic", "trade");
        when(keyFactory.resourceKey(source, valid)).thenReturn("resource-instance");

        assertThrows(InfrastructureCatalogException.class, () -> service.reconcile(
                source, InfrastructureScanBatch.partial(
                        Arrays.asList(valid, invalid),
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L)));

        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void failedScanWritesOnlyScanState() {
        service.reconcile(source, InfrastructureScanBatch.failed(
                InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, ATTEMPTED_AT));

        verifyNoInteractions(catalogMapper);
        ArgumentCaptor<InfrastructureResourceScanState> state =
                ArgumentCaptor.forClass(InfrastructureResourceScanState.class);
        verify(scanStateMapper).upsert(state.capture());
        assertEquals(InfrastructureCatalogOrigin.REAL, state.getValue().getCatalogOrigin());
        assertEquals(source.getSourceKey(), state.getValue().getSourceKey());
        assertEquals(InfrastructureScanStatus.FAILED, state.getValue().getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, state.getValue().getErrorCode());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT.getSafeMessage(),
                state.getValue().getErrorSummary());
        assertEquals(UPDATE_TIME, state.getValue().getLastAttemptAt());
        assertNull(state.getValue().getLastSuccessAt());
        assertEquals(Integer.valueOf(0), state.getValue().getResourceCount());
    }

    @Test
    void failedNacosScanPersistsOnlyBoundedSafeLocatorSnapshot() {
        InfrastructureSource nacos = withLocator(source(), new SourceLocator(
                "infra-" + repeat('d', 64), repeat('b', 64), source.getRegionId(),
                source.getInstanceId(), source.getInstanceName(), source.getNamespaceId(),
                source.getNamespaceName(), source.getGroup(), source.getDataId(),
                "properties", "DATABASE", source.getProductType().name()));
        when(keyFactory.sourceKey(nacos)).thenReturn(nacos.getSourceKey());

        service.reconcile(nacos, InfrastructureScanBatch.failed(
                InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, ATTEMPTED_AT));

        ArgumentCaptor<InfrastructureResourceScanState> state =
                ArgumentCaptor.forClass(InfrastructureResourceScanState.class);
        verify(scanStateMapper).upsert(state.capture());
        assertEquals("infra-" + repeat('d', 64),
                state.getValue().getLocatorConnectionId());
        assertEquals(repeat('b', 64), state.getValue().getLocatorSourceKey());
        assertEquals("properties", state.getValue().getLocatorConfigFormat());
        assertEquals("DATABASE", state.getValue().getLocatorCategory());
        assertFalse(state.getValue().toString().contains(
                "infra-" + repeat('d', 64)));
        assertFalse(state.getValue().toString().contains("properties"));
    }

    @Test
    void nonNacosScanStateNeverPersistsLocatorSnapshot() {
        InfrastructureSource aliyun = InfrastructureSource.builder()
                .sourceKey(repeat('c', 64))
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("uat")
                .regionId("cn-test-1")
                .productType(InfrastructureProductType.RDS)
                .registrationAlias("rds-a")
                .instanceId("instance-a")
                .instanceName("Instance A")
                .connectionLocator(new SourceLocator(
                        repeat('a', 64), repeat('b', 64), "cn-test-1", "instance-a",
                        "Instance A", null, null, null, null,
                        "properties", "DATABASE", "RDS"))
                .safeAttributes(Collections.emptyMap())
                .build();
        when(keyFactory.sourceKey(aliyun)).thenReturn(aliyun.getSourceKey());

        service.reconcile(aliyun, InfrastructureScanBatch.failed(
                InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, ATTEMPTED_AT));

        ArgumentCaptor<InfrastructureResourceScanState> state =
                ArgumentCaptor.forClass(InfrastructureResourceScanState.class);
        verify(scanStateMapper).upsert(state.capture());
        assertNull(state.getValue().getLocatorConnectionId());
        assertNull(state.getValue().getLocatorSourceKey());
        assertNull(state.getValue().getLocatorConfigFormat());
        assertNull(state.getValue().getLocatorCategory());
    }

    @Test
    void unsafeNacosLocatorSnapshotFailsBeforeMapperAccess() {
        InfrastructureSource nacos = withLocator(source(), new SourceLocator(
                "infra-" + repeat('a', 65), repeat('b', 64), source.getRegionId(),
                source.getInstanceId(), source.getInstanceName(), source.getNamespaceId(),
                source.getNamespaceName(), source.getGroup(), source.getDataId(),
                "properties", "DATABASE", source.getProductType().name()));
        when(keyFactory.sourceKey(nacos)).thenReturn(nacos.getSourceKey());

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> service.reconcile(nacos, InfrastructureScanBatch.failed(
                        InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, ATTEMPTED_AT)));

        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                exception.getErrorCode());
        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void missingNacosLocatorSnapshotFailsBeforeMapperAccess() {
        InfrastructureSource nacos = withLocator(source(), null);
        when(keyFactory.sourceKey(nacos)).thenReturn(nacos.getSourceKey());

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> service.reconcile(nacos, InfrastructureScanBatch.failed(
                        InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, ATTEMPTED_AT)));

        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                exception.getErrorCode());
        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void mismatchedNacosLocatorCategoryFailsBeforeMapperAccess() {
        InfrastructureSource kafka = InfrastructureSource.builder()
                .sourceKey(repeat('e', 64))
                .providerType(InfrastructureProviderType.NACOS)
                .environment(source.getEnvironment())
                .regionId(source.getRegionId())
                .productType(InfrastructureProductType.KAFKA)
                .registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName())
                .namespaceId(source.getNamespaceId())
                .namespaceName(source.getNamespaceName())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .connectionLocator(new SourceLocator(
                        "infra-" + repeat('e', 64), repeat('f', 64),
                        source.getRegionId(), source.getInstanceId(), source.getInstanceName(),
                        source.getNamespaceId(), source.getNamespaceName(), source.getGroup(),
                        source.getDataId(), "yaml", "DATABASE", "KAFKA"))
                .safeAttributes(Collections.singletonMap("displayName", "Instance A"))
                .build();
        when(keyFactory.sourceKey(kafka)).thenReturn(kafka.getSourceKey());

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> service.reconcile(kafka, InfrastructureScanBatch.failed(
                        InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, ATTEMPTED_AT)));

        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                exception.getErrorCode());
        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void rabbitMqPartialReconcileAcceptsMessageQueueLocatorCategory() {
        InfrastructureSource rabbit = InfrastructureSource.builder()
                .sourceKey(repeat('c', 64))
                .providerType(InfrastructureProviderType.NACOS)
                .environment(source.getEnvironment())
                .regionId(source.getRegionId())
                .productType(InfrastructureProductType.RABBITMQ)
                .registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName())
                .namespaceId(source.getNamespaceId())
                .namespaceName(source.getNamespaceName())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .connectionLocator(new SourceLocator(
                        "infra-" + repeat('c', 64), repeat('d', 64),
                        source.getRegionId(), source.getInstanceId(), source.getInstanceName(),
                        source.getNamespaceId(), source.getNamespaceName(), source.getGroup(),
                        source.getDataId(), "properties", "MESSAGE_QUEUE", "RABBITMQ"))
                .safeAttributes(Collections.singletonMap("displayName", "RabbitMQ Instance"))
                .build();
        when(keyFactory.sourceKey(rabbit)).thenReturn(rabbit.getSourceKey());
        ScannedInfrastructureResource instance = resource(
                InfrastructureResourceType.INSTANCE, "rabbit-instance", "");
        when(keyFactory.resourceKey(rabbit, instance)).thenReturn("resource-rabbit");

        service.reconcile(rabbit, InfrastructureScanBatch.partial(
                Collections.singletonList(instance),
                InfrastructureCatalogErrorCode.SOURCE_DISABLED, ATTEMPTED_AT, 25L));

        // PARTIAL: scan state persisted without throwing on the locator category
        verify(scanStateMapper).upsert(any());
    }

    @Test
    void mismatchedComputedSourceKeyFailsBeforeAnyMapperWrite() {
        when(keyFactory.sourceKey(source))
                .thenReturn("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> service.reconcile(source, InfrastructureScanBatch.failed(
                        InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, ATTEMPTED_AT)));

        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, exception.getErrorCode());
        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void successfulScanResetsSeenAndIncrementsOnlyMissingRows() {
        ScannedInfrastructureResource seen = resource(
                InfrastructureResourceType.TABLE, "orders", "trade");
        when(keyFactory.resourceKey(source, seen)).thenReturn("resource-seen");
        when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey()))
                .thenReturn(keys("resource-seen", "resource-missing"));

        service.reconcile(source, InfrastructureScanBatch.success(
                Collections.singletonList(seen), ATTEMPTED_AT, 25L));

        verify(catalogMapper).upsertBatch(anyList());
        verify(catalogMapper).resetMissing(InfrastructureCatalogOrigin.REAL,
                Collections.singletonList("resource-seen"), UPDATE_TIME);
        verify(catalogMapper).incrementMissing(InfrastructureCatalogOrigin.REAL,
                Collections.singletonList("resource-missing"), UPDATE_TIME);
        verify(catalogMapper).markInactive(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList("resource-missing"), 2, UPDATE_TIME);
        verify(scanStateMapper).upsert(any(InfrastructureResourceScanState.class));
        InOrder order = inOrder(catalogMapper, scanStateMapper);
        order.verify(catalogMapper).upsertBatch(anyList());
        order.verify(catalogMapper).selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey());
        order.verify(catalogMapper).resetMissing(InfrastructureCatalogOrigin.REAL,
                Collections.singletonList("resource-seen"), UPDATE_TIME);
        order.verify(catalogMapper).incrementMissing(InfrastructureCatalogOrigin.REAL,
                Collections.singletonList("resource-missing"), UPDATE_TIME);
        order.verify(catalogMapper).markInactive(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList("resource-missing"), 2, UPDATE_TIME);
        order.verify(scanStateMapper).upsert(any(InfrastructureResourceScanState.class));
    }

    @Test
    void successfulEmptyScanDoesNotCallEmptyInMappers() {
        when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey()))
                .thenReturn(Collections.emptyList());

        service.reconcile(source, InfrastructureScanBatch.success(
                Collections.emptyList(), ATTEMPTED_AT, 0L));

        verify(catalogMapper, never()).upsertBatch(anyList());
        verify(catalogMapper).selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey());
        verify(catalogMapper, never()).resetMissing(any(), anyList(), any());
        verify(catalogMapper, never()).incrementMissing(any(), anyList(), any());
        verify(catalogMapper, never()).markInactive(any(), anyList(), anyInt(), any());
        ArgumentCaptor<InfrastructureResourceScanState> state =
                ArgumentCaptor.forClass(InfrastructureResourceScanState.class);
        verify(scanStateMapper).upsert(state.capture());
        assertEquals(InfrastructureScanStatus.SUCCESS, state.getValue().getStatus());
        assertEquals(UPDATE_TIME, state.getValue().getLastSuccessAt());
        assertNull(state.getValue().getErrorSummary());
        assertEquals(Long.valueOf(0L), state.getValue().getDurationMillis());
        assertEquals(Integer.valueOf(0), state.getValue().getResourceCount());
    }

    @Test
    void e2eRuntimePersistsAndReadsOnlyTheE2ePartition() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("e2e");
        runtime = new InfrastructureCatalogRuntime(environment);
        service = new InfrastructureResourceCatalogServiceImpl(
                catalogMapper, scanStateMapper, identityValidator, safeValidator,
                keyFactory, objectMapper, runtime);
        when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.E2E, source.getSourceKey()))
                .thenReturn(Collections.emptyList());

        service.reconcile(source, InfrastructureScanBatch.success(
                Collections.emptyList(), ATTEMPTED_AT, 0L));

        verify(catalogMapper).selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.E2E, source.getSourceKey());
        ArgumentCaptor<InfrastructureResourceScanState> state =
                ArgumentCaptor.forClass(InfrastructureResourceScanState.class);
        verify(scanStateMapper).upsert(state.capture());
        assertEquals(InfrastructureCatalogOrigin.E2E,
                state.getValue().getCatalogOrigin());
        verify(catalogMapper, never()).selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey());
    }

    @Test
    void successfulScanWithNoMissingRowsDoesNotCallEmptyMissingMappers() {
        ScannedInfrastructureResource seen = resource(
                InfrastructureResourceType.TABLE, "orders", "trade");
        when(keyFactory.resourceKey(source, seen)).thenReturn("resource-seen");
        when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey()))
                .thenReturn(keys("resource-seen"));

        service.reconcile(source, InfrastructureScanBatch.success(
                Collections.singletonList(seen), ATTEMPTED_AT, 25L));

        verify(catalogMapper).resetMissing(InfrastructureCatalogOrigin.REAL,
                Collections.singletonList("resource-seen"), UPDATE_TIME);
        verify(catalogMapper, never()).incrementMissing(any(), anyList(), any());
        verify(catalogMapper, never()).markInactive(any(), anyList(), anyInt(), any());
    }

    @Test
    void successfulScanWithNoSeenRowsDoesNotCallEmptyResetMapper() {
        when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey()))
                .thenReturn(keys("resource-missing"));

        service.reconcile(source, InfrastructureScanBatch.success(
                Collections.emptyList(), ATTEMPTED_AT, 25L));

        verify(catalogMapper, never()).resetMissing(any(), anyList(), any());
        verify(catalogMapper).incrementMissing(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList("resource-missing"), UPDATE_TIME);
        verify(catalogMapper).markInactive(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList("resource-missing"), 2, UPDATE_TIME);
    }

    @Test
    void successReconcileRefreshesLogicalGroupsForIncomingAndMissing() {
        // V4 双写：SUCCESS reconcile 后 incoming 与 missing 涉及的 logical_identity 都必须
        // 触发汇总重算——漏任何一侧汇总表即漂移（检索会读到陈旧组）。
        ScannedInfrastructureResource seen = resource(
                InfrastructureResourceType.INSTANCE, "seen-instance", "");
        when(keyFactory.resourceKey(source, seen)).thenReturn("resource-seen");
        when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey()))
                .thenReturn(keys("resource-missing"));
        InfrastructureLogicalGroupMaintenanceService maintenance = mock(InfrastructureLogicalGroupMaintenanceService.class);
        service = new InfrastructureResourceCatalogServiceImpl(
                catalogMapper, scanStateMapper, identityValidator, safeValidator,
                keyFactory, objectMapper, runtime, maintenance);

        service.reconcile(source, InfrastructureScanBatch.success(
                Collections.singletonList(seen), ATTEMPTED_AT, 25L));

        ArgumentCaptor<Set<String>> identities = ArgumentCaptor.forClass(Set.class);
        verify(maintenance).refreshIdentities(
                eq(InfrastructureCatalogOrigin.REAL), identities.capture());
        assertTrue(identities.getValue().contains("resource-seen"));
        assertTrue(identities.getValue().contains("resource-missing"));
    }

    @Test
    void partialReconcileRefreshesOnlyIncomingLogicalGroups() {
        // PARTIAL 不做 missing 标记（现状），双写范围 likewise 只含 incoming。
        ScannedInfrastructureResource seen = resource(
                InfrastructureResourceType.INSTANCE, "seen-instance", "");
        when(keyFactory.resourceKey(source, seen)).thenReturn("resource-seen");
        InfrastructureLogicalGroupMaintenanceService maintenance = mock(InfrastructureLogicalGroupMaintenanceService.class);
        service = new InfrastructureResourceCatalogServiceImpl(
                catalogMapper, scanStateMapper, identityValidator, safeValidator,
                keyFactory, objectMapper, runtime, maintenance);

        service.reconcile(source, InfrastructureScanBatch.partial(
                Collections.singletonList(seen), InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                ATTEMPTED_AT, 25L));

        ArgumentCaptor<Set<String>> identities = ArgumentCaptor.forClass(Set.class);
        verify(maintenance).refreshIdentities(
                eq(InfrastructureCatalogOrigin.REAL), identities.capture());
        assertEquals(Collections.singleton("resource-seen"), identities.getValue());
    }

    @Test
    void failedReconcileSkipsLogicalGroupMaintenance() {
        InfrastructureLogicalGroupMaintenanceService maintenance = mock(InfrastructureLogicalGroupMaintenanceService.class);
        service = new InfrastructureResourceCatalogServiceImpl(
                catalogMapper, scanStateMapper, identityValidator, safeValidator,
                keyFactory, objectMapper, runtime, maintenance);

        service.reconcile(source, InfrastructureScanBatch.failed(
                InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, ATTEMPTED_AT));

        verify(maintenance, never()).refreshIdentities(any(), any());
    }

    @Test
    void duplicateIncomingResourceKeysFailBeforeAnyWrite() {
        ScannedInfrastructureResource first = resource(
                InfrastructureResourceType.TABLE, "orders", "trade");
        ScannedInfrastructureResource duplicate = resource(
                InfrastructureResourceType.TABLE, "orders", "trade");
        when(keyFactory.resourceKey(source, first)).thenReturn("duplicate-key");
        when(keyFactory.resourceKey(source, duplicate)).thenReturn("duplicate-key");

        assertThrows(InfrastructureCatalogException.class, () -> service.reconcile(
                source, InfrastructureScanBatch.success(Arrays.asList(first, duplicate), ATTEMPTED_AT, 25L)));

        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void exactFoundVerificationTouchesOnlyVerifiedKeys() {
        InfrastructureResourceCatalog persisted = existing("resource-seen");
        persisted.setSourceKey(source.getSourceKey());
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, "resource-seen")).thenReturn(persisted);
        InfrastructureVerificationResult result = InfrastructureVerificationResult.builder()
                .status(InfrastructureVerificationStatus.FOUND)
                .sourceKey(source.getSourceKey())
                .resourceKey("resource-seen")
                .attemptedAt(ATTEMPTED_AT)
                .build();

        service.recordVerification(result);

        verify(catalogMapper).touchVerified(InfrastructureCatalogOrigin.REAL,
                Collections.singletonList("resource-seen"), UPDATE_TIME);
        verify(catalogMapper, never()).markOneInactive(any(), anyString(), any());
        verifyNoInteractions(scanStateMapper);
    }

    @Test
    void exactNotFoundVerificationImmediatelyMarksOneResourceInactive() {
        InfrastructureResourceCatalog persisted = existing("resource-missing");
        persisted.setSourceKey(source.getSourceKey());
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, "resource-missing")).thenReturn(persisted);
        InfrastructureVerificationResult result = InfrastructureVerificationResult.builder()
                .status(InfrastructureVerificationStatus.NOT_FOUND)
                .sourceKey(source.getSourceKey())
                .resourceKey("resource-missing")
                .errorCode(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND)
                .attemptedAt(ATTEMPTED_AT)
                .build();

        service.recordVerification(result);

        verify(catalogMapper).markOneInactive(
                InfrastructureCatalogOrigin.REAL, "resource-missing", UPDATE_TIME);
        verify(catalogMapper, never()).touchVerified(any(), anyList(), any());
        verifyNoInteractions(scanStateMapper);
    }

    @Test
    void exactVerificationRejectsResourceOwnedByAnotherSource() {
        InfrastructureResourceCatalog persisted = existing("resource-seen");
        persisted.setSourceKey(
                "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, "resource-seen")).thenReturn(persisted);
        InfrastructureVerificationResult result = InfrastructureVerificationResult.builder()
                .status(InfrastructureVerificationStatus.FOUND)
                .sourceKey(source.getSourceKey())
                .resourceKey("resource-seen")
                .attemptedAt(ATTEMPTED_AT)
                .build();

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, () -> service.recordVerification(result));

        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, exception.getErrorCode());
        verify(catalogMapper, never()).touchVerified(any(), anyList(), any());
        verify(catalogMapper, never()).markOneInactive(any(), anyString(), any());
        verifyNoInteractions(scanStateMapper);
    }

    @Test
    void failedPartialAndTimeoutVerificationDoNotTouchOrMark() {
        for (InfrastructureVerificationStatus status : Arrays.asList(
                InfrastructureVerificationStatus.PARTIAL, InfrastructureVerificationStatus.FAILED)) {
            InfrastructureVerificationResult result = InfrastructureVerificationResult.builder()
                    .status(status)
                    .sourceKey(source.getSourceKey())
                    .resourceKey("resource-seen")
                    .errorCode(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT)
                    .attemptedAt(ATTEMPTED_AT)
                    .build();
            service.recordVerification(result);
        }

        verify(catalogMapper, never()).touchVerified(any(), anyList(), any());
        verify(catalogMapper, never()).markOneInactive(any(), anyString(), any());
    }

    @Test
    void invalidBatchBoundariesFailClosedBeforeMapperWrites() {
        assertThrows(InfrastructureCatalogException.class, () -> service.reconcile(null,
                InfrastructureScanBatch.success(Collections.emptyList(), ATTEMPTED_AT, 1L)));
        assertThrows(InfrastructureCatalogException.class, () -> service.reconcile(source,
                InfrastructureScanBatch.builder()
                        .status(null)
                        .resources(Collections.emptyList())
                        .attemptedAt(ATTEMPTED_AT)
                        .durationMillis(1L)
                        .build()));
        assertThrows(InfrastructureCatalogException.class, () -> service.reconcile(source,
                InfrastructureScanBatch.success(Collections.emptyList(), null, 1L)));
        assertThrows(InfrastructureCatalogException.class, () -> service.reconcile(source,
                InfrastructureScanBatch.success(Collections.emptyList(), ATTEMPTED_AT, -1L)));

        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void invalidVerificationBoundaryFailsClosed() {
        assertThrows(InfrastructureCatalogException.class, () -> service.recordVerification(null));
        assertThrows(InfrastructureCatalogException.class, () -> service.recordVerification(
                InfrastructureVerificationResult.builder()
                        .status(InfrastructureVerificationStatus.FOUND)
                        .sourceKey(" ")
                        .resourceKey("resource-seen")
                        .attemptedAt(ATTEMPTED_AT)
                        .build()));
        assertThrows(InfrastructureCatalogException.class, () -> service.recordVerification(
                InfrastructureVerificationResult.builder()
                        .status(InfrastructureVerificationStatus.FOUND)
                        .sourceKey(source.getSourceKey())
                        .resourceKey("resource-seen")
                        .attemptedAt(null)
                        .build()));

        verifyNoInteractions(catalogMapper, scanStateMapper);
    }

    @Test
    void fixedMissingThresholdIsPrivateStaticFinalAndNotConfigurable() throws Exception {
        Field threshold = InfrastructureResourceCatalogServiceImpl.class
                .getDeclaredField("MISSING_SUCCESS_THRESHOLD");
        assertTrue(Modifier.isPrivate(threshold.getModifiers()));
        assertTrue(Modifier.isStatic(threshold.getModifiers()));
        assertTrue(Modifier.isFinal(threshold.getModifiers()));
        threshold.setAccessible(true);
        assertEquals(2, threshold.get(null));
        for (Constructor<?> constructor : InfrastructureResourceCatalogServiceImpl.class.getDeclaredConstructors()) {
            assertFalse(Arrays.asList(constructor.getParameterTypes()).contains(int.class));
            assertFalse(Arrays.asList(constructor.getParameterTypes()).contains(Integer.class));
        }
    }

    private static InfrastructureResourceCatalog existing(String resourceKey) {
        InfrastructureResourceCatalog row = new InfrastructureResourceCatalog();
        row.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        row.setResourceKey(resourceKey);
        row.setActive(true);
        row.setConsecutiveMissingCount(1);
        return row;
    }

    /** T13 投影夹具：reconcile 存量比对只取关键列。 */
    private static InfrastructureResourceCatalogKeyProjection existingKey(String resourceKey) {
        InfrastructureResourceCatalogKeyProjection row = new InfrastructureResourceCatalogKeyProjection();
        row.setResourceKey(resourceKey);
        return row;
    }

    private static List<InfrastructureResourceCatalogKeyProjection> keys(String... resourceKeys) {
        List<InfrastructureResourceCatalogKeyProjection> rows = new ArrayList<>();
        for (String key : resourceKeys) {
            rows.add(existingKey(key));
        }
        return rows;
    }

    @Test
    void failedReconcileEscalatesBackoffFromPreviousFailures() {
        // T14：二连败——旧行 failures=1 → 新 failures=2，next=attemptedAt+600s
        InfrastructureResourceScanState previous = new InfrastructureResourceScanState();
        previous.setSourceKey(source.getSourceKey());
        previous.setConsecutiveFailures(1);
        when(scanStateMapper.selectBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(previous));

        service.reconcile(source, InfrastructureScanBatch.failed(
                InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, ATTEMPTED_AT));

        ArgumentCaptor<InfrastructureResourceScanState> state =
                ArgumentCaptor.forClass(InfrastructureResourceScanState.class);
        verify(scanStateMapper).upsert(state.capture());
        assertEquals(Integer.valueOf(2), state.getValue().getConsecutiveFailures());
        assertEquals(UPDATE_TIME.plusSeconds(600), state.getValue().getNextAttemptAfter());
    }

    @Test
    void successReconcileResetsBackoff() {
        // T14：成功（或 PARTIAL 有产出）即复位——failures=0 且 next=null
        InfrastructureResourceScanState previous = new InfrastructureResourceScanState();
        previous.setSourceKey(source.getSourceKey());
        previous.setConsecutiveFailures(5);
        previous.setNextAttemptAfter(UPDATE_TIME);
        when(scanStateMapper.selectBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(previous));
        when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey()))
                .thenReturn(Collections.emptyList());

        service.reconcile(source, InfrastructureScanBatch.success(
                Collections.emptyList(), ATTEMPTED_AT, 0L));

        ArgumentCaptor<InfrastructureResourceScanState> state =
                ArgumentCaptor.forClass(InfrastructureResourceScanState.class);
        verify(scanStateMapper).upsert(state.capture());
        assertEquals(Integer.valueOf(0), state.getValue().getConsecutiveFailures());
        assertNull(state.getValue().getNextAttemptAfter());
    }

    @Test
    void partialWithInstanceOnlyRowEscalatesBackoff() {
        // 深扫失败前必先放入 INSTANCE 行——「仅 INSTANCE 的 PARTIAL」= 连不上/列不出,
        // 必须算失败进 T14 退避;否则退避被永久中和,网络长期不通的源每轮(5min)重复扫描报错
        InfrastructureResourceScanState previous = new InfrastructureResourceScanState();
        previous.setSourceKey(source.getSourceKey());
        previous.setConsecutiveFailures(2);
        when(scanStateMapper.selectBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(previous));
        ScannedInfrastructureResource instance = resource(
                InfrastructureResourceType.INSTANCE, "registered-instance", "");
        when(keyFactory.resourceKey(source, instance)).thenReturn("resource-instance");
        lenient().when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey()))
                .thenReturn(Collections.emptyList());

        service.reconcile(source, InfrastructureScanBatch.partial(
                Collections.singletonList(instance),
                InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE, ATTEMPTED_AT, 25L));

        ArgumentCaptor<InfrastructureResourceScanState> state =
                ArgumentCaptor.forClass(InfrastructureResourceScanState.class);
        verify(scanStateMapper).upsert(state.capture());
        assertEquals(Integer.valueOf(3), state.getValue().getConsecutiveFailures());
        assertEquals(UPDATE_TIME.plusSeconds(1200), state.getValue().getNextAttemptAfter());
    }

    @Test
    void partialWithSubstantiveResourcesStillResetsBackoff() {
        // 对照侧:拿到实质产出(非仅 INSTANCE 行)的 PARTIAL 仍是成功语义,退避复位
        InfrastructureResourceScanState previous = new InfrastructureResourceScanState();
        previous.setSourceKey(source.getSourceKey());
        previous.setConsecutiveFailures(1);
        when(scanStateMapper.selectBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(previous));
        ScannedInfrastructureResource table = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("orders")
                .parentPath("trade")
                .structureFingerprint(repeat('c', 64))
                .safeAttributes(Collections.emptyMap())
                .build();
        when(keyFactory.resourceKey(source, table)).thenReturn("resource-orders");
        lenient().when(keyFactory.logicalFamilyKey(
                source.getProductType(), table.getResourceType(),
                table.getParentPath(), table.getLogicalResourceName()))
                .thenReturn(repeat('d', 64));
        lenient().when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey()))
                .thenReturn(Collections.emptyList());

        service.reconcile(source, InfrastructureScanBatch.partial(
                Collections.singletonList(table),
                InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L));

        ArgumentCaptor<InfrastructureResourceScanState> state =
                ArgumentCaptor.forClass(InfrastructureResourceScanState.class);
        verify(scanStateMapper).upsert(state.capture());
        assertEquals(Integer.valueOf(0), state.getValue().getConsecutiveFailures());
        assertNull(state.getValue().getNextAttemptAfter());
    }

    @Test
    void missingUpdatesAreBatchedByThousand() {
        // T13：大来源的缺失标记不再单条巨型 IN——每批 ≤1000，总量守恒
        ScannedInfrastructureResource seen = resource(
                InfrastructureResourceType.INSTANCE, "seen-instance", "");
        when(keyFactory.resourceKey(source, seen)).thenReturn("resource-seen");
        List<InfrastructureResourceCatalogKeyProjection> stale = new ArrayList<>();
        for (int index = 0; index < 3_000; index++) {
            stale.add(existingKey("stale-" + index));
        }
        when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey())).thenReturn(stale);

        service.reconcile(source, InfrastructureScanBatch.success(
                Collections.singletonList(seen), ATTEMPTED_AT, 25L));

        ArgumentCaptor<List<String>> batches = ArgumentCaptor.forClass(List.class);
        verify(catalogMapper, times(3)).incrementMissing(
                eq(InfrastructureCatalogOrigin.REAL), batches.capture(), any());
        int total = 0;
        for (List<String> batch : batches.getAllValues()) {
            assertTrue(batch.size() <= 1_000);
            total += batch.size();
        }
        assertEquals(3_000, total);
        verify(catalogMapper, times(3)).markInactive(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), eq(2), any());
    }

    @Test
    void crossSourceAdoptionRewritesRowWhenConfirmedSiblingsExistInOtherSources() {
        // 审计缺口② tier a：A 源孤行 sec_indicator_supplement_1（桶内候选 <2 永远未确认），
        // 其他源已有同名已确认分片族 → 收养改写，族键与 keyFactory 计算一致。
        ScannedInfrastructureResource table = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("sec_indicator_supplement_1")
                .parentPath("trade")
                .safeAttributes(Collections.emptyMap())
                .build();
        when(keyFactory.resourceKey(source, table)).thenReturn("resource-supplement-1");
        // toEntities 阶段按未确认名先算一次族键（收养后将被覆盖）
        lenient().when(keyFactory.logicalFamilyKey(
                source.getProductType(), InfrastructureResourceType.TABLE,
                "trade", "sec_indicator_supplement_1")).thenReturn(repeat('e', 64));
        when(catalogMapper.countConfirmedShardSiblings(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey(),
                source.getProductType(), "trade", "sec_indicator_supplement"))
                .thenReturn(1);
        lenient().when(keyFactory.logicalFamilyKey(
                source.getProductType(), InfrastructureResourceType.TABLE,
                "trade", "sec_indicator_supplement")).thenReturn(repeat('d', 64));

        service.reconcile(source, InfrastructureScanBatch.partial(
                Collections.singletonList(table),
                InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L));

        ArgumentCaptor<List<InfrastructureResourceCatalog>> rows =
                ArgumentCaptor.forClass(List.class);
        verify(catalogMapper).upsertBatch(rows.capture());
        InfrastructureResourceCatalog row = rows.getValue().get(0);
        assertEquals("sec_indicator_supplement", row.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.NUMERIC_SLOT, row.getShardPattern());
        assertEquals(repeat('d', 64), row.getLogicalFamilyKey());
        verify(catalogMapper, never()).findIsolatedShardPeers(
                any(), anyString(), any(), any(), anyString());
    }

    /**
     * 2.0.173：同一逻辑族的多张孤悬分表只跑一次 tier-a 计数——此前每张表一次 130 万行 count(*)，
     * 数千次重 COUNT 在负载期 timeout。缓存后证据按族复用，收养结果不变。
     */
    @Test
    void crossSourceAdoptionCountsOncePerLogicalFamily() {
        ScannedInfrastructureResource first = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("sec_indicator_supplement_1")
                .parentPath("trade")
                .safeAttributes(Collections.emptyMap())
                .build();
        ScannedInfrastructureResource second = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("sec_indicator_supplement_2")
                .parentPath("trade")
                .safeAttributes(Collections.emptyMap())
                .build();
        when(keyFactory.resourceKey(source, first)).thenReturn("resource-supplement-1");
        when(keyFactory.resourceKey(source, second)).thenReturn("resource-supplement-2");
        lenient().when(keyFactory.logicalFamilyKey(
                source.getProductType(), InfrastructureResourceType.TABLE,
                "trade", "sec_indicator_supplement_1")).thenReturn(repeat('e', 64));
        lenient().when(keyFactory.logicalFamilyKey(
                source.getProductType(), InfrastructureResourceType.TABLE,
                "trade", "sec_indicator_supplement_2")).thenReturn(repeat('e', 64));
        lenient().when(keyFactory.logicalFamilyKey(
                source.getProductType(), InfrastructureResourceType.TABLE,
                "trade", "sec_indicator_supplement")).thenReturn(repeat('d', 64));
        when(catalogMapper.countConfirmedShardSiblings(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey(),
                source.getProductType(), "trade", "sec_indicator_supplement"))
                .thenReturn(1);

        service.reconcile(source, InfrastructureScanBatch.partial(
                Arrays.asList(first, second),
                InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L));

        ArgumentCaptor<List<InfrastructureResourceCatalog>> rows =
                ArgumentCaptor.forClass(List.class);
        verify(catalogMapper).upsertBatch(rows.capture());
        assertEquals(2, rows.getValue().size());
        for (InfrastructureResourceCatalog row : rows.getValue()) {
            assertEquals("sec_indicator_supplement", row.getLogicalResourceName());
        }
        verify(catalogMapper, times(1)).countConfirmedShardSiblings(
                eq(InfrastructureCatalogOrigin.REAL), eq(source.getSourceKey()),
                eq(source.getProductType()), eq("trade"), eq("sec_indicator_supplement"));
    }

    /**
     * 2.0.178：单源资源数超过 adoption-max-batch（默认 5000）时跳过跨源收养——
     * 4 万表库一轮按族数百次百万行 COUNT 会 statement timeout、整批 reconcile 失败；
     * 收养只是兜底校正，大库直接跳过，upsert 照常。
     */
    @Test
    void largeBatchSkipsCrossSourceAdoption() {
        List<ScannedInfrastructureResource> tables = new ArrayList<>();
        for (int index = 0; index <= 5_000; index++) {
            tables.add(ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.TABLE)
                    .resourceName("trade_queue_" + index)
                    .parentPath("trade")
                    .safeAttributes(Collections.emptyMap())
                    .build());
        }
        when(keyFactory.resourceKey(any(), any())).thenAnswer(inv -> {
            ScannedInfrastructureResource resource = inv.getArgument(1);
            return "rk-" + resource.getResourceName();
        });
        lenient().when(keyFactory.logicalFamilyKey(any(), any(), any(), any()))
                .thenReturn(repeat('a', 64));
        when(catalogMapper.selectActiveKeysBySourceKey(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey()))
                .thenReturn(Collections.emptyList());

        service.reconcile(source, InfrastructureScanBatch.success(
                tables, ATTEMPTED_AT, 900L));

        verify(catalogMapper, never()).countConfirmedShardSiblings(
                any(), anyString(), any(), any(), anyString());
        verify(catalogMapper, never()).findIsolatedShardPeers(
                any(), anyString(), any(), any(), anyString());
        verify(catalogMapper, atLeastOnce()).upsertBatch(anyList());
    }

    @Test
    void crossSourceAdoptionFallsBackToIsolatedPeerWithSameShape() {
        // 审计缺口② tier b：tier a 无已确认兄弟，但 B 源同样孤悬的 _2 同形态同伴 → 收养。
        ScannedInfrastructureResource table = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("sec_indicator_supplement_1")
                .parentPath("trade")
                .safeAttributes(Collections.emptyMap())
                .build();
        when(keyFactory.resourceKey(source, table)).thenReturn("resource-supplement-1");
        lenient().when(keyFactory.logicalFamilyKey(
                source.getProductType(), InfrastructureResourceType.TABLE,
                "trade", "sec_indicator_supplement_1")).thenReturn(repeat('e', 64));
        when(catalogMapper.countConfirmedShardSiblings(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey(),
                source.getProductType(), "trade", "sec_indicator_supplement"))
                .thenReturn(0);
        // 前缀查询参数：下划线必须已转义 `\_`
        when(catalogMapper.findIsolatedShardPeers(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey(),
                source.getProductType(), "trade", "sec\\_indicator\\_supplement%"))
                .thenReturn(Collections.singletonList("sec_indicator_supplement_2"));
        lenient().when(keyFactory.logicalFamilyKey(
                source.getProductType(), InfrastructureResourceType.TABLE,
                "trade", "sec_indicator_supplement")).thenReturn(repeat('d', 64));

        service.reconcile(source, InfrastructureScanBatch.partial(
                Collections.singletonList(table),
                InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L));

        ArgumentCaptor<List<InfrastructureResourceCatalog>> rows =
                ArgumentCaptor.forClass(List.class);
        verify(catalogMapper).upsertBatch(rows.capture());
        InfrastructureResourceCatalog row = rows.getValue().get(0);
        assertEquals("sec_indicator_supplement", row.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.NUMERIC_SLOT, row.getShardPattern());
        assertEquals(repeat('d', 64), row.getLogicalFamilyKey());
    }

    @Test
    void crossSourceAdoptionSkipsPeerWhoseNameShapeDisagrees() {
        // tier a 无、tier b 同伴名形态不符（xxx_pX 非 candidate）→ 不收养、行保持原样。
        ScannedInfrastructureResource table = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("sec_indicator_supplement_1")
                .parentPath("trade")
                .safeAttributes(Collections.emptyMap())
                .build();
        when(keyFactory.resourceKey(source, table)).thenReturn("resource-supplement-1");
        when(catalogMapper.countConfirmedShardSiblings(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey(),
                source.getProductType(), "trade", "sec_indicator_supplement"))
                .thenReturn(0);
        when(catalogMapper.findIsolatedShardPeers(
                InfrastructureCatalogOrigin.REAL, source.getSourceKey(),
                source.getProductType(), "trade", "sec\\_indicator\\_supplement%"))
                .thenReturn(Collections.singletonList("sec_indicator_supplement_pX"));

        service.reconcile(source, InfrastructureScanBatch.partial(
                Collections.singletonList(table),
                InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L));

        ArgumentCaptor<List<InfrastructureResourceCatalog>> rows =
                ArgumentCaptor.forClass(List.class);
        verify(catalogMapper).upsertBatch(rows.capture());
        InfrastructureResourceCatalog row = rows.getValue().get(0);
        assertEquals("sec_indicator_supplement_1", row.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.PHYSICAL_ONLY, row.getShardPattern());
        assertNull(row.getLogicalFamilyKey());
    }

    @Test
    void crossSourceAdoptionNeverTouchesMapperForNonCandidateRows() {
        // 非 candidate 未确认行（含 ALNUM 假阳性 tb_penghai_test_user1）→ 完全不触发收养 SQL。
        ScannedInfrastructureResource plain = resource(
                InfrastructureResourceType.TABLE, "orders", "trade");
        ScannedInfrastructureResource alnum = resource(
                InfrastructureResourceType.TABLE, "tb_penghai_test_user1", "trade");
        when(keyFactory.resourceKey(source, plain)).thenReturn("resource-orders");
        when(keyFactory.resourceKey(source, alnum)).thenReturn("resource-alnum");

        service.reconcile(source, InfrastructureScanBatch.partial(
                Arrays.asList(plain, alnum),
                InfrastructureCatalogErrorCode.SOURCE_PARTIAL, ATTEMPTED_AT, 25L));

        verify(catalogMapper, never()).countConfirmedShardSiblings(
                any(), anyString(), any(), any(), anyString());
        verify(catalogMapper, never()).findIsolatedShardPeers(
                any(), anyString(), any(), any(), anyString());
    }

    private static ScannedInfrastructureResource resource(
            InfrastructureResourceType type, String name, String parentPath) {
        return ScannedInfrastructureResource.builder()
                .resourceType(type)
                .resourceName(name)
                .parentPath(parentPath)
                .safeAttributes(Collections.emptyMap())
                .build();
    }

    private static InfrastructureSource source() {
        return InfrastructureSource.builder()
                .sourceKey("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
                .providerType(InfrastructureProviderType.NACOS)
                .environment("uat")
                .regionId("cn-test-1")
                .productType(InfrastructureProductType.MYSQL)
                .registrationAlias("trusted-nacos")
                .instanceId("instance-a")
                .instanceName("Instance A")
                .clusterAlias("instance-a")
                .namespaceId("namespace-a")
                .namespaceName("Namespace A")
                .group("DATABASE_GROUP")
                .dataId("database-a")
                .connectionLocator(new SourceLocator(
                        "infra-" + repeat('a', 64), repeat('b', 64),
                        "cn-test-1", "instance-a", "Instance A",
                        "namespace-a", "Namespace A", "DATABASE_GROUP", "database-a",
                        "properties", "DATABASE", InfrastructureProductType.MYSQL.name()))
                .safeAttributes(Collections.singletonMap("displayName", "Instance A"))
                .build();
    }

    private static InfrastructureSource withLocator(
            InfrastructureSource source, SourceLocator locator) {
        return InfrastructureSource.builder()
                .sourceKey(source.getSourceKey())
                .providerType(source.getProviderType())
                .environment(source.getEnvironment())
                .regionId(source.getRegionId())
                .productType(source.getProductType())
                .registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName())
                .clusterAlias(source.getClusterAlias())
                .namespaceId(source.getNamespaceId())
                .namespaceName(source.getNamespaceName())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .connectionLocator(locator)
                .safeAttributes(source.getSafeAttributes())
                .build();
    }

    private static String repeat(char value, int count) {
        StringBuilder result = new StringBuilder(count);
        for (int index = 0; index < count; index++) {
            result.append(value);
        }
        return result.toString();
    }
}
