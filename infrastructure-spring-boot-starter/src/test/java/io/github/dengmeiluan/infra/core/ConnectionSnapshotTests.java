package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfraUnifiedSearchDocMaintainer;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshot;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSourceState;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSearchDocMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionOptionsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionSourceStatusVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureSecretCopyRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureSecretRevealRequest;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache.CachedSnapshot;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache.DiscoveryKey;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import jakarta.validation.constraints.NotBlank;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.stream.Collectors;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;

/**
 * ConnectionSnapshotTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureConnectionSnapshotStoreImplTest
 * @see InfrastructureConnectionSnapshotCacheTest
 * @see InfrastructureConnectionSnapshotCodecTest
 * @see ConnectionSnapshotHealthProjectionTest
 */
@Suite
@SelectClasses({ConnectionSnapshotTests.InfrastructureConnectionSnapshotStoreImplTest.class, ConnectionSnapshotTests.InfrastructureConnectionSnapshotCacheTest.class, ConnectionSnapshotTests.InfrastructureConnectionSnapshotCodecTest.class, ConnectionSnapshotTests.ConnectionSnapshotHealthProjectionTest.class})
public final class ConnectionSnapshotTests {
    private ConnectionSnapshotTests() {
    }

    // ──── InfrastructureConnectionSnapshotStoreImplTest ────

    /**
     * Requirements: SNAP-02, SNAP-04, SNAP-05, SNAP-08, SNAP-09, SNAP-10, DB-03, DB-04.
     *
     * The store is the only durable fact source for the connection center. It
     * must publish a candidate snapshot atomically without ever deleting or
     * mutating the previous publication, restore the L1 cache after a restart
     * from published rows only, and persist safe source states without losing
     * the last successful refresh time on failure.
     */
    static class InfrastructureConnectionSnapshotStoreImplTest {

        private static final Instant ATTEMPT_AT = Instant.parse("2026-07-31T02:00:00Z");
        private static final Instant SUCCESS_AT = Instant.parse("2026-07-31T01:00:00Z");
        private static final Instant L1_EXPIRES_AT = Instant.parse("2026-07-31T02:05:00Z");

        private final InfrastructureConnectionSnapshotMapper mapper =
                mock(InfrastructureConnectionSnapshotMapper.class);
        private final InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        private final InfrastructureConnectionSnapshotCodec codec =
                new InfrastructureConnectionSnapshotCodec(new ObjectMapper());
        private final io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper facetMapper =
                mock(io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper.class);
        private final InfrastructureFacetValueRebuildService facetRebuildService =
                new InfrastructureFacetValueRebuildService(facetMapper, codec);
        /** 统一搜索文档维护方（V11）：本类既有用例不关心它，替身即可；接线由
         *  InfraUnifiedSearchDocMaintainerTest 与 UnifiedSearchDocWiringTest 覆盖。 */
        private final InfraUnifiedSearchDocMaintainer unifiedDocMaintainer =
                mock(InfraUnifiedSearchDocMaintainer.class);
        private final InfrastructureConnectionSnapshotStoreImpl store =
                new InfrastructureConnectionSnapshotStoreImpl(mapper, docMapper, codec,
                        facetRebuildService, unifiedDocMaintainer,
                        new TransactionTemplate(mock(PlatformTransactionManager.class)));

        @Test
        void loadPublishedReturnsEmptyWhenThereIsNoPublishedRow() {
            when(mapper.selectPublishedSnapshot()).thenReturn(null);

            assertFalse(store.loadPublished(L1_EXPIRES_AT).isPresent());

            verify(mapper, never()).selectRecordsBySnapshotId(any());
        }

        @Test
        void loadPublishedRebuildsRecordsOptionsWarningsSourceStatesAndLocators() {
            InfrastructureConnectionVO masked = maskedRecord();
            InfrastructureConnectionSnapshot header = publishedHeader(7L);
            when(mapper.selectPublishedSnapshot()).thenReturn(header);
            when(mapper.selectRecordsBySnapshotId(7L))
                    .thenReturn(Collections.singletonList(persistedRecord(7L, masked)));
            when(mapper.selectAllSourceStates())
                    .thenReturn(Collections.singletonList(persistedSourceState(
                            "FAILED", local(SUCCESS_AT))));

            Optional<InfrastructureConnectionSnapshotCache.CachedSnapshot> loaded =
                    store.loadPublished(L1_EXPIRES_AT);

            assertTrue(loaded.isPresent());
            InfrastructureConnectionSnapshotCache.CachedSnapshot snapshot = loaded.get();
            assertEquals(L1_EXPIRES_AT, snapshot.getExpiresAt());

            InfrastructureConnectionListVO list = snapshot.getList();
            assertTrue(list.isFromCache());
            assertEquals("snapshot-v1", list.getSnapshotVersion());
            assertEquals(ATTEMPT_AT, list.getLastAttemptAt());
            assertEquals(SUCCESS_AT, list.getLastSuccessfulRefreshAt());
            assertEquals(L1_EXPIRES_AT, list.getCacheExpiresAt());
            assertEquals(safeOptions(), list.getOptions());
            assertEquals(Collections.singletonList("safe warning"), list.getWarnings());

            // Verification conclusions live in safe columns and must override
            // the values captured inside record_json at staging time.
            assertEquals(1, list.getRecords().size());
            InfrastructureConnectionVO expected = masked.toBuilder()
                    .connectivityStatus("UNREACHABLE")
                    .reasonCode("CONNECT_TIMEOUT")
                    .lastVerifiedAt(ATTEMPT_AT)
                    .latencyMs(77L)
                    .verificationOrigin("LIVE")
                    .verificationReusableUntil(null)
                    .build();
            assertEquals(expected, list.getRecords().get(0));

            SourceLocator locator = snapshot.getLocators().get("conn-1");
            assertNotNull(locator);
            // 75 轮：读侧 locator 的 sourceKey 是行五坐标重算的旧摘要键（requireSource
            // 口径），不再等于落库列的 canonical key——落库列语义归 JOIN，读侧语义归校验
            assertEquals(InfrastructureSourceKeyDigest.digest(
                    "cn-test", "mse-id", "ns-id", "public", "mysql_conn.properties"),
                    locator.getConnectionSourceKey());
            assertEquals("cn-test", locator.getRegionId());
            assertEquals("mse-id", locator.getInstanceId());
            assertEquals("mse-test", locator.getInstanceName());
            assertEquals("ns-id", locator.getNamespaceId());
            assertEquals("qa", locator.getNamespace());
            assertEquals("public", locator.getGroup());
            assertEquals("mysql_conn.properties", locator.getDataId());
            assertEquals("properties", locator.getConfigFormat());
            assertEquals("DATABASE", locator.getCategory());
            assertEquals("MYSQL", locator.getProductType());

            assertEquals(1, list.getSourceStatuses().size());
            InfrastructureConnectionSourceStatusVO status = list.getSourceStatuses().get(0);
            assertEquals("persisted-source-key", status.getSourceKey());
            assertEquals("ALIYUN / mse-test / qa", status.getSourceDisplayName());
            assertTrue(status.isConfigured());
            assertFalse(status.isAvailable());
            assertTrue(status.isStale());
            assertEquals(ATTEMPT_AT, status.getLastAttemptAt());
            assertEquals(SUCCESS_AT, status.getLastSuccessfulAt());
            assertEquals("SOURCE_REFRESH_FAILED", status.getReasonCode());
        }

        @Test
        void locatorReadFromCanonicalKeyedRowStillSatisfiesRequireSourceDigest() {
            // 75 轮产线事故回归：2.0.53 第八轮落库改 canonical key 后，重启/列表缓存过期
            // 的 reveal 兜底路径把 canonical 当旧摘要带回 requireSource——「连接定位信息
            // 无效」恒 400。修复=读侧重算；本测试钉住「canonical 落库行反序列化出的
            // locator，其 sourceKey/connectionId 与 resolver 旧摘要口径完全自洽」。
            InfrastructureConnectionVO masked = maskedRecord();
            InfrastructureConnectionSnapshot header = publishedHeader(7L);
            when(mapper.selectPublishedSnapshot()).thenReturn(header);
            when(mapper.selectRecordsBySnapshotId(7L))
                    .thenReturn(Collections.singletonList(persistedRecord(7L, masked)));
            when(mapper.selectAllSourceStates()).thenReturn(Collections.emptyList());

            Optional<InfrastructureConnectionSnapshotCache.CachedSnapshot> loaded =
                    store.loadPublished(L1_EXPIRES_AT);
            assertTrue(loaded.isPresent());
            SourceLocator locator = loaded.get().getLocators().get("conn-1");

            String legacySourceKey = InfrastructureSourceKeyDigest.digest(
                    "cn-test", "mse-id", "ns-id", "public", "mysql_conn.properties");
            assertEquals(legacySourceKey, locator.getConnectionSourceKey());
            // connectionId 的第二道闸（requireSource 重算 expectedConnectionId）同构自洽：
            // 行的 instanceName/namespace/format/category/productType 发布时逐字段来自
            // 同一个 locator（stagedRecords 530-540），重算输入与实时链路 source() 恒等。
        }

        /**
         * 健康结论落在派生列上（Task 4），record_json 里没有——恢复 VO 时必须从安全列投影过去，
         * 且 healthNextActionLabel 由文案层从动作码派生（列里不存标签，避免文案改版要重刷快照）。
         */
        @Test
        void loadPublishedProjectsDurableHealthConclusionOntoRestoredRecord() {
            InfrastructureConnectionVO masked = maskedRecord();
            InfrastructureConnectionSnapshotRecord row = persistedRecord(7L, masked);
            row.setHealthState("BLOCKED");
            row.setHealthReasonCode("CREDENTIAL_FIELD_MISSING");
            row.setHealthReasonText("凭据里缺 password 字段，连接串拼不出来");
            row.setHealthNextAction("COMPLETE_CREDENTIAL");
            when(mapper.selectPublishedSnapshot()).thenReturn(publishedHeader(7L));
            when(mapper.selectRecordsBySnapshotId(7L)).thenReturn(Collections.singletonList(row));

            InfrastructureConnectionVO restored = store.loadPublished(L1_EXPIRES_AT)
                    .get().getList().getRecords().get(0);

            assertEquals("BLOCKED", restored.getHealthState());
            assertEquals("CREDENTIAL_FIELD_MISSING", restored.getHealthReasonCode());
            assertEquals("凭据里缺 password 字段，连接串拼不出来", restored.getHealthReasonText());
            assertEquals("COMPLETE_CREDENTIAL", restored.getHealthNextAction());
            assertEquals("补全凭据", restored.getHealthNextActionLabel());
        }

        /** 健康即沉默：动作码为 NONE 时标签为 null，前端不得渲染按钮。 */
        @Test
        void healthyRecordCarriesNoNarrationAndNoActionLabel() {
            InfrastructureConnectionVO masked = maskedRecord();
            InfrastructureConnectionSnapshotRecord row = persistedRecord(7L, masked);
            row.setHealthState("HEALTHY");
            row.setHealthReasonCode(null);
            row.setHealthReasonText(null);
            row.setHealthNextAction("NONE");
            when(mapper.selectPublishedSnapshot()).thenReturn(publishedHeader(7L));
            when(mapper.selectRecordsBySnapshotId(7L)).thenReturn(Collections.singletonList(row));

            InfrastructureConnectionVO restored = store.loadPublished(L1_EXPIRES_AT)
                    .get().getList().getRecords().get(0);

            assertEquals("HEALTHY", restored.getHealthState());
            assertNull(restored.getHealthReasonCode());
            assertNull(restored.getHealthReasonText());
            assertEquals("NONE", restored.getHealthNextAction());
            assertNull(restored.getHealthNextActionLabel());
        }

        /**
         * facet 值域必须与快照发布同事务重算：否则命令面板会在窗口期内搜到旧快照的候选值，
         * 用户点进去的筛选条件命中零条，而界面上看不出为什么。
         */
        @Test
        void publishRebuildsFacetValuesInsideThePublicationTransaction() {
            stubGeneratedSnapshotId(100L);
            when(mapper.selectPublishedSnapshotForUpdate()).thenReturn(null);
            when(mapper.insertSnapshotRecords(anyList())).thenReturn(1);
            when(mapper.markSnapshotPublished(eq(100L), any())).thenReturn(1);
            when(mapper.selectRecordsBySnapshotId(100L))
                    .thenReturn(Collections.singletonList(persistedRecord(100L, maskedRecord())));

            InfrastructureConnectionVO masked = maskedRecord();
            store.publish(listOf(masked), locatorsFor(masked), L1_EXPIRES_AT);

            InOrder facetOrder = inOrder(facetMapper);
            facetOrder.verify(facetMapper).deleteBySnapshotVersion("snapshot-v1");
            @SuppressWarnings({"unchecked", "rawtypes"})
            ArgumentCaptor<List<io.github.dengmeiluan.infra.entity.InfrastructureFacetValue>> facets =
                    ArgumentCaptor.forClass((Class) List.class);
            facetOrder.verify(facetMapper).batchInsert(facets.capture());

            Map<String, String> labelByDimensionValue = new LinkedHashMap<>();
            for (io.github.dengmeiluan.infra.entity.InfrastructureFacetValue facet : facets.getValue()) {
                assertEquals("snapshot-v1", facet.getSnapshotVersion());
                assertNotNull(facet.getLabel());
                labelByDimensionValue.put(facet.getDimension() + "=" + facet.getValue(), facet.getLabel());
            }
            // 投影列维度与 record_json 提升维度都要落库。
            assertEquals("QA", labelByDimensionValue.get("environment=qa"));
            assertEquals("阿里云", labelByDimensionValue.get("providerType=ALIYUN"));
            assertTrue(labelByDimensionValue.containsKey("group=public"));
        }

        @Test
        void publishStagesBuildingRecordsThenSupersedesAndPublishesInOrder() {        stubGeneratedSnapshotId(100L);
            InfrastructureConnectionSnapshot previous = publishedHeader(50L);
            when(mapper.selectPublishedSnapshotForUpdate()).thenReturn(previous);
            when(mapper.insertSnapshotRecords(anyList())).thenReturn(1);
            when(mapper.markPublishedSnapshotSuperseded(eq(50L), any())).thenReturn(1);
            when(mapper.markSnapshotPublished(eq(100L), any())).thenReturn(1);
            when(mapper.selectRecordsBySnapshotId(100L))
                    .thenReturn(Collections.singletonList(persistedRecord(100L, maskedRecord())));

            InfrastructureConnectionVO masked = maskedRecord();
            store.publish(listOf(masked), locatorsFor(masked), L1_EXPIRES_AT);

            InOrder order = inOrder(mapper);
            order.verify(mapper).insertBuildingSnapshot(any());
            order.verify(mapper).insertSnapshotRecords(anyList());
            order.verify(mapper).selectPublishedSnapshotForUpdate();
            order.verify(mapper).markPublishedSnapshotSuperseded(
                    eq(50L), any(LocalDateTime.class));
            order.verify(mapper).markSnapshotPublished(eq(100L), any(LocalDateTime.class));
            verify(mapper, never()).deleteBuildingSnapshot(any());

            ArgumentCaptor<InfrastructureConnectionSnapshot> header =
                    ArgumentCaptor.forClass(InfrastructureConnectionSnapshot.class);
            verify(mapper).insertBuildingSnapshot(header.capture());
            assertEquals("snapshot-v1", header.getValue().getSnapshotVersion());
            assertEquals(Integer.valueOf(1), header.getValue().getRecordCount());
            assertEquals(local(ATTEMPT_AT), header.getValue().getLastAttemptAt());
            assertEquals(local(SUCCESS_AT), header.getValue().getLastSuccessAt());
            assertEquals(Collections.singletonList("safe warning"),
                    codec.decodeWarnings(header.getValue().getWarningsJson()));
            assertEquals(safeOptions(), codec.decodeOptions(header.getValue().getOptionsJson()));

            @SuppressWarnings({"unchecked", "rawtypes"})
            ArgumentCaptor<List<InfrastructureConnectionSnapshotRecord>> records =
                    ArgumentCaptor.forClass((Class) List.class);
            verify(mapper).insertSnapshotRecords(records.capture());
            assertEquals(1, records.getValue().size());
            InfrastructureConnectionSnapshotRecord record = records.getValue().get(0);
            assertEquals(Long.valueOf(100L), record.getSnapshotId());
            assertEquals("conn-1", record.getConnectionId());
            // 2.0.53 第八轮：connection_source_key 必须是扫描侧 canonical key
            // （KeyFactory 派生，与 infra_resource_catalog.source_key 同键空间）——
            // 此前存 locator 旧摘要键，与目录键空间零交集，归属资源计数读侧 JOIN 恒空
            assertEquals(
                    new io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory()
                            .nacosConnectionSourceKey("cn-test", "mse-id", "ns-id",
                                    "public", "mysql_conn.properties"),
                    record.getConnectionSourceKey());
            assertEquals("qa", record.getEnvironment());
            assertEquals("ALIYUN", record.getProviderType());
            assertEquals("MYSQL", record.getProductType());
            assertEquals("DATABASE", record.getCategory());
            assertEquals("SUCCESS", record.getParseStatus());
            assertEquals("cn-test", record.getRegionId());
            assertEquals("mse-id", record.getInstanceId());
            assertEquals("mse-test", record.getInstanceName());
            assertEquals("ns-id", record.getNamespaceId());
            assertEquals("qa", record.getNamespaceName());
            assertEquals("public", record.getConfigGroup());
            assertEquals("mysql_conn.properties", record.getDataId());
            assertEquals("properties", record.getConfigFormat());
            assertEquals(masked, codec.decodeRecord(record.getRecordJson()));

            // 连接检索投影（V5）在状态翻转事务内整行重写：清旧投影 → 全量 upsert，
            // 列口径与 V5 存量初始化一致（安全列取记录列，状态列自 record_json 提升）。
            InOrder docOrder = inOrder(docMapper);
            docOrder.verify(docMapper).deleteByOrigin("DEFAULT");
            @SuppressWarnings({"unchecked", "rawtypes"})
            ArgumentCaptor<List<InfrastructureConnectionSearchDoc>> docs =
                    ArgumentCaptor.forClass((Class) List.class);
            docOrder.verify(docMapper).upsertBatch(docs.capture());
            assertEquals(1, docs.getValue().size());
            InfrastructureConnectionSearchDoc doc = docs.getValue().get(0);
            assertEquals("DEFAULT", doc.getCatalogOrigin());
            assertEquals("conn-1", doc.getConnectionId());
            assertEquals("snapshot-v1", doc.getSnapshotVersion());
            assertEquals("conn-1 mse-test qa public mysql_conn.properties cn-test",
                    doc.getSearchText());
            // 键选择锁：namespace（legacy 键，值 ns-legacy）与 namespaceName（值 qa）差异化，
            // search_text 只取 namespaceName——误读 legacy 键会混入 ns-legacy。
            assertFalse(doc.getSearchText().contains("ns-legacy"));
            assertEquals("conn-1", doc.getNameExact());
            assertEquals("conn-1", doc.getDisplayName());
            assertEquals("qa", doc.getEnvironment());
            assertEquals("ALIYUN", doc.getProviderType());
            assertEquals("MYSQL", doc.getProductType());
            assertEquals("DATABASE", doc.getCategory());
            assertEquals("SUCCESS", doc.getParseStatus());
            assertEquals("UNREACHABLE", doc.getConnectivityStatus());
            // 2026-11-28：record_json 里没有 permissionProofStatus 时，凭据状态归一到
            // UNPROVEN 而不是 null（null 会让该行在「凭据状态」任何一档筛选里都消失，
            // 线上实测 329 条中 30 条如此）。该行 healthReasonCode=TARGET_UNREACHABLE，
            // 按既有分档规则细分为 UNPROVEN_UNREACHABLE（表示「验证未通过」）。
            assertEquals("UNPROVEN_UNREACHABLE", doc.getCredentialStatus());
            assertEquals("STANDALONE", doc.getArchitecture());
            assertEquals(local(ATTEMPT_AT), doc.getLastVerifiedAt());
            assertEquals(Long.valueOf(77L), doc.getLatencyMs());
            assertEquals(record.getRecordJson(), doc.getDetailJson());
        }

        /**
         * 🔴 <b>健康四列必须从记录表搬进投影行。</b>
         *
         * <p>这是本次修复的写入侧回归锁。Task 8 把 list/refresh 改成读投影表时没有带上
         * 健康列，而 {@code record_json}（= 投影的 {@code detail_json}）里<b>没有</b>任何
         * 健康数据（codec 刻意不编码它们），于是列表的健康五字段<b>恒为 null</b>。</p>
         *
         * <p>刻意让读回行的健康值与「按该行现状重算」<b>不同</b>（行是 UNREACHABLE，
         * 重算会得到 DEGRADED/TARGET_UNREACHABLE，而这里存的是 BLOCKED/CREDENTIAL_FIELD_MISSING）：
         * 这样断言才能区分「搬运」和「在投影侧重算」。投影必须是记录表的镜子——重算等于
         * 造出第二个健康口径，记录表存 A、投影存 B，两处必然漂移。</p>
         */
        @Test
        void projectionCarriesTheHealthColumnsFromTheRecordRowInsteadOfDerivingThemAgain() {
            stubGeneratedSnapshotId(100L);
            when(mapper.selectPublishedSnapshotForUpdate()).thenReturn(null);
            when(mapper.insertSnapshotRecords(anyList())).thenReturn(1);
            when(mapper.markSnapshotPublished(eq(100L), any())).thenReturn(1);
            InfrastructureConnectionSnapshotRecord persisted =
                    persistedRecord(100L, maskedRecord());
            persisted.setHealthState("BLOCKED");
            persisted.setHealthReasonCode("CREDENTIAL_FIELD_MISSING");
            persisted.setHealthReasonText("凭据里缺 password 字段，连接串拼不出来");
            persisted.setHealthNextAction("COMPLETE_CREDENTIAL");
            when(mapper.selectRecordsBySnapshotId(100L))
                    .thenReturn(Collections.singletonList(persisted));

            InfrastructureConnectionVO masked = maskedRecord();
            store.publish(listOf(masked), locatorsFor(masked), L1_EXPIRES_AT);

            @SuppressWarnings({"unchecked", "rawtypes"})
            ArgumentCaptor<List<InfrastructureConnectionSearchDoc>> docs =
                    ArgumentCaptor.forClass((Class) List.class);
            verify(docMapper).upsertBatch(docs.capture());
            InfrastructureConnectionSearchDoc doc = docs.getValue().get(0);
            assertEquals("BLOCKED", doc.getHealthState(),
                    "健康结论没有搬进投影行——列表的健康五字段会恒为 null");
            assertEquals("CREDENTIAL_FIELD_MISSING", doc.getHealthReasonCode());
            assertEquals("凭据里缺 password 字段，连接串拼不出来", doc.getHealthReasonText());
            assertEquals("COMPLETE_CREDENTIAL", doc.getHealthNextAction());
            // 反证：record_json 里没有健康数据，所以上面四个值只可能来自记录表列
            assertFalse(doc.getDetailJson().contains("health"),
                    "健康结论进了 record_json——落库即冻结成上次发布时刻的旧结论");
        }

        @Test
        void publishWithZeroRecordsSkipsBatchInsertAndStillPublishes() {
            stubGeneratedSnapshotId(100L);
            when(mapper.selectPublishedSnapshotForUpdate()).thenReturn(null);
            when(mapper.markSnapshotPublished(eq(100L), any())).thenReturn(1);

            store.publish(listOf(), Collections.emptyMap(), L1_EXPIRES_AT);

            verify(mapper, never()).insertSnapshotRecords(anyList());
            verify(mapper, never()).markPublishedSnapshotSuperseded(any(), any());
            verify(mapper).markSnapshotPublished(eq(100L), any(LocalDateTime.class));

            ArgumentCaptor<InfrastructureConnectionSnapshot> header =
                    ArgumentCaptor.forClass(InfrastructureConnectionSnapshot.class);
            verify(mapper).insertBuildingSnapshot(header.capture());
            assertEquals(Integer.valueOf(0), header.getValue().getRecordCount());

            // 空快照投影同步清空：deleteByOrigin 清旧投影，upsertBatch 非空契约不触发。
            verify(docMapper).deleteByOrigin("DEFAULT");
            verify(docMapper, never()).upsertBatch(anyList());
        }

        @Test
        void stagingMapperFailureDeletesCandidateAndNeverTouchesPreviousPublication() {
            stubGeneratedSnapshotId(100L);
            when(mapper.insertSnapshotRecords(anyList()))
                    .thenThrow(new IllegalStateException("staging insert failed"));

            InfrastructureConnectionVO masked = maskedRecord();
            assertThrows(IllegalStateException.class,
                    () -> store.publish(listOf(masked), locatorsFor(masked), L1_EXPIRES_AT));

            verify(mapper).deleteBuildingSnapshot(100L);
            verify(mapper, never()).markPublishedSnapshotSuperseded(any(), any());
            verify(mapper, never()).markSnapshotPublished(any(), any());
        }

        @Test
        void recordEncodingFailureDeletesCandidateAndNeverTouchesPreviousPublication() {
            stubGeneratedSnapshotId(100L);
            InfrastructureConnectionVO poisoned = maskedRecord().toBuilder()
                    .endpointSummary("password: hunter2")
                    .build();

            assertThrows(IllegalArgumentException.class,
                    () -> store.publish(listOf(poisoned), locatorsFor(poisoned), L1_EXPIRES_AT));

            verify(mapper).deleteBuildingSnapshot(100L);
            verify(mapper, never()).insertSnapshotRecords(anyList());
            verify(mapper, never()).markPublishedSnapshotSuperseded(any(), any());
            verify(mapper, never()).markSnapshotPublished(any(), any());
        }

        @Test
        void publishCarriesOverVerificationFromPreviousPublishedSnapshot() {
            // 存在旧 published 快照时，新快照 staged 行在 publish 事务内继承其验证状态。
            stubGeneratedSnapshotId(100L);
            InfrastructureConnectionSnapshot previous = publishedHeader(41L);
            when(mapper.selectPublishedSnapshotForUpdate()).thenReturn(previous);
            when(mapper.insertSnapshotRecords(anyList())).thenReturn(1);
            when(mapper.markPublishedSnapshotSuperseded(eq(41L), any())).thenReturn(1);
            when(mapper.markSnapshotPublished(eq(100L), any())).thenReturn(1);

            InfrastructureConnectionVO masked = maskedRecord();
            store.publish(listOf(masked), locatorsFor(masked), L1_EXPIRES_AT);

            verify(mapper).carryOverVerification(eq(41L), eq(100L), any());
        }

        @Test
        void publishRecomputesHealthAfterCarryOverSoContradictionsAreHealed() {
            // 2026-11-28 线上 30 条矛盾行的复现：carryOver 继承 connectivity=PERMISSION_LIMITED，
            // 而 health 仍是 staging 时按 null 算出的 VERIFICATION_NOT_APPLICABLE。
            // 发布流程必须在继承之后按最终列值重算并写回——不能沿用旧值，也不能复制旧 health
            // （旧行本身可能已经错了，复制会把错误传下去）。
            stubGeneratedSnapshotId(100L);
            when(mapper.selectPublishedSnapshotForUpdate()).thenReturn(publishedHeader(41L));
            when(mapper.insertSnapshotRecords(anyList())).thenReturn(1);
            when(mapper.markPublishedSnapshotSuperseded(eq(41L), any())).thenReturn(1);
            when(mapper.markSnapshotPublished(eq(100L), any())).thenReturn(1);
            InfrastructureConnectionVO masked = maskedRecord();
            InfrastructureConnectionSnapshotRecord poisoned = persistedRecord(100L, masked);
            poisoned.setConnectivityStatus("PERMISSION_LIMITED");
            poisoned.setReasonCode("AUTH_PERMISSION_LIMITED");
            poisoned.setHealthState("UNKNOWN");
            poisoned.setHealthReasonCode("VERIFICATION_NOT_APPLICABLE");
            poisoned.setHealthReasonText("不适用");
            poisoned.setHealthNextAction("RUN_VERIFY");
            when(mapper.selectRecordsBySnapshotId(100L))
                    .thenReturn(Collections.singletonList(poisoned));

            store.publish(listOf(masked), locatorsFor(masked), L1_EXPIRES_AT);

            verify(mapper).updateRecordHealth(eq(100L), eq("conn-1"),
                    eq("DEGRADED"), eq("AUTH_PERMISSION_LIMITED"), any(), eq("RETRY_VERIFY"));
        }

        @Test
        void publishSkipsCarryOverWhenNoPreviousSnapshot() {            stubGeneratedSnapshotId(100L);
            when(mapper.selectPublishedSnapshotForUpdate()).thenReturn(null);
            when(mapper.markSnapshotPublished(eq(100L), any())).thenReturn(1);

            InfrastructureConnectionVO masked = maskedRecord();
            store.publish(listOf(masked), locatorsFor(masked), L1_EXPIRES_AT);

            verify(mapper, never()).carryOverVerification(anyLong(), anyLong(), any());
        }

        @Test
        void publishFailsWhenCarryOverThrows() {
            // carryOver 异常 = publish 整体失败：继承失败不可静默发布
            // （spec：继承失败 = publish 失败可接受）。
            stubGeneratedSnapshotId(100L);
            InfrastructureConnectionSnapshot previous = publishedHeader(41L);
            when(mapper.selectPublishedSnapshotForUpdate()).thenReturn(previous);
            when(mapper.insertSnapshotRecords(anyList())).thenReturn(1);
            when(mapper.markPublishedSnapshotSuperseded(eq(41L), any())).thenReturn(1);
            when(mapper.carryOverVerification(anyLong(), anyLong(), any()))
                    .thenThrow(new IllegalStateException("simulated carry-over failure"));

            InfrastructureConnectionVO masked = maskedRecord();
            assertThrows(IllegalStateException.class,
                    () -> store.publish(listOf(masked), locatorsFor(masked), L1_EXPIRES_AT));

            verify(mapper, never()).markSnapshotPublished(any(), any());
            verify(mapper).deleteBuildingSnapshot(100L);
        }

        @Test
        void publicationFailureDeletesCandidateInCleanupTransaction() {
            stubGeneratedSnapshotId(100L);
            when(mapper.insertSnapshotRecords(anyList())).thenReturn(1);
            when(mapper.selectPublishedSnapshotForUpdate())
                    .thenThrow(new IllegalStateException("lock failed"));

            InfrastructureConnectionVO masked = maskedRecord();
            assertThrows(IllegalStateException.class,
                    () -> store.publish(listOf(masked), locatorsFor(masked), L1_EXPIRES_AT));

            verify(mapper).deleteBuildingSnapshot(100L);
            verify(mapper, never()).markPublishedSnapshotSuperseded(any(), any());
            verify(mapper, never()).markSnapshotPublished(any(), any());
        }

        @Test
        void publishFailsAndRollsBackWhenSearchDocUpsertFails() {
            // 投影 upsert 失败 = 发布事务整体回滚：publish 原样抛出该异常，
            // 候选 BUILDING 快照走清理事务删除，markSnapshotPublished 虽已执行但
            // 效果随同一事务回滚（读侧永不见 PUBLISHED，无中间空窗）。
            stubGeneratedSnapshotId(100L);
            when(mapper.insertSnapshotRecords(anyList())).thenReturn(1);
            when(mapper.selectPublishedSnapshotForUpdate()).thenReturn(null);
            when(mapper.markSnapshotPublished(eq(100L), any())).thenReturn(1);
            when(mapper.selectRecordsBySnapshotId(100L))
                    .thenReturn(Collections.singletonList(persistedRecord(100L, maskedRecord())));
            RuntimeException upsertFailure = new IllegalStateException("search doc upsert failed");
            doThrow(upsertFailure).when(docMapper).upsertBatch(anyList());

            InfrastructureConnectionVO masked = maskedRecord();
            IllegalStateException thrown = assertThrows(IllegalStateException.class,
                    () -> store.publish(listOf(masked), locatorsFor(masked), L1_EXPIRES_AT));

            assertSame(upsertFailure, thrown);
            // 候选 BUILDING 快照被清理（对齐 publicationFailureDeletesCandidateInCleanupTransaction）。
            verify(mapper).deleteBuildingSnapshot(100L);
            // 联合锁发布链路相对顺序：markSnapshotPublished 先执行 → 投影清旧 → upsert 抛出
            // → 失败后清理候选——翻转与投影同事务，异常即整体回滚。
            InOrder order = inOrder(mapper, docMapper);
            order.verify(mapper).markSnapshotPublished(eq(100L), any(LocalDateTime.class));
            order.verify(docMapper).deleteByOrigin("DEFAULT");
            order.verify(docMapper).upsertBatch(anyList());
            order.verify(mapper).deleteBuildingSnapshot(100L);
        }

        @Test
        void findPublishedLocatorReturnsCoordinatesFromPublishedRecordOnly() {
            when(mapper.selectPublishedRecordByConnectionId("conn-1"))
                    .thenReturn(persistedRecord(7L, maskedRecord()));

            Optional<SourceLocator> locator = store.findPublishedLocator("conn-1");

            assertTrue(locator.isPresent());
            assertEquals("conn-1", locator.get().getConnectionId());
            // 75 轮：读侧重算旧摘要键（requireSource 口径），落库列的 canonical 值不再外露
            assertEquals(InfrastructureSourceKeyDigest.digest(
                    "cn-test", "mse-id", "ns-id", "public", "mysql_conn.properties"),
                    locator.get().getConnectionSourceKey());
            assertEquals("cn-test", locator.get().getRegionId());
            assertEquals("mse-id", locator.get().getInstanceId());
            assertEquals("mse-test", locator.get().getInstanceName());
            assertEquals("ns-id", locator.get().getNamespaceId());
            assertEquals("qa", locator.get().getNamespace());
            assertEquals("public", locator.get().getGroup());
            assertEquals("mysql_conn.properties", locator.get().getDataId());
            assertEquals("properties", locator.get().getConfigFormat());
            assertEquals("DATABASE", locator.get().getCategory());
            assertEquals("MYSQL", locator.get().getProductType());
        }

        @Test
        void findPublishedLocatorReturnsEmptyWhenNoPublishedRecordMatches() {
            when(mapper.selectPublishedRecordByConnectionId("missing")).thenReturn(null);

            assertFalse(store.findPublishedLocator("missing").isPresent());
        }

        @Test
        void failedSourceStateNeverClearsPriorLastSuccess() {
            when(mapper.upsertSourceState(any())).thenReturn(1);
            InfrastructureConnectionSourceStatusVO failed =
                    new InfrastructureConnectionSourceStatusVO(
                            "aliyun|qa|cn-test|mse-id|ns-id", "ALIYUN / mse-test / qa",
                            true, false, true, ATTEMPT_AT, SUCCESS_AT, 3,
                            "SOURCE_REFRESH_FAILED", null, null);

            store.updateSourceState(failed);

            ArgumentCaptor<InfrastructureConnectionSourceState> state =
                    ArgumentCaptor.forClass(InfrastructureConnectionSourceState.class);
            verify(mapper).upsertSourceState(state.capture());
            // COALESCE(VALUES(last_success_at), last_success_at) keeps the prior
            // success time only when the failed attempt writes NULL.
            assertNull(state.getValue().getLastSuccessAt());
            assertEquals(local(ATTEMPT_AT), state.getValue().getLastAttemptAt());
            assertEquals("FAILED", state.getValue().getStatus());
            assertEquals("SOURCE_REFRESH_FAILED", state.getValue().getReasonCode());
            assertEquals("ALIYUN / mse-test / qa", state.getValue().getInstanceName());
            assertTrue(state.getValue().getConnectionSourceKey().matches("[0-9a-f]{64}"),
                    "connection_source_key must be a CHAR(64) safe derived key");
        }

        @Test
        void loadSourceStatesCarriesNarrativeTextOnlyForHealthDomainReasonCodes() {
            // Plan2-B1：健康域文案（narrative 单一来源）随行下发；流程域码
            // （SOURCE_REFRESH_FAILED 讲「刷新任务怎么了」）文本为 null，前端流程文案表兜底。
            InfrastructureConnectionSourceState refreshFailed = new InfrastructureConnectionSourceState();
            refreshFailed.setConnectionSourceKey("k1");
            refreshFailed.setInstanceName("n1");
            refreshFailed.setStatus("FAILED");
            refreshFailed.setReasonCode("SOURCE_REFRESH_FAILED");
            InfrastructureConnectionSourceState retired = new InfrastructureConnectionSourceState();
            retired.setConnectionSourceKey("k2");
            retired.setInstanceName("n2");
            retired.setStatus("FAILED");
            retired.setReasonCode("SOURCE_RETIRED_OR_UNAVAILABLE");
            when(mapper.selectAllSourceStates()).thenReturn(Arrays.asList(refreshFailed, retired));

            List<InfrastructureConnectionSourceStatusVO> statuses = store.loadSourceStates();

            assertNull(statuses.get(0).getReasonText());
            assertEquals("来源已下架或登记为不可用；保留安全坐标，不要求补账号",
                    statuses.get(1).getReasonText());
        }

        @Test
        void successfulSourceStatePersistsLastSuccessWithStableDerivedKey() {
            when(mapper.upsertSourceState(any())).thenReturn(1);
            InfrastructureConnectionSourceStatusVO success =
                    new InfrastructureConnectionSourceStatusVO(
                            "aliyun|qa|cn-test|mse-id|ns-id", "ALIYUN / mse-test / qa",
                            true, true, false, ATTEMPT_AT, SUCCESS_AT, 3, null, null, null);
            InfrastructureConnectionSourceStatusVO other =
                    new InfrastructureConnectionSourceStatusVO(
                            "aliyun|prod|cn-other|mse-2|ns-2", "ALIYUN / other",
                            true, true, false, ATTEMPT_AT, SUCCESS_AT, 1, null, null, null);

            store.updateSourceState(success);
            store.updateSourceState(success);
            store.updateSourceState(other);

            ArgumentCaptor<InfrastructureConnectionSourceState> state =
                    ArgumentCaptor.forClass(InfrastructureConnectionSourceState.class);
            verify(mapper, org.mockito.Mockito.times(3)).upsertSourceState(state.capture());
            List<InfrastructureConnectionSourceState> captured = state.getAllValues();
            assertEquals("SUCCESS", captured.get(0).getStatus());
            assertEquals(local(SUCCESS_AT), captured.get(0).getLastSuccessAt());
            assertEquals(captured.get(0).getConnectionSourceKey(),
                    captured.get(1).getConnectionSourceKey());
            assertNotEquals(captured.get(0).getConnectionSourceKey(),
                    captured.get(2).getConnectionSourceKey());
        }

        @Test
        void loadSourceStatesRestoresPersistedSafeStatuses() {
            InfrastructureConnectionSourceState successState =
                    persistedSourceState("SUCCESS", local(SUCCESS_AT));
            InfrastructureConnectionSourceState failedWithHistory =
                    persistedSourceState("FAILED", local(SUCCESS_AT));
            InfrastructureConnectionSourceState failedWithoutHistory =
                    persistedSourceState("FAILED", null);
            InfrastructureConnectionSourceState notConfigured =
                    persistedSourceState("NOT_CONFIGURED", null);
            when(mapper.selectAllSourceStates()).thenReturn(Arrays.asList(
                    successState, failedWithHistory, failedWithoutHistory, notConfigured));

            List<InfrastructureConnectionSourceStatusVO> statuses = store.loadSourceStates();

            assertEquals(4, statuses.size());
            assertTrue(statuses.get(0).isConfigured());
            assertTrue(statuses.get(0).isAvailable());
            assertFalse(statuses.get(0).isStale());
            assertEquals(SUCCESS_AT, statuses.get(0).getLastSuccessfulAt());

            assertTrue(statuses.get(1).isConfigured());
            assertFalse(statuses.get(1).isAvailable());
            assertTrue(statuses.get(1).isStale());

            assertFalse(statuses.get(2).isAvailable());
            assertFalse(statuses.get(2).isStale());
            assertNull(statuses.get(2).getLastSuccessfulAt());

            assertFalse(statuses.get(3).isConfigured());
            assertFalse(statuses.get(3).isAvailable());
        }

        @Test
        void updateVerificationTouchesOnlySafeVerificationColumns() {
            when(mapper.updatePublishedRecordVerification(any())).thenReturn(1);
            ConnectionVerificationResult result = ConnectionVerificationResult.builder()
                    .connectivityStatus("UNREACHABLE")
                    .reasonCode("CONNECT_TIMEOUT")
                    .verifiedAt(ATTEMPT_AT)
                    .latencyMs(88L)
                    .message("safe message")
                    .completedByVerifier(true)
                    .build();

            store.updateVerification("conn-1", result);

            ArgumentCaptor<InfrastructureConnectionSnapshotRecord> record =
                    ArgumentCaptor.forClass(InfrastructureConnectionSnapshotRecord.class);
            verify(mapper).updatePublishedRecordVerification(record.capture());
            InfrastructureConnectionSnapshotRecord touched = record.getValue();
            assertEquals("conn-1", touched.getConnectionId());
            assertEquals("UNREACHABLE", touched.getConnectivityStatus());
            assertEquals("CONNECT_TIMEOUT", touched.getReasonCode());
            assertEquals(local(ATTEMPT_AT), touched.getLastVerifiedAt());
            assertEquals(Long.valueOf(88L), touched.getLatencyMs());
            assertEquals("LIVE", touched.getVerificationOrigin());
            assertNull(touched.getVerificationReusableUntil());
            assertNotNull(touched.getUpdateTime());
            // No secret-bearing or structural column may be rewritten.
            assertNull(touched.getRecordJson());
            assertNull(touched.getSnapshotId());
            assertNull(touched.getConnectionSourceKey());
            assertNull(touched.getEnvironment());
            assertNull(touched.getRegionId());
            assertNull(touched.getInstanceId());
            assertNull(touched.getNamespaceId());
            assertNull(touched.getDataId());
        }

        /**
         * I-3 对称写回：updateVerification 在记录表 patch（updatePublishedRecordVerification）
         * 之外，同步 patch 连接检索投影提升列（origin='DEFAULT' + connectionId + 当前
         * PUBLISHED snapshotVersion 定位）——否则 Task 8 的 list()（读投影提升列）在验证
         * 完成后仍显示旧结论。detail_json 时点值不动。
         */
        @Test
        void updateVerificationSyncsProjectionPromotedColumnsToPublishedGeneration() {
            when(mapper.updatePublishedRecordVerification(any())).thenReturn(1);
            when(mapper.selectPublishedSnapshot()).thenReturn(publishedHeader(7L));
            when(mapper.selectPublishedRecordByConnectionId("conn-1"))
                    .thenReturn(persistedRecord(7L, maskedRecord()));

            store.updateVerification("conn-1", verificationResult());

            verify(docMapper).updateVerificationColumns("DEFAULT", "conn-1", "snapshot-v1",
                    "UNREACHABLE", 88L, local(ATTEMPT_AT),
                    "DEGRADED", "TARGET_UNREACHABLE",
                    "目标连接不可达，请检查网络与安全组", "RETRY_VERIFY");
        }

        /**
         * 🔴 <b>一次验证 = 4 次库往返，而批量验证是按连接逐条走这条路的。</b>
         *
         * <p>{@code InfrastructureConnectionCoordinator:326} 在一个 per-connection 循环里
         * 调 {@code updateVerification}，所以验 N 条连接就是 <b>4N 次往返</b>：
         * 读已发布行 → 写记录表 → 读已发布快照头 → 写投影列。</p>
         *
         * <p><b>这个 4 是被声明的，不是被批准的。</b>其中<b>第一次读是 Plan 1 加的</b>
         * （{@code ad81523} 的 {@code reprojectHealth} 要拿 record_json 里的
         * secretState/permissionProofStatus 重算健康结论），也就是说批量验证的往返数
         * 因为健康结论而<b>涨了 N 次读</b>。第三次读（{@code selectPublishedSnapshot}）
         * 在循环里每条都重取同一个快照头，也是可以外提的。</p>
         *
         * <p>本条不主张立刻改（改法涉及把 payload 从 Coordinator 已加载的 records 带下来、
         * 或把快照头提到循环外，都超出「加一条守卫」的范围）。它要做的是让这个数字
         * <b>不能无人裁决地继续涨</b>——今天是 4，谁再加一次往返就得先回到这里说明理由。
         * 结构外的量级问题见
         * {@code docs/ARCHITECTURE.md}。</p>
         */
        @Test
        void oneVerificationCostsFourRoundTripsAndABatchJobPaysThatOncePerConnection() {
            when(mapper.updatePublishedRecordVerification(any())).thenReturn(1);
            when(mapper.selectPublishedSnapshot()).thenReturn(publishedHeader(7L));
            when(mapper.selectPublishedRecordByConnectionId("conn-1"))
                    .thenReturn(persistedRecord(7L, maskedRecord()));
            clearInvocations(mapper, docMapper);

            store.updateVerification("conn-1", verificationResult());

            // 判据自守：这四条真的都发生了，不是「一条都没发所以总数当然对得上」
            verify(mapper).selectPublishedRecordByConnectionId("conn-1");
            verify(mapper).updatePublishedRecordVerification(any());
            verify(mapper).selectPublishedSnapshot();
            verify(docMapper).updateVerificationColumns(eq("DEFAULT"), eq("conn-1"),
                    eq("snapshot-v1"), any(), any(), any(), any(), any(), any(), any());

            int roundTrips = mockingDetails(mapper).getInvocations().size()
                    + mockingDetails(docMapper).getInvocations().size();
            assertEquals(4, roundTrips,
                    "单条验证的库往返从 4 变成了 " + roundTrips
                            + "——批量验证会把这个差乘以连接数，请先裁决再改");
        }

        /**
         * 🔴 <b>验证回写带的是「重算后的新结论」，不是上一代的旧值。</b>
         *
         * <p>健康结论是 {@code connectivityStatus} 的<b>派生值</b>。这条验证把 connectivity
         * 从 {@code REACHABLE} 打成 {@code UNREACHABLE}（见 {@link #verificationResult()}），
         * 若只写 connectivity 不动健康列，列表就会把「不可达」和上一代算出的结论并排显示
         * ——用户看到的是一行自相矛盾的数据。</p>
         *
         * <p>两侧必须是<b>同一批值</b>：记录表与投影各算一次就是两个口径，各自算错的方式
         * 还会不同。期望值用字面量而不是 {@code any()}——用 {@code any()} 这条断言就
         * 只能证明「有人被调用了」，证不了「回写的是新值」。</p>
         *
         * <p>期望值的来历（不是抄的，是按判定顺序推的）：
         * {@code evaluate("SUCCESS", "UNREACHABLE", "AVAILABLE", proof, "qa", "CONNECT_TIMEOUT")}
         * ——parse 非 ERROR/UNKNOWN、secret 非 MISSING、connectivity 非 POLICY_BLOCKED、
         * {@code "qa"} 不是生产环境（生产未审批那条短路不成立），于是命中
         * {@code UNREACHABLE_STATUSES} 那条：DEGRADED / TARGET_UNREACHABLE / RETRY_VERIFY。</p>
         */
        @Test
        void verificationWriteBackCarriesTheRecomputedHealthNotTheStaleConclusion() {
            when(mapper.updatePublishedRecordVerification(any())).thenReturn(1);
            when(mapper.selectPublishedSnapshot()).thenReturn(publishedHeader(7L));
            when(mapper.selectPublishedRecordByConnectionId("conn-1"))
                    .thenReturn(persistedRecord(7L, maskedRecord()));

            store.updateVerification("conn-1", verificationResult());

            ArgumentCaptor<InfrastructureConnectionSnapshotRecord> record =
                    ArgumentCaptor.forClass(InfrastructureConnectionSnapshotRecord.class);
            verify(mapper).updatePublishedRecordVerification(record.capture());
            InfrastructureConnectionSnapshotRecord touched = record.getValue();
            assertEquals("DEGRADED", touched.getHealthState(),
                    "记录表的健康结论没跟着 connectivity 前进——「不可达」旁边挂着旧结论");
            assertEquals("TARGET_UNREACHABLE", touched.getHealthReasonCode());
            assertEquals("目标连接不可达，请检查网络与安全组", touched.getHealthReasonText());
            assertEquals("RETRY_VERIFY", touched.getHealthNextAction());

            // 投影侧必须收到**同一批**值，不是自己再算一遍
            verify(docMapper).updateVerificationColumns("DEFAULT", "conn-1", "snapshot-v1",
                    "UNREACHABLE", 88L, local(ATTEMPT_AT),
                    touched.getHealthState(), touched.getHealthReasonCode(),
                    touched.getHealthReasonText(), touched.getHealthNextAction());
        }

        /**
         * 算不出来就<b>一列都不写</b>：没有已发布行（冷启动 / 该连接不在当前快照里）时，
         * 四列传 null，两条 UPDATE 的 {@code <if>} 据此整块跳过。
         *
         * <p>为什么不能顺手写一批 null：null 在前端是「后端没有给出解释」，会把上一次
         * 快照轮转算出的、依然大致有效的结论<b>抹掉</b>。失效放大方向必须收敛——
         * 一个略旧的结论好过没有结论。</p>
         */
        @Test
        void healthColumnsStayUntouchedWhenTheConclusionCannotBeRecomputed() {
            when(mapper.updatePublishedRecordVerification(any())).thenReturn(1);
            when(mapper.selectPublishedSnapshot()).thenReturn(publishedHeader(7L));
            when(mapper.selectPublishedRecordByConnectionId("conn-1")).thenReturn(null);

            store.updateVerification("conn-1", verificationResult());

            ArgumentCaptor<InfrastructureConnectionSnapshotRecord> record =
                    ArgumentCaptor.forClass(InfrastructureConnectionSnapshotRecord.class);
            verify(mapper).updatePublishedRecordVerification(record.capture());
            assertNull(record.getValue().getHealthState(),
                    "算不出健康结论却还是写了一个值——那个值只能是凭空造的");
            assertNull(record.getValue().getHealthReasonCode());
            assertNull(record.getValue().getHealthReasonText());
            assertNull(record.getValue().getHealthNextAction());
            // 投影侧同样收到 null：mapper XML 的 <if test="healthState != null"> 据此跳过整块 SET
            verify(docMapper).updateVerificationColumns("DEFAULT", "conn-1", "snapshot-v1",
                    "UNREACHABLE", 88L, local(ATTEMPT_AT), null, null, null, null);
        }

        /** I-3 失败隔离：投影同步抛错不阻断验证主流程（记录表结论已持久，仅 log.warn）。 */
        @Test
        void updateVerificationProjectionSyncFailureDoesNotAbortRecordPersistence() {
            when(mapper.updatePublishedRecordVerification(any())).thenReturn(1);
            when(mapper.selectPublishedSnapshot()).thenReturn(publishedHeader(7L));
            doThrow(new IllegalStateException("synthetic projection sync failure"))
                    .when(docMapper).updateVerificationColumns(
                            any(), any(), any(), any(), any(), any(),
                            any(), any(), any(), any());

            store.updateVerification("conn-1", verificationResult());

            verify(mapper).updatePublishedRecordVerification(any());
            verify(docMapper).updateVerificationColumns(
                    any(), any(), any(), any(), any(), any(),
                    any(), any(), any(), any());
        }

        /**
         * 健康重算失败同样不得阻断验证主流程：记录表的验证结论仍必须落地，健康四列留 null。
         * 失效放大方向——一个派生列算不出来，没有资格让用户点的「验证连接」报错。
         */
        @Test
        void healthReprojectionFailureDoesNotAbortTheVerificationWriteBack() {
            when(mapper.updatePublishedRecordVerification(any())).thenReturn(1);
            when(mapper.selectPublishedSnapshot()).thenReturn(publishedHeader(7L));
            when(mapper.selectPublishedRecordByConnectionId("conn-1"))
                    .thenThrow(new IllegalStateException("synthetic published row read failure"));

            store.updateVerification("conn-1", verificationResult());

            ArgumentCaptor<InfrastructureConnectionSnapshotRecord> record =
                    ArgumentCaptor.forClass(InfrastructureConnectionSnapshotRecord.class);
            verify(mapper).updatePublishedRecordVerification(record.capture());
            assertEquals("UNREACHABLE", record.getValue().getConnectivityStatus(),
                    "健康重算失败把验证结论本身也带没了——失效放大方向反了");
            assertNull(record.getValue().getHealthState());
        }

        /** 无 PUBLISHED 快照（冷启动空库/记录行不存在）→ 投影无行可 patch，自然跳过。 */
        @Test
        void updateVerificationSkipsProjectionSyncWhenNoPublishedSnapshot() {
            when(mapper.updatePublishedRecordVerification(any())).thenReturn(0);
            when(mapper.selectPublishedSnapshot()).thenReturn(null);

            store.updateVerification("conn-1", verificationResult());

            verify(docMapper, never()).updateVerificationColumns(
                    any(), any(), any(), any(), any(), any(),
                    any(), any(), any(), any());
        }

        private static ConnectionVerificationResult verificationResult() {
            return ConnectionVerificationResult.builder()
                    .connectivityStatus("UNREACHABLE")
                    .reasonCode("CONNECT_TIMEOUT")
                    .verifiedAt(ATTEMPT_AT)
                    .latencyMs(88L)
                    .message("safe message")
                    .completedByVerifier(true)
                    .build();
        }

        private void stubGeneratedSnapshotId(long id) {
            doAnswer(invocation -> {
                InfrastructureConnectionSnapshot snapshot = invocation.getArgument(0);
                snapshot.setId(id);
                return 1;
            }).when(mapper).insertBuildingSnapshot(any());
        }

        private static LocalDateTime local(Instant instant) {
            return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
        }

        private InfrastructureConnectionListVO listOf(InfrastructureConnectionVO... records) {
            return new InfrastructureConnectionListVO(
                    Arrays.asList(records), safeOptions(),
                    Collections.singletonList("safe warning"),
                    L1_EXPIRES_AT, false, "snapshot-v1", ATTEMPT_AT, SUCCESS_AT,
                    Collections.emptyList());
        }

        private Map<String, SourceLocator> locatorsFor(InfrastructureConnectionVO record) {
            Map<String, SourceLocator> locators = new LinkedHashMap<>();
            locators.put(record.getConnectionId(), new SourceLocator(
                    record.getConnectionId(), "src-key-1", "cn-test", "mse-id", "mse-test",
                    "ns-id", "qa", "public", "mysql_conn.properties", "properties",
                    "DATABASE", "MYSQL"));
            return locators;
        }

        private InfrastructureConnectionSnapshot publishedHeader(long id) {
            InfrastructureConnectionSnapshot header = new InfrastructureConnectionSnapshot();
            header.setId(id);
            header.setSnapshotVersion("snapshot-v1");
            header.setStatus("PUBLISHED");
            header.setRecordCount(1);
            header.setWarningsJson(codec.encodeWarnings(
                    Collections.singletonList("safe warning")));
            header.setOptionsJson(codec.encodeOptions(safeOptions()));
            header.setLastAttemptAt(local(ATTEMPT_AT));
            header.setLastSuccessAt(local(SUCCESS_AT));
            return header;
        }

        private InfrastructureConnectionSnapshotRecord persistedRecord(
                long snapshotId, InfrastructureConnectionVO masked) {
            InfrastructureConnectionSnapshotRecord record =
                    new InfrastructureConnectionSnapshotRecord();
            record.setId(1L);
            record.setSnapshotId(snapshotId);
            record.setConnectionId("conn-1");
            record.setConnectionSourceKey("src-key-1");
            record.setEnvironment("qa");
            record.setProviderType("ALIYUN");
            record.setProductType("MYSQL");
            record.setCategory("DATABASE");
            record.setParseStatus("SUCCESS");
            record.setConnectivityStatus("UNREACHABLE");
            record.setReasonCode("CONNECT_TIMEOUT");
            record.setLastVerifiedAt(local(ATTEMPT_AT));
            record.setLatencyMs(77L);
            record.setVerificationOrigin("LIVE");
            record.setVerificationReusableUntil(null);
            record.setRegionId("cn-test");
            record.setInstanceId("mse-id");
            record.setInstanceName("mse-test");
            record.setNamespaceId("ns-id");
            record.setNamespaceName("qa");
            record.setConfigGroup("public");
            record.setDataId("mysql_conn.properties");
            record.setConfigFormat("properties");
            record.setRecordJson(codec.encodeRecord(masked));
            return record;
        }

        private InfrastructureConnectionSourceState persistedSourceState(
                String status, LocalDateTime lastSuccessAt) {
            InfrastructureConnectionSourceState state =
                    new InfrastructureConnectionSourceState();
            state.setId(1L);
            state.setConnectionSourceKey("persisted-source-key");
            state.setConnectionId("");
            state.setEnvironment("qa");
            state.setProviderType("ALIYUN");
            state.setProductType("");
            state.setInstanceName("ALIYUN / mse-test / qa");
            state.setStatus(status);
            state.setReasonCode("SOURCE_REFRESH_FAILED");
            state.setLastAttemptAt(local(ATTEMPT_AT));
            state.setLastSuccessAt(lastSuccessAt);
            return state;
        }

        private InfrastructureConnectionOptionsVO safeOptions() {
            return new InfrastructureConnectionOptionsVO(
                    Collections.singletonList("cn-test"),
                    Collections.singletonList("mse-test"),
                    Collections.singletonList("qa"),
                    Collections.singletonList("public"),
                    Collections.singletonList("DATABASE"),
                    Collections.singletonList("MYSQL"));
        }

        private InfrastructureConnectionVO maskedRecord() {
            Map<String, String> details = new LinkedHashMap<>();
            details.put("url", "jdbc:mysql://db.internal:3306/demo");
            details.put("host", "db.internal");
            details.put("port", "3306");
            details.put("username", "demo_user");
            return InfrastructureConnectionVO.builder()
                    .connectionId("conn-1")
                    .regionId("cn-test")
                    .instanceId("mse-id")
                    .instanceName("mse-test")
                    .namespace("ns-legacy")
                    .group("public")
                    .dataId("mysql_conn.properties")
                    .configFormat("properties")
                    .category("DATABASE")
                    .productType("MYSQL")
                    .displayName("demo mysql")
                    .endpointSummary("db.internal:3306")
                    .principalSummary("demo_user")
                    .secretState(SecretState.AVAILABLE)
                    .parseStatus("SUCCESS")
                    .detailFields(details)
                    .environment("qa")
                    .providerType("ALIYUN")
                    .namespaceId("ns-id")
                    .namespaceName("qa")
                    .architectureType("STANDALONE")
                    .accessMode("OBSERVE_ONLY")
                    .connectivityStatus("REACHABLE")
                    .platformActionProfile(
                            InfrastructureConnectionCapabilities.PLATFORM_ACTION_PROFILE_OBSERVE_ONLY)
                    .reasonCode("OK")
                    .lastVerifiedAt(Instant.parse("2026-07-30T23:00:00Z"))
                    .latencyMs(42L)
                    .verificationOrigin("REUSED")
                    .snapshotVersion("snapshot-v1")
                    .sourceUpdatedAt(Instant.parse("2026-07-30T23:59:59Z"))
                    .stale(false)
                    .allowedExportFormats(Collections.singletonList(
                            "SPRING_BOOT_2312_PROPERTIES"))
                    .allowedActions(Arrays.asList("VERIFY_CONNECTION", "COPY_CONNECTION"))
                    .build();
        }
    }


    // ──── InfrastructureConnectionSnapshotCacheTest ────

    static class InfrastructureConnectionSnapshotCacheTest {

        private static final Instant NOW = Instant.parse("2026-07-18T00:00:00Z");

        @Test
        void requestContractsDefaultToEmptyFiltersAndRequireSecretSelectors() throws Exception {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();

            assertTrue(query.getRegions().isEmpty());
            assertTrue(query.getInstances().isEmpty());
            assertTrue(query.getNamespaces().isEmpty());
            assertTrue(query.getGroups().isEmpty());
            assertTrue(query.getCategories().isEmpty());
            assertTrue(query.getProductTypes().isEmpty());
            assertTrue(query.getEnvironments().isEmpty());
            assertTrue(query.getProviderTypes().isEmpty());
            assertTrue(query.getArchitectureTypes().isEmpty());
            assertTrue(query.getAccessModes().isEmpty());
            assertTrue(query.getParseStatuses().isEmpty());
            assertTrue(query.getConnectivityStatuses().isEmpty());
            assertTrue(query.getExportFormats().isEmpty());
            assertEquals(null, query.getKeyword());
            assertNotBlank(InfrastructureSecretRevealRequest.class, "field");
            assertNotBlank(InfrastructureSecretCopyRequest.class, "format");
        }

        @Test
        void secretValueGetterAndJsonRemainAvailableButToStringNeverLeaks() throws Exception {
            ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
            List<String> markers = Arrays.asList(
                    "password-marker", "token-marker", "apiKey-marker", "secretKey-marker",
                    "https://user:auth-marker@example.test/path");

            for (String marker : markers) {
                InfrastructureSecretVO secret = new InfrastructureSecretVO(marker, NOW);

                assertEquals(marker, secret.getValue());
                assertTrue(objectMapper.writeValueAsString(secret).contains(marker));
                assertFalse(secret.toString().contains(marker));
                assertTrue(secret.toString().contains(NOW.toString()));
            }
        }

        @Test
        void discoveryKeyNormalizesSortsCopiesAndIncludesKeyword() {
            List<String> mutableRegions = new ArrayList<>(Arrays.asList(" CN-B ", "cn-a"));
            DiscoveryKey first = new DiscoveryKey(
                    mutableRegions,
                    Arrays.asList(" MSE-B ", "mse-a"),
                    Arrays.asList(" UAT ", "qa"),
                    Arrays.asList(" PUBLIC "),
                    Arrays.asList(" DATABASE "),
                    Arrays.asList(" MYSQL "),
                    " Synthetic-Query-Secret ");
            mutableRegions.add("cn-later");

            DiscoveryKey same = new DiscoveryKey(
                    Arrays.asList("CN-A", "cn-b"),
                    Arrays.asList("mse-a", "mse-b"),
                    Arrays.asList("qa", "uat"),
                    Collections.singletonList("public"),
                    Collections.singletonList("database"),
                    Collections.singletonList("mysql"),
                    "synthetic-query-secret");
            DiscoveryKey differentKeyword = new DiscoveryKey(
                    Arrays.asList("cn-a", "cn-b"),
                    Arrays.asList("mse-a", "mse-b"),
                    Arrays.asList("qa", "uat"),
                    Collections.singletonList("public"),
                    Collections.singletonList("database"),
                    Collections.singletonList("mysql"),
                    "other");

            assertEquals(first, same);
            assertEquals(first.hashCode(), same.hashCode());
            assertNotEquals(first, differentKeyword);
            assertFalse(first.toString().contains("cn-later"));
            assertFalse(first.toString().toLowerCase().contains("synthetic-query-secret"));
        }

        @Test
        void snapshotDeepCopiesMaskedViewsAndLocators() {
            InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
            DiscoveryKey key = emptyKey("alpha");
            Map<String, String> mutableDetails = new LinkedHashMap<>();
            mutableDetails.put("endpoint", "mysql.test:3306/demo");
            InfrastructureConnectionVO record = masked("connection-a", mutableDetails);
            List<InfrastructureConnectionVO> mutableRecords = new ArrayList<>(Collections.singletonList(record));
            List<String> mutableWarnings = new ArrayList<>(Collections.singletonList("safe warning"));
            List<String> mutableRegions = new ArrayList<>(Collections.singletonList("cn-test"));
            InfrastructureConnectionOptionsVO options = new InfrastructureConnectionOptionsVO(
                    mutableRegions,
                    Collections.singletonList("mse-test"),
                    Collections.singletonList("uat"),
                    Collections.singletonList("public"),
                    Collections.singletonList("DATABASE"),
                    Collections.singletonList("MYSQL"));
            InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                    mutableRecords, options, mutableWarnings, NOW.plusSeconds(60), false);
            Map<String, SourceLocator> mutableLocators = new LinkedHashMap<>();
            mutableLocators.put("connection-a", source("connection-a"));
            CachedSnapshot snapshot = new CachedSnapshot(list, mutableLocators, NOW.plusSeconds(60));

            cache.put(key, snapshot);
            mutableDetails.put("password", "synthetic-secret");
            mutableRecords.clear();
            mutableWarnings.add("later warning");
            mutableRegions.add("cn-later");
            mutableLocators.clear();

            CachedSnapshot cached = cache.get(key, NOW).orElseThrow(AssertionError::new);
            assertEquals(1, cached.getList().getRecords().size());
            assertEquals(Collections.singletonList("safe warning"), cached.getList().getWarnings());
            assertEquals(Collections.singletonList("cn-test"), cached.getList().getOptions().getRegions());
            assertTrue(cached.getLocators().containsKey("connection-a"));
            assertThrows(UnsupportedOperationException.class,
                    () -> cached.getList().getRecords().add(record));
            assertThrows(UnsupportedOperationException.class,
                    () -> cached.getList().getWarnings().add("mutated"));
            assertThrows(UnsupportedOperationException.class,
                    () -> cached.getList().getOptions().getRegions().add("mutated"));
            assertThrows(UnsupportedOperationException.class,
                    () -> cached.getLocators().put("mutated", source("mutated")));
            assertFalse(String.valueOf(cached).contains("synthetic-secret"));
        }

        @Test
        void expiryFindLocatorAndInvalidationNeverReturnStaleSources() {
            InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
            DiscoveryKey alpha = emptyKey("alpha");
            DiscoveryKey beta = emptyKey("beta");
            cache.put(alpha, snapshot("connection-a", NOW.plusSeconds(10)));
            cache.put(beta, snapshot("connection-b", NOW.plusSeconds(20)));

            assertTrue(cache.get(alpha, NOW.plusSeconds(9)).isPresent());
            assertTrue(cache.findLocator("connection-a", NOW.plusSeconds(9)).isPresent());
            assertFalse(cache.get(alpha, NOW.plusSeconds(10)).isPresent());
            assertFalse(cache.findLocator("connection-a", NOW.plusSeconds(10)).isPresent());
            assertTrue(cache.findLocator("connection-b", NOW.plusSeconds(10)).isPresent());

            cache.invalidate(beta);
            assertFalse(cache.findLocator("connection-b", NOW.plusSeconds(10)).isPresent());
            cache.put(alpha, snapshot("connection-a", NOW.plusSeconds(30)));
            cache.put(beta, snapshot("connection-b", NOW.plusSeconds(30)));
            cache.invalidateAll();
            assertFalse(cache.get(alpha, NOW).isPresent());
            assertFalse(cache.get(beta, NOW).isPresent());
        }

        @Test
        void cachedSnapshotContainsOnlyMaskedListLocatorsAndExpiry() {
            List<String> fields = Arrays.stream(CachedSnapshot.class.getDeclaredFields())
                    .filter(field -> !Modifier.isStatic(field.getModifiers()))
                    .map(Field::getName)
                    .collect(Collectors.toList());

            assertEquals(Arrays.asList("list", "locators", "expiresAt"), fields);
            assertFalse(fields.toString().toLowerCase().matches(
                    ".*(content|resolved|password|token|apikey|secretkey|secretfields|copypayloads).*"));
        }

        @Test
        void verificationNeverOverwritesDiagnosticsForStaleOrUnresolvedRecords() {
            InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
            DiscoveryKey key = emptyKey("verification-guard");
            InfrastructureConnectionVO stale = InfrastructureConnectionVO.builder()
                    .connectionId("stale")
                    .productType("OSS")
                    .category("OBJECT_STORAGE")
                    .secretState(SecretState.MISSING)
                    .parseStatus("ERROR")
                    .stale(true)
                    .reasonCode("OSS_ENDPOINT_EMPTY")
                    .allowedActions(Collections.emptyList())
                    .build();
            InfrastructureConnectionVO unresolved = InfrastructureConnectionVO.builder()
                    .connectionId("unresolved")
                    .productType("OSS")
                    .category("OBJECT_STORAGE")
                    .secretState(SecretState.MISSING)
                    .parseStatus("ERROR")
                    .stale(false)
                    .reasonCode("OSS_BUCKET_EMPTY")
                    .allowedActions(Collections.emptyList())
                    .build();
            InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                    Arrays.asList(stale, unresolved), null, Collections.emptyList(),
                    NOW.plusSeconds(60), false, "snapshot-guard", NOW, NOW,
                    Collections.emptyList());
            Map<String, SourceLocator> locators = new LinkedHashMap<>();
            locators.put("stale", source("stale"));
            locators.put("unresolved", source("unresolved"));
            cache.put(key, new CachedSnapshot(list, locators, NOW.plusSeconds(60)));
            ConnectionVerificationResult verification = new ConnectionVerificationResult(
                    "NOT_VERIFIED", "VERIFICATION_EXECUTION_FAILED", NOW, 0L,
                    "Synthetic verification failure", false);

            assertFalse(cache.updateVerification(
                    "snapshot-guard", "stale", verification, NOW.plusSeconds(1)));
            assertFalse(cache.updateVerification(
                    "snapshot-guard", "unresolved", verification, NOW.plusSeconds(1)));
            List<InfrastructureConnectionVO> records = cache.get(key, NOW.plusSeconds(1))
                    .orElseThrow(AssertionError::new).getList().getRecords();
            assertEquals("OSS_ENDPOINT_EMPTY", records.get(0).getReasonCode());
            assertEquals("OSS_BUCKET_EMPTY", records.get(1).getReasonCode());
        }

        @Test
        void verificationEligibilityRequiresAFreshParsedBackendCapability() {
            InfrastructureConnectionVO eligible = InfrastructureConnectionVO.builder()
                    .parseStatus("SUCCESS")
                    .stale(false)
                    .allowedActions(Collections.singletonList("VERIFY_CONNECTION"))
                    .build();

            assertTrue(InfrastructureConnectionVerificationEligibility.isEligible(eligible));
            assertFalse(InfrastructureConnectionVerificationEligibility.isEligible(
                    eligible.toBuilder().stale(true).build()));
            assertFalse(InfrastructureConnectionVerificationEligibility.isEligible(
                    eligible.toBuilder().parseStatus("ERROR").build()));
            assertFalse(InfrastructureConnectionVerificationEligibility.isEligible(
                    eligible.toBuilder().allowedActions(Collections.emptyList()).build()));
        }

        @Test
        void liveVerificationUpdatesL1AndDurableVerificationFacts() {
            InfrastructureConnectionSnapshotStore store =
                    mock(InfrastructureConnectionSnapshotStore.class);
            InfrastructureConnectionSnapshotCache cache =
                    new InfrastructureConnectionSnapshotCache(store);
            DiscoveryKey key = emptyKey("live-verification");
            InfrastructureConnectionVO eligible = InfrastructureConnectionVO.builder()
                    .connectionId("verify-id")
                    .productType("MYSQL")
                    .category("DATABASE")
                    .secretState(SecretState.AVAILABLE)
                    .parseStatus("SUCCESS")
                    .stale(false)
                    .allowedActions(Collections.singletonList("VERIFY_CONNECTION"))
                    .build();
            InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                    Collections.singletonList(eligible), null, Collections.emptyList(),
                    NOW.plusSeconds(60), false, "snapshot-live", NOW, NOW,
                    Collections.emptyList());
            cache.put(key, new CachedSnapshot(
                    list, Collections.singletonMap("verify-id", source("verify-id")),
                    NOW.plusSeconds(60)));
            ConnectionVerificationResult result = new ConnectionVerificationResult(
                    "SUCCESS", null, NOW, 12L, "Synthetic verification detail", true);

            assertTrue(cache.updateVerification(
                    "snapshot-live", "verify-id", result, NOW.plusSeconds(1)));
            InfrastructureConnectionVO updated = cache.get(key, NOW.plusSeconds(1))
                    .orElseThrow(AssertionError::new).getList().getRecords().get(0);
            assertEquals("SUCCESS", updated.getConnectivityStatus());
            assertEquals("LIVE", updated.getVerificationOrigin());
            verify(store).updateVerification("verify-id", result);

            doThrow(new IllegalStateException("synthetic durable failure"))
                    .when(store).updateVerification("verify-id", result);
            assertTrue(cache.updateVerification(
                    "snapshot-live", "verify-id", result, NOW.plusSeconds(2)));

            // B3: 记录不在 L1 视图也必须落库——持久化不再以 L1 命中为前提；
            // DB 端按 connectionId 定位 PUBLISHED 行，行不存在时自然 no-op
            assertFalse(cache.updateVerification(
                    "snapshot-live", "missing-id", result, NOW.plusSeconds(2)));
            verify(store, times(3)).updateVerification(
                    anyString(), any(ConnectionVerificationResult.class));
            // 版本匹配的未命中不触发整缓存失效（同代际视图不含该连接不算过期）
            assertTrue(cache.get(key, NOW.plusSeconds(2)).isPresent());
        }

        @Test
        void putEvictsEntriesFromOtherGenerations() {
            InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
            DiscoveryKey alpha = emptyKey("gen-alpha");
            DiscoveryKey beta = emptyKey("gen-beta");
            cache.put(alpha, versionedSnapshot("connection-a", "snapshot-v1",
                    NOW.plusSeconds(60)));

            cache.put(beta, versionedSnapshot("connection-b", "snapshot-v2",
                    NOW.plusSeconds(60)));

            // B3: 新代际落 L1 即驱逐旧代际——旧代际视图不能滞留到 TTL
            assertFalse(cache.get(alpha, NOW.plusSeconds(1)).isPresent());
            assertFalse(cache.findSnapshot("snapshot-v1", NOW.plusSeconds(1)).isPresent());
            assertTrue(cache.get(beta, NOW.plusSeconds(1)).isPresent());
            assertTrue(cache.findSnapshot("snapshot-v2", NOW.plusSeconds(1)).isPresent());
            // 同代际 put 不误伤其他 key
            cache.put(alpha, versionedSnapshot("connection-a", "snapshot-v2",
                    NOW.plusSeconds(60)));
            assertTrue(cache.get(alpha, NOW.plusSeconds(1)).isPresent());
            assertTrue(cache.get(beta, NOW.plusSeconds(1)).isPresent());
        }

        @Test
        void verificationPersistsAndInvalidatesL1WhenGenerationRotated() {
            InfrastructureConnectionSnapshotStore store =
                    mock(InfrastructureConnectionSnapshotStore.class);
            InfrastructureConnectionSnapshotCache cache =
                    new InfrastructureConnectionSnapshotCache(store);
            DiscoveryKey key = emptyKey("rotated-generation");
            cache.put(key, versionedSnapshot("verify-id", "snapshot-new",
                    NOW.plusSeconds(60)));
            ConnectionVerificationResult result = new ConnectionVerificationResult(
                    "SUCCESS", null, NOW, 12L, "Synthetic verification detail", true);

            // 验证任务持旧代际版本号完成：L1 代际不匹配，结论仍必须落库
            assertFalse(cache.updateVerification(
                    "snapshot-old", "verify-id", result, NOW.plusSeconds(1)));
            verify(store).updateVerification("verify-id", result);
            // L1 视图绕过了这次 DB 写入，整体失效强制下次 list 从 DB 重建
            assertFalse(cache.get(key, NOW.plusSeconds(1)).isPresent());
        }

        private CachedSnapshot versionedSnapshot(
                String connectionId, String snapshotVersion, Instant expiresAt) {
            InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                    Collections.singletonList(masked(connectionId, Collections.emptyMap())),
                    null, Collections.emptyList(), expiresAt, false, snapshotVersion,
                    NOW, NOW, Collections.emptyList());
            return new CachedSnapshot(
                    list, Collections.singletonMap(connectionId, source(connectionId)),
                    expiresAt);
        }

        private void assertNotBlank(Class<?> type, String fieldName) throws Exception {
            Field field = type.getDeclaredField(fieldName);
            assertTrue(field.isAnnotationPresent(NotBlank.class));
        }

        private DiscoveryKey emptyKey(String keyword) {
            return new DiscoveryKey(
                    Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                    Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), keyword);
        }

        private CachedSnapshot snapshot(String connectionId, Instant expiresAt) {
            InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                    Collections.singletonList(masked(connectionId, Collections.emptyMap())),
                    new InfrastructureConnectionOptionsVO(
                            Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                            Collections.emptyList(), Collections.emptyList(), Collections.emptyList()),
                    Collections.emptyList(), expiresAt, false);
            return new CachedSnapshot(
                    list, Collections.singletonMap(connectionId, source(connectionId)), expiresAt);
        }

        private InfrastructureConnectionVO masked(String connectionId, Map<String, String> details) {
            return InfrastructureConnectionVO.builder()
                    .connectionId(connectionId)
                    .productType("MYSQL")
                    .category("DATABASE")
                    .secretState(SecretState.AVAILABLE)
                    .parseStatus("SUCCESS")
                    .detailFields(details)
                    .build();
        }

        private SourceLocator source(String connectionId) {
            return new SourceLocator(
                    connectionId, "source-" + connectionId, "cn-test", "mse-id", "mse-test",
                    "namespace-id", "uat", "public", "mysql_conn.properties", "properties",
                    "DATABASE", "MYSQL");
        }
    }


    // ──── InfrastructureConnectionSnapshotCodecTest ────

    /**
     * Requirements: EXEC-06, SAFE-10, SAFE-11, SAFE-13, SAFE-15, SNAP-09, DB-03.
     *
     * The codec is the only serialization boundary between masked connection
     * facts and the durable snapshot tables. It must round-trip safe masked
     * data and fail closed on any secret-bearing or raw-configuration payload
     * without echoing the rejected value.
     */
    static class InfrastructureConnectionSnapshotCodecTest {

        private final InfrastructureConnectionSnapshotCodec codec =
                new InfrastructureConnectionSnapshotCodec(new ObjectMapper());

        @Test
        void maskedRecordRoundTripPreservesStructure() {
            InfrastructureConnectionVO record = maskedRecord(safeDetails());

            String json = codec.encodeRecord(record);
            InfrastructureConnectionVO decoded = codec.decodeRecord(json);

            assertEquals(record, decoded);
        }

        @Test
        void roundTripPreservesDualProfilesAndProofStatus() {
            InfrastructureConnectionVO record = maskedRecord(safeDetails());

            InfrastructureConnectionVO decoded = codec.decodeRecord(codec.encodeRecord(record));

            assertEquals("PROVEN_OBSERVE_ONLY", decoded.getPermissionProofStatus());
            assertEquals("OBSERVE_ONLY", decoded.getPlatformActionProfile());
            assertEquals("PROD_OBSERVE_PROVEN", decoded.getCredentialHandoffProfile());
        }

        @Test
        void minimalRecordRoundTripPreservesNullAndEmptyFields() {
            InfrastructureConnectionVO record = InfrastructureConnectionVO.builder()
                    .connectionId("minimal")
                    .productType("OSS")
                    .category("OBJECT_STORAGE")
                    .secretState(SecretState.MISSING)
                    .parseStatus("ERROR")
                    .reasonCode("OSS_ENDPOINT_EMPTY")
                    .stale(true)
                    .build();

            InfrastructureConnectionVO decoded = codec.decodeRecord(codec.encodeRecord(record));

            // SAFE-07: the platform profile is re-asserted on decode, so every other
            // null and empty field must survive untouched alongside that one constant.
            assertEquals(record.toBuilder()
                    .platformActionProfile(
                            InfrastructureConnectionCapabilities.PLATFORM_ACTION_PROFILE_OBSERVE_ONLY)
                    .build(), decoded);
        }

        @Test
        void decodeReassertsConstantPlatformActionProfile() {
            // SAFE-07: a row persisted by an older build, or edited outside the platform,
            // must never let the API emit a writable or absent platform action profile.
            InfrastructureConnectionVO drifted = maskedRecord(safeDetails()).toBuilder()
                    .platformActionProfile("READ_WRITE")
                    .build();
            InfrastructureConnectionVO absent = maskedRecord(safeDetails()).toBuilder()
                    .platformActionProfile(null)
                    .build();

            assertEquals(InfrastructureConnectionCapabilities.PLATFORM_ACTION_PROFILE_OBSERVE_ONLY,
                    codec.decodeRecord(codec.encodeRecord(drifted)).getPlatformActionProfile());
            assertEquals(InfrastructureConnectionCapabilities.PLATFORM_ACTION_PROFILE_OBSERVE_ONLY,
                    codec.decodeRecord(codec.encodeRecord(absent)).getPlatformActionProfile());
        }

        @Test
        void optionsRoundTripPreservesEveryDimension() {
            InfrastructureConnectionOptionsVO options = new InfrastructureConnectionOptionsVO(
                    Arrays.asList("cn-test"), Arrays.asList("mse-test"),
                    Arrays.asList("qa", "intl-qa"), Arrays.asList("public"),
                    Arrays.asList("DATABASE"), Arrays.asList("MYSQL"),
                    Arrays.asList("qa"), Arrays.asList("ALIYUN"),
                    Arrays.asList("STANDALONE"), Arrays.asList("OBSERVE_ONLY"),
                    Arrays.asList("SUCCESS"), Arrays.asList("REACHABLE"),
                    Arrays.asList("SPRING_BOOT_2312_PROPERTIES"));

            InfrastructureConnectionOptionsVO decoded =
                    codec.decodeOptions(codec.encodeOptions(options));

            assertEquals(options, decoded);
        }

        @Test
        void warningsRoundTripAllowsSafeMultilineWarningText() {
            List<String> warnings = Arrays.asList(
                    "safe warning",
                    "来源部分失败\n继续使用上次成功结果");

            List<String> decoded = codec.decodeWarnings(codec.encodeWarnings(warnings));

            assertEquals(warnings, decoded);
        }

        @Test
        void rejectsUriUserInfoInDetailFieldValues() {
            String malicious = "jdbc:mysql://user:password@host/db";
            Map<String, String> details = safeDetails();
            details.put("url", malicious);

            assertRejectedWithoutEcho(maskedRecord(details), malicious);
        }

        @Test
        void rejectsSecretAssignmentValues() {
            String malicious = "secretKey=abc";
            Map<String, String> details = safeDetails();
            details.put("addresses", malicious);

            assertRejectedWithoutEcho(maskedRecord(details), malicious);
        }

        @Test
        void rejectsSecretAssignmentInSummaryFields() {
            String malicious = "password: hunter2";
            InfrastructureConnectionVO record = maskedRecord(safeDetails())
                    .toBuilder().endpointSummary(malicious).build();

            assertRejectedWithoutEcho(record, malicious);
        }

        @Test
        void rejectsRawMultilineConfigurationBody() {
            String malicious = "spring.datasource.url=jdbc:mysql://db:3306/demo\n"
                    + "spring.datasource.username=root\n"
                    + "spring.datasource.password=changeit";
            Map<String, String> details = safeDetails();
            details.put("url", malicious);

            assertRejectedWithoutEcho(maskedRecord(details), malicious);
        }

        @Test
        void rejectsPemMarkers() {
            String malicious = "-----BEGIN RSA PRIVATE KEY-----";
            Map<String, String> details = safeDetails();
            details.put("addresses", malicious);

            assertRejectedWithoutEcho(maskedRecord(details), malicious);
        }

        @Test
        void allowsMessagingParserDetailKeysFromTheSafeMaskedContract() {
            Map<String, String> details = new LinkedHashMap<>();
            details.put("bootstrap.servers", "kafka-1.internal:9092,kafka-2.internal:9092");
            details.put("security.protocol", "SASL_PLAINTEXT");
            details.put("sasl.mechanism", "PLAIN");
            details.put("username", "kafka_user");
            details.put("namesrvaddr", "mq-1.internal:9876;mq-2.internal:9876");
            details.put("namespace", "MQ_INST_DEMO");
            details.put("accesskey", "demo-access-id");
            details.put("virtualHost", "demo-vhost");
            details.put("attuPort", "8000");
            details.put("collectionName", "demo_collection");
            details.put("partitionName", "demo_partition");

            InfrastructureConnectionVO record = maskedRecord(details);

            assertEquals(record, codec.decodeRecord(codec.encodeRecord(record)));
        }

        @Test
        void rejectsDetailKeysOutsideTheSafeMaskedContract() {
            String malicious = "some-unexpected-content";
            Map<String, String> details = safeDetails();
            details.put("rawContent", malicious);

            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> codec.encodeRecord(maskedRecord(details)));
            assertTrue(error.getMessage().contains("detailFields.rawContent"));
            assertFalse(error.getMessage().contains(malicious));
        }

        @Test
        void rejectedDetailKeyLabelIsSanitizedAndTruncated() {
            Map<String, String> details = safeDetails();
            details.put("weird key=secretHint!0123456789012345678901234567890123456789", "x");

            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> codec.encodeRecord(maskedRecord(details)));
            assertFalse(error.getMessage().contains("weird key=secretHint"));
            assertFalse(error.getMessage().contains("="));
            assertFalse(error.getMessage().contains(" key"));
        }

        @Test
        void allowsUnknownDetailKeyWithEmptyValue() {
            Map<String, String> details = safeDetails();
            details.put("legacyPlaceholder", "");

            InfrastructureConnectionVO record = maskedRecord(details);

            assertEquals(record, codec.decodeRecord(codec.encodeRecord(record)));
        }

        @Test
        void rejectsOversizedRecordPayload() {
            StringBuilder value = new StringBuilder();
            for (int i = 0; i < 70 * 1024; i++) {
                value.append('a');
            }
            Map<String, String> details = safeDetails();
            details.put("addresses", value.toString());

            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> codec.encodeRecord(maskedRecord(details)));
            assertFalse(error.getMessage().contains("aaaa"));
        }

        @Test
        void rejectsOversizedWarningsPayload() {
            StringBuilder warning = new StringBuilder();
            for (int i = 0; i < 300 * 1024; i++) {
                warning.append('w');
            }

            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> codec.encodeWarnings(Collections.singletonList(warning.toString())));
            assertFalse(error.getMessage().contains("wwww"));
        }

        @Test
        void rejectsSecretPatternsInsideWarnings() {
            String malicious = "accessKey=LTAIfake";

            assertThrowsWithoutEcho(malicious,
                    () -> codec.encodeWarnings(Collections.singletonList(malicious)));
        }

        @Test
        void rejectsSecretPatternsInsideOptions() {
            String malicious = "token=deadbeef";
            InfrastructureConnectionOptionsVO options = new InfrastructureConnectionOptionsVO(
                    Collections.singletonList(malicious), Collections.emptyList(),
                    Collections.emptyList(), Collections.emptyList(),
                    Collections.emptyList(), Collections.emptyList());

            assertThrowsWithoutEcho(malicious, () -> codec.encodeOptions(options));
        }

        @Test
        void malformedPersistedJsonFailsWithFixedSafeMessage() {
            IllegalStateException recordError = assertThrows(IllegalStateException.class,
                    () -> codec.decodeRecord("{not-json"));
            assertEquals("Infrastructure snapshot serialization failed", recordError.getMessage());

            IllegalStateException optionsError = assertThrows(IllegalStateException.class,
                    () -> codec.decodeOptions("{not-json"));
            assertEquals("Infrastructure snapshot serialization failed", optionsError.getMessage());

            IllegalStateException warningsError = assertThrows(IllegalStateException.class,
                    () -> codec.decodeWarnings("{not-json"));
            assertEquals("Infrastructure snapshot serialization failed", warningsError.getMessage());
        }

        private void assertRejectedWithoutEcho(InfrastructureConnectionVO record, String malicious) {
            assertThrowsWithoutEcho(malicious, () -> codec.encodeRecord(record));
        }

        private void assertThrowsWithoutEcho(String malicious, Runnable action) {
            IllegalArgumentException error =
                    assertThrows(IllegalArgumentException.class, action::run);
            assertTrue(error.getMessage() != null && !error.getMessage().isEmpty());
            assertFalse(error.getMessage().contains(malicious));
            assertFalse(error.toString().contains(malicious));
            assertFalse(String.valueOf(error.getCause()).contains(malicious));
        }

        private Map<String, String> safeDetails() {
            Map<String, String> details = new LinkedHashMap<>();
            details.put("url", "jdbc:mysql://db.internal:3306/demo");
            details.put("host", "db.internal");
            details.put("port", "3306");
            details.put("username", "demo_user");
            details.put("database", "demo");
            details.put("credentialMode", "STANDARD_HOST_PORT");
            return details;
        }

        private InfrastructureConnectionVO maskedRecord(Map<String, String> details) {
            return InfrastructureConnectionVO.builder()
                    .connectionId("conn-1")
                    .regionId("cn-test")
                    .instanceId("mse-id")
                    .instanceName("mse-test")
                    .namespace("qa")
                    .group("public")
                    .dataId("mysql_conn.properties")
                    .configFormat("properties")
                    .category("DATABASE")
                    .productType("MYSQL")
                    .displayName("demo mysql")
                    .endpointSummary("db.internal:3306")
                    .principalSummary("demo_user")
                    .secretState(SecretState.AVAILABLE)
                    .parseStatus("SUCCESS")
                    .warning(null)
                    .parserType("DATABASE")
                    .observedFieldNames(Arrays.asList("url", "username"))
                    .detailFields(details)
                    .allowedRevealFields(Collections.singletonList("password"))
                    .allowedCopyFormats(Collections.singletonList("JDBC_URL"))
                    .environment("qa")
                    .providerType("ALIYUN")
                    .nacosServerAddress("mse.internal:8848")
                    .namespaceId("ns-id")
                    .namespaceName("qa")
                    .architectureType("STANDALONE")
                    .accessMode("OBSERVE_ONLY")
                    .connectivityStatus("REACHABLE")
                    .permissionProofStatus("PROVEN_OBSERVE_ONLY")
                    .platformActionProfile("OBSERVE_ONLY")
                    .credentialHandoffProfile("PROD_OBSERVE_PROVEN")
                    .reasonCode("OK")
                    .lastVerifiedAt(Instant.parse("2026-07-31T01:02:03.123Z"))
                    .latencyMs(42L)
                    .verificationOrigin("LIVE")
                    .verificationReusableUntil(Instant.parse("2026-07-31T02:02:03.123Z"))
                    .snapshotVersion("v-20260731")
                    .sourceUpdatedAt(Instant.parse("2026-07-30T23:59:59Z"))
                    .stale(false)
                    .allowedExportFormats(new ArrayList<>(
                            Collections.singletonList("SPRING_BOOT_2312_PROPERTIES")))
                    .allowedActions(Arrays.asList("VERIFY_CONNECTION", "COPY_CONNECTION"))
                    .build();
        }
    }


    // ──── ConnectionSnapshotHealthProjectionTest ────

    static class ConnectionSnapshotHealthProjectionTest {

        private InfrastructureConnectionSnapshotRecord record(String parseStatus,
                                                              String connectivityStatus,
                                                              String secretState,
                                                              String proof,
                                                              String environment) {
            InfrastructureConnectionSnapshotRecord row = new InfrastructureConnectionSnapshotRecord();
            row.setParseStatus(parseStatus);
            row.setConnectivityStatus(connectivityStatus);
            row.setEnvironment(environment);
            InfrastructureConnectionSnapshotHealthProjector.project(row, secretState, proof);
            return row;
        }

        @Test
        void healthyRecordCarriesNoNarrative() {
            InfrastructureConnectionSnapshotRecord row =
                    record("SUCCESS", "REACHABLE", "AVAILABLE", "PROVEN", "dev");

            assertEquals("HEALTHY", row.getHealthState());
            assertNull(row.getHealthReasonCode());
            assertNull(row.getHealthReasonText());
            assertEquals("NONE", row.getHealthNextAction());
        }

        @Test
        void blockedRecordCarriesPlainLanguageAndAction() {
            InfrastructureConnectionSnapshotRecord row =
                    record("SUCCESS", "REACHABLE", "MISSING", "PROVEN", "dev");

            assertEquals("BLOCKED", row.getHealthState());
            assertEquals("CREDENTIAL_FIELD_MISSING", row.getHealthReasonCode());
            assertEquals("凭据里缺 password 字段，连接串拼不出来", row.getHealthReasonText());
            assertEquals("COMPLETE_CREDENTIAL", row.getHealthNextAction());
        }

        @Test
        void productionUnprovenRecordIsBlockedWithPrecheckAction() {
            InfrastructureConnectionSnapshotRecord row =
                    record("SUCCESS", "REACHABLE", "AVAILABLE", "UNPROVEN", "prod");

            assertEquals("BLOCKED", row.getHealthState());
            assertEquals("READONLY_PRECHECK", row.getHealthNextAction());
        }

        @Test
        void reasonTextNeverExceedsColumnWidth() {
            InfrastructureConnectionSnapshotRecord row =
                    record("ERROR", "REACHABLE", "AVAILABLE", "PROVEN", "dev");

            assertEquals(true, row.getHealthReasonText().length() <= 512);
        }
    }

}
