package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogQuery;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.ResultMapping;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureResourceMapperContractTest {

    private static final String CATALOG_NAMESPACE =
            "io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper";
    private static final String SCAN_STATE_NAMESPACE =
            "io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper";

    @Test
    void catalogMappersExposeEveryRequiredStatement() throws Exception {
        Configuration configuration = parse(
                "mapper/infrastructure/InfrastructureResourceCatalogMapper.xml",
                "mapper/infrastructure/InfrastructureResourceScanStateMapper.xml");

        assertStatementIds(configuration, CATALOG_NAMESPACE,
                "upsertBatch", "selectActiveBySourceKey", "incrementMissing", "resetMissing",
                "markInactive", "selectLatestSeenAt",
                "selectByResourceKey",
                "selectLogicalFamilyLocations", "selectLogicalFamilyLocationsByEnvironments",
                "markOneInactive", "touchVerified",
                "selectActiveSourceRegistryRows",
                // 2026-11-21 波7 K4：矩阵/审计只读聚合
                "selectInstanceTypeMatrix", "selectAdoptionGroups", "selectAdoptionSources",
                // 2026-11-21 波8 B3：聚合观测 + catalog-stats 扩维（只读聚合）
                "selectUnconfirmedShardCandidates", "selectAdoptedGroupTotal",
                // 2026-11-22 配置→资源反查（dataId 精确匹配，授权 source_key IN 下推，只读）
                "selectReferencingResources",
                // 云资源多环境存量自愈（4 条轻量语句）
                "selectActiveCloudSourcesForEnvHeal", "updateCloudSourceEnvironment",
                "updateSourceRegistryEnvironment", "selectActiveIdentitiesBySourceKey");
        assertStatementIds(configuration, SCAN_STATE_NAMESPACE, "upsert", "selectBySourceKeys",
                "selectBackoffBlockedSourceKeys", "aggregateStatusCounts", "updateReconcileDigest",
                "selectOrphanSuspects",
                // 2.0.229 登记对账：注册行退役后清理孤儿扫描状态行
                "deleteScanStatesWithoutRegistry",
                // 2026-11-21 波8 B3：扫描计数一致性对账
                "selectCountReconciliation");
    }

    @Test
    void mapperXmlUsesBoundValuesAndTheRequiredCatalogPredicates() throws Exception {
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String scanStateXml = readResource("mapper/infrastructure/InfrastructureResourceScanStateMapper.xml");

        assertFalse(catalogXml.contains("${"));
        assertFalse(scanStateXml.contains("${"));
        // 2.0.0：物理表 LIKE 检索（keywordLike/ESCAPE）已随投影迁移退役删除
        assertFalse(catalogXml.contains("keywordLike"));
        assertFalse(catalogXml.contains("ESCAPE"));
        assertTrue(catalogXml.contains("active = true"));
        assertTrue(catalogXml.contains("product_type"));
        assertTrue(catalogXml.contains("resource_type"));
        assertTrue(catalogXml.contains("resource_name"));
        assertTrue(catalogXml.contains("parent_path"));
        assertTrue(catalogXml.contains("query.allowedCatalogLocations"));
        assertTrue(catalogXml.contains("location.providerType"));
        assertTrue(catalogXml.contains("location.environment"));
        assertTrue(catalogXml.contains("location.regionId"));
        assertTrue(catalogXml.contains("location.productType"));
        assertTrue(catalogXml.contains("location.registrationAlias"));
        assertTrue(catalogXml.contains("location.instanceId"));
        assertTrue(catalogXml.contains("location.namespaceId"));
        assertTrue(catalogXml.contains("location.namespaceName"));
        assertTrue(catalogXml.contains("location.group"));
        assertTrue(catalogXml.contains("location.dataId"));
        assertTrue(catalogXml.contains(
                "location.connectionDataIds == false or location.group != &quot;*&quot;"));
        // 2.0.0：分页（LIMIT/OFFSET）由投影表 mapper 承载，物理表 mapper 不再分页
        assertFalse(catalogXml.toUpperCase()
                .contains("LIMIT #{QUERY.PAGESIZE} OFFSET #{QUERY.OFFSET}".toUpperCase()));
        // 2.0.0：ScopeWhere 收敛为纯 scope 过滤——检索过滤分支（环境/产品/资源类型/父路径）已删
        assertFalse(catalogXml.contains("query.environments"));
        assertFalse(catalogXml.contains("query.productTypes"));
        assertFalse(catalogXml.contains("query.resourceTypes"));
        assertFalse(catalogXml.contains("query.parentPath"));
        assertNoUnboundInterpolation(catalogXml);
        assertNoUnboundInterpolation(scanStateXml);
    }

    @Test
    void catalogOriginIsMandatoryInPersistenceAndEveryReadPartition() throws Exception {
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String scanStateXml = readResource("mapper/infrastructure/InfrastructureResourceScanStateMapper.xml");

        assertTrue(catalogXml.contains(
                "column=\"catalog_origin\" property=\"catalogOrigin\""));
        assertTrue(scanStateXml.contains(
                "column=\"catalog_origin\" property=\"catalogOrigin\""));
        assertTrue(between(catalogXml, "<insert id=\"upsertBatch\"", "</insert>")
                .contains("#{record.catalogOrigin}"));
        assertTrue(between(scanStateXml, "<insert id=\"upsert\"", "</insert>")
                .contains("#{state.catalogOrigin}"));
        assertTrue(between(catalogXml, "<sql id=\"ScopeWhere\"", "</sql>")
                .contains("catalog_origin = #{query.catalogOrigin}"));
        assertTrue(between(catalogXml, "<sql id=\"SearchWhere\"", "</sql>")
                .contains("<include refid=\"ScopeWhere\"/>"));
        // 2.0.0：ScopeWhere 唯一消费方为 selectLatestSeenAt 链（selectAuthorizedIdentities 已退役）
        assertTrue(statement(catalogXml, "selectLatestSeenAt")
                .contains("<include refid=\"SearchWhere\"/>"));

        for (String statementId : Arrays.asList(
                "selectActiveBySourceKey", "incrementMissing", "resetMissing",
                "markInactive", "selectByResourceKey", "selectLogicalFamilyLocations",
                "markOneInactive", "touchVerified",
                "selectActiveCloudSourcesForEnvHeal", "updateCloudSourceEnvironment",
                "updateSourceRegistryEnvironment", "selectActiveIdentitiesBySourceKey",
                "selectActiveSourceRegistryRows")) {
            assertTrue(statement(catalogXml, statementId)
                    .contains("catalog_origin = #{origin}"), statementId);
        }
        assertTrue(statement(scanStateXml, "selectBySourceKeys")
                .contains("catalog_origin = #{origin}"));
    }

    @Test
    void sourceCountRollupsAndAuthorizationBranchesStayConsistent() throws Exception {
        String groupXml = readResource(
                "mapper/infrastructure/InfrastructureResourceLogicalGroupMapper.xml");
        String searchDocXml = readResource(
                "mapper/infrastructure/InfrastructureResourceSearchDocMapper.xml");
        Configuration groupConfiguration = parse(
                "mapper/infrastructure/InfrastructureResourceLogicalGroupMapper.xml");
        Configuration searchDocConfiguration = parse(
                "mapper/infrastructure/InfrastructureResourceSearchDocMapper.xml");
        assertTrue(searchDocConfiguration.hasStatement(
                "io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper.selectAdoptedGroupTotal"));

        String rebuildGroups = statement(groupXml, "rebuildAllBySql");
        assertTrue(rebuildGroups.contains("count(distinct source_key)"));
        assertTrue(rebuildGroups.contains("source_count = EXCLUDED.source_count"));
        String upsertGroups = statement(groupXml, "upsertBatch");
        assertTrue(upsertGroups.contains("#{g.sourceCount}"));
        assertTrue(upsertGroups.contains("source_count = EXCLUDED.source_count"));
        String batchDelete = statement(groupXml, "deleteByIdentities");
        assertTrue(batchDelete.contains("logical_identity in"));

        String upsertDocs = statement(searchDocXml, "upsertBatch");
        assertTrue(upsertDocs.contains("#{d.sourceCount}"));
        assertTrue(upsertDocs.contains("source_count = EXCLUDED.source_count"));
        String rebuildDocs = statement(searchDocXml, "rebuildFromGroups");
        assertTrue(rebuildDocs.contains("g.source_count"));
        String refreshSourceCounts = statement(searchDocXml, "refreshSourceCountsFromGroups");
        assertTrue(refreshSourceCounts.contains("set source_count = g.source_count"));
        assertTrue(refreshSourceCounts.contains("d.source_count is distinct from g.source_count"));
        String adoptedTotal = statement(searchDocXml, "selectAdoptedGroupTotal")
                .replaceAll("\\s+", " ");
        assertTrue(adoptedTotal.contains("count(1) filter (where source_count &gt; 1)"));
        assertFalse(adoptedTotal.contains("infra_resource_catalog"));

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("origin", InfrastructureCatalogOrigin.REAL);
        params.put("authzSourceKeys", Collections.emptyList());
        String logicalGroupNamespace =
                "io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper";
        for (String statementName : Arrays.asList(
                "selectEnvironmentGroupCounts", "selectMemberHistogram", "selectProviderGroupCounts")) {
            String sql = render(groupConfiguration,
                    logicalGroupNamespace + "." + statementName, params);
            assertTrue(sql.contains("1 = 0"), statementName + " must reject an empty authorization set");
            assertFalse(sql.contains("source_key in"), statementName + " must not emit an empty IN clause");
        }
        params.put("authzSourceKeys", null);
        String allSourcesSql = render(groupConfiguration,
                logicalGroupNamespace + ".selectEnvironmentGroupCounts", params);
        assertFalse(allSourcesSql.contains("exists"),
                "null is reserved for the caller-verified all-sources-authorized path");

        String sourceCountResultMap = groupXml.substring(
                groupXml.indexOf("<resultMap id=\"LogicalGroupMap\""),
                groupXml.indexOf("</resultMap>"));
        assertTrue(sourceCountResultMap.contains(
                "column=\"source_count\" property=\"sourceCount\""));
        assertTrue(searchDocXml.contains(
                "column=\"source_count\" property=\"sourceCount\""));
    }

    @Test
    void catalogResultMapKeepsNamespaceIdentityAndDisplayNameSeparate() throws Exception {
        Configuration configuration = parse("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");

        assertTrue(catalogXml.contains("column=\"namespace_id\" property=\"namespaceId\""));
        assertTrue(catalogXml.contains("column=\"namespace_name\" property=\"namespaceName\""));
        assertFalse(catalogXml.contains("safeAttributes.namespaceId"));
        assertFalse(catalogXml.contains("safeAttributes.namespaceName"));
        // 命名空间列只允许在 catalog resultMap 里出现一次；2026-11-13 起同文件还有
        // 源注册表投影 resultMap（/sources），所以断言按 resultMap 块切片而不是整文件计数。
        int catalogMapStart = catalogXml.indexOf("InfrastructureResourceCatalogMap");
        String catalogMapBlock = catalogXml.substring(
                catalogMapStart, catalogXml.indexOf("</resultMap>", catalogMapStart));
        assertEquals(1, occurrences(catalogMapBlock, "property=\"namespaceId\""));
        assertEquals(1, occurrences(catalogMapBlock, "property=\"namespaceName\""));

        Map<String, String> propertiesByColumn = configuration
                .getResultMap(CATALOG_NAMESPACE + ".InfrastructureResourceCatalogMap")
                .getResultMappings().stream()
                .collect(Collectors.toMap(ResultMapping::getColumn, ResultMapping::getProperty));
        Object record = Class.forName("io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog")
                .getDeclaredConstructor().newInstance();
        MetaObject fixture = SystemMetaObject.forObject(record);
        fixture.setValue(propertiesByColumn.get("namespace_id"), "ns-physical-id");
        fixture.setValue(propertiesByColumn.get("namespace_name"), "Namespace Display Name");
        fixture.setValue(propertiesByColumn.get("safe_attributes"),
                "{\"namespaceId\":\"wrong-id\",\"namespaceName\":\"wrong-name\"}");
        assertEquals("ns-physical-id", fixture.getValue("namespaceId"));
        assertEquals("Namespace Display Name", fixture.getValue("namespaceName"));
    }

    @Test
    void catalogLogicalMetadataIsMappedSelectedInsertedAndRefreshed() throws Exception {
        Configuration configuration = parse("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        Map<String, String> propertiesByColumn = configuration
                .getResultMap(CATALOG_NAMESPACE + ".InfrastructureResourceCatalogMap")
                .getResultMappings().stream()
                .collect(Collectors.toMap(ResultMapping::getColumn, ResultMapping::getProperty));

        assertEquals("logicalResourceName", propertiesByColumn.get("logical_resource_name"));
        assertEquals("logicalFamilyKey", propertiesByColumn.get("logical_family_key"));
        assertEquals("structureFingerprint", propertiesByColumn.get("structure_fingerprint"));
        assertEquals("shardPattern", propertiesByColumn.get("shard_pattern"));

        String baseColumns = between(catalogXml, "<sql id=\"BaseColumns\">", "</sql>");
        String upsert = between(catalogXml, "<insert id=\"upsertBatch\"", "</insert>");
        // 1.0.17 PG 方言：ON CONFLICT DO UPDATE SET + EXCLUDED 列引用
        String updateClause = upsert.substring(upsert.indexOf("DO UPDATE SET"));
        for (String column : Arrays.asList(
                "logical_resource_name", "logical_family_key",
                "structure_fingerprint", "shard_pattern")) {
            assertTrue(baseColumns.contains(column), column);
            assertTrue(upsert.contains(column), column);
            assertTrue(updateClause.contains(column + " = EXCLUDED." + column), column);
        }
        for (String property : Arrays.asList(
                "logicalResourceName", "logicalFamilyKey",
                "structureFingerprint", "shardPattern")) {
            assertTrue(upsert.contains("#{record." + property + "}"), property);
        }
    }

    @Test
    void scanStatePersistsOnlyTheFourBoundedLocatorSnapshotFields() throws Exception {
        Configuration configuration = parse("mapper/infrastructure/InfrastructureResourceScanStateMapper.xml");
        String scanStateXml = readResource("mapper/infrastructure/InfrastructureResourceScanStateMapper.xml");
        String upsert = between(scanStateXml, "<insert id=\"upsert\"", "</insert>");
        String normalizedUpsert = upsert.replaceAll("\\s+", " ");

        Map<String, String> propertiesByColumn = configuration
                .getResultMap(SCAN_STATE_NAMESPACE + ".InfrastructureResourceScanStateMap")
                .getResultMappings().stream()
                .collect(Collectors.toMap(ResultMapping::getColumn, ResultMapping::getProperty));
        assertEquals("locatorConnectionId",
                propertiesByColumn.get("locator_connection_id"));
        assertEquals("locatorSourceKey",
                propertiesByColumn.get("locator_source_key"));
        assertEquals("locatorConfigFormat",
                propertiesByColumn.get("locator_config_format"));
        assertEquals("locatorCategory",
                propertiesByColumn.get("locator_category"));
        assertTrue(upsert.contains("#{state.locatorConnectionId}"));
        assertTrue(upsert.contains("#{state.locatorSourceKey}"));
        assertTrue(upsert.contains("#{state.locatorConfigFormat}"));
        assertTrue(upsert.contains("#{state.locatorCategory}"));
        assertTrue(normalizedUpsert.contains("locator_connection_id = COALESCE("
                + "EXCLUDED.locator_connection_id, infra_resource_scan_state.locator_connection_id)"));
        assertTrue(normalizedUpsert.contains("locator_source_key = COALESCE("
                + "EXCLUDED.locator_source_key, infra_resource_scan_state.locator_source_key)"));
        assertTrue(normalizedUpsert.contains("locator_config_format = COALESCE("
                + "EXCLUDED.locator_config_format, infra_resource_scan_state.locator_config_format)"));
        assertTrue(normalizedUpsert.contains("locator_category = COALESCE("
                + "EXCLUDED.locator_category, infra_resource_scan_state.locator_category)"));
        assertFalse(scanStateXml.toLowerCase().contains("password"));
        assertFalse(scanStateXml.toLowerCase().contains("endpoint"));
        assertFalse(scanStateXml.toLowerCase().contains("token"));
    }

    /**
     * 2026-11-22 波14 W-J4（S4/M1 缺口）：扫描实况与首次发现列必须真的进读模型。
     *
     * <p>/sources 出参的 lastAttemptAt/durationMillis/resourceCount 与组 VO 的
     * firstSeenAt 都以「mapper 查出这些列」为前提——列一旦从查询里被悄悄删掉，
     * VO 字段不会报错，只会静默变 null（诚实降级退化成「永远未记录」）。
     * 所以这里锁两层：resultMap 映射 + 组装链实际使用的读取语句的列集。</p>
     */
    @Test
    void scanTimingAndFirstSeenColumnsAreSelectedIntoTheReadModel() throws Exception {
        Configuration configuration = parse(
                "mapper/infrastructure/InfrastructureResourceCatalogMapper.xml",
                "mapper/infrastructure/InfrastructureResourceScanStateMapper.xml");
        String catalogXml = readResource(
                "mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");

        // scan_state：/sources 的读取语句 selectBySourceKeys 走 BaseColumns + 三列在内 + resultMap 映射
        Map<String, String> scanStateByColumn = configuration
                .getResultMap(SCAN_STATE_NAMESPACE + ".InfrastructureResourceScanStateMap")
                .getResultMappings().stream()
                .collect(Collectors.toMap(ResultMapping::getColumn, ResultMapping::getProperty));
        assertEquals("lastAttemptAt", scanStateByColumn.get("last_attempt_at"));
        assertEquals("durationMillis", scanStateByColumn.get("duration_millis"));
        assertEquals("resourceCount", scanStateByColumn.get("resource_count"));
        String scanStateXml = readResource(
                "mapper/infrastructure/InfrastructureResourceScanStateMapper.xml");
        String scanStateBaseColumns = between(scanStateXml,
                "<sql id=\"BaseColumns\">", "</sql>");
        for (String column : Arrays.asList(
                "last_attempt_at", "duration_millis", "resource_count")) {
            assertTrue(scanStateBaseColumns.contains(column), column);
        }
        assertTrue(statement(scanStateXml, "selectBySourceKeys")
                .contains("<include refid=\"BaseColumns\"/>"),
                "selectBySourceKeys 必须走 BaseColumns，否则三列断流");

        // catalog：first_seen_at 映射 + BaseColumns 含列 + 组装链三读取语句都走 BaseColumns
        Map<String, String> catalogByColumn = configuration
                .getResultMap(CATALOG_NAMESPACE + ".InfrastructureResourceCatalogMap")
                .getResultMappings().stream()
                .collect(Collectors.toMap(ResultMapping::getColumn, ResultMapping::getProperty));
        assertEquals("firstSeenAt", catalogByColumn.get("first_seen_at"));
        assertTrue(between(catalogXml, "<sql id=\"BaseColumns\">", "</sql>")
                .contains("first_seen_at"), "BaseColumns 必须 select first_seen_at");
        for (String selectId : Arrays.asList(
                // detail 路径（selectLogicalFamilyLocations）与 search 投影页装配两条路径
                "selectLogicalFamilyLocations", "selectActiveByLogicalIdentities",
                "selectActivePositionsByIdentities")) {
            assertTrue(statement(catalogXml, selectId)
                            .contains("<include refid=\"BaseColumns\"/>"),
                    selectId + " 必须走 BaseColumns，否则 first_seen_at 断流");
        }
    }

    @Test
    void activePositionsQueryProjectsDistinctOnColumns() throws Exception {
        // 2026-11-26 克隆库切换后生产首跑炸点：外层 distinct on 引用 logical_identity，
        // 而 BaseColumns 不含该列——子查询必须显式投影，否则 "column does not exist"。
        String xml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String select = between(xml,
                "<select id=\"selectActivePositionsByIdentities\"", "</select>");
        assertTrue(select.contains("distinct on (logical_identity"),
                "判据漂移：外层 dedupe 键已不再以 logical_identity 打头");
        assertTrue(select.contains("<include refid=\"BaseColumns\"/>, logical_identity"),
                "子查询未投影 logical_identity——外层 distinct on 会在运行期报列不存在");
    }

    @Test
    void upsertDoesNotMutateStableCatalogIdentity() throws Exception {
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String upsert = between(catalogXml, "<insert id=\"upsertBatch\"", "</insert>");
        String updateClause = upsert.substring(upsert.indexOf("DO UPDATE SET"));

        assertTrue(upsert.contains("INSERT INTO infra_resource_catalog"));
        assertTrue(upsert.contains("ON CONFLICT (catalog_origin, resource_key) DO UPDATE SET"));
        assertFalse(updateClause.contains("resource_key"));
        assertFalse(updateClause.contains("source_key"));
        assertFalse(updateClause.contains("first_seen_at"));
    }

    @Test
    void partialUpsertCannotResetMissingStateOrReactivateExistingRows() throws Exception {
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String upsert = between(catalogXml, "<insert id=\"upsertBatch\"", "</insert>");
        String updateClause = upsert.substring(upsert.indexOf("DO UPDATE SET"));

        assertFalse(updateClause.matches("(?s).*\\bactive\\s*=.*"));
        assertFalse(updateClause.matches(
                "(?s).*\\bconsecutive_missing_count\\s*=.*"));
    }

    @Test
    void missingStateUpdatesImplementTwoSuccessInvalidationAndFailClosedEmptyKeys()
            throws Exception {
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String reset = between(catalogXml, "<update id=\"resetMissing\"", "</update>");
        String increment = between(catalogXml, "<update id=\"incrementMissing\"", "</update>");
        String deactivate = between(catalogXml, "<update id=\"markInactive\"", "</update>");

        assertTrue(reset.matches(
                "(?s).*consecutive_missing_count\\s*=\\s*0\\s*,\\s*active\\s*=\\s*true.*"));
        assertTrue(increment.matches(
                "(?s).*consecutive_missing_count\\s*=\\s*consecutive_missing_count\\s*\\+\\s*1.*"));
        assertTrue(increment.matches(
                "(?s).*where\\s+catalog_origin\\s*=\\s*#\\{origin}"
                        + "\\s+and\\s+active\\s*=\\s*true.*"));
        assertTrue(deactivate.matches("(?s).*set\\s+active\\s*=\\s*false.*"));
        assertTrue(deactivate.matches(
                "(?s).*where\\s+catalog_origin\\s*=\\s*#\\{origin}"
                        + "\\s+and\\s+active\\s*=\\s*true.*"));
        assertTrue(deactivate.contains("consecutive_missing_count &gt;= #{threshold}"));
        assertBoundNonEmptyKeyList(reset);
        assertBoundNonEmptyKeyList(increment);
        assertBoundNonEmptyKeyList(deactivate);
    }

    @Test
    void staleRowDeactivationSweepsGloballyByLastSeen() throws Exception {
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String deactivate = between(catalogXml, "<update id=\"deactivateStaleRows\"", "</update>");

        assertTrue(deactivate.matches("(?s).*set\\s+active\\s*=\\s*false.*"));
        assertTrue(deactivate.matches(
                "(?s).*where\\s+catalog_origin\\s*=\\s*#\\{origin}"
                        + "\\s+and\\s+active\\s*=\\s*true"
                        + "\\s+and\\s+last_seen_at\\s*&lt;\\s*#\\{staleBefore}.*"));
        // 全局扫（源消失场景没有 key 清单可给）——不带 resource_keys 限定，
        // 与 markInactive 的 per-source 口径相区分。
        assertFalse(deactivate.contains("resource_key"));
        assertFalse(deactivate.contains("consecutive_missing_count"));
    }

    @Test
    void logicalFamilyLocationsUseFamilyKeyWithLegacyResourceKeyFallback() throws Exception {
        Configuration configuration = parse("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String locations = between(
                catalogXml, "<select id=\"selectLogicalFamilyLocations\"", "</select>");

        assertTrue(locations.contains("test=\"logicalFamilyKey != null\""));
        assertTrue(locations.contains("logical_family_key = #{logicalFamilyKey}"));
        assertTrue(locations.contains("<otherwise>"));
        assertTrue(locations.contains("resource_key = #{resourceKey}"));

        MappedStatement statement = configuration.getMappedStatement(
                CATALOG_NAMESPACE + ".selectLogicalFamilyLocations");
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("logicalFamilyKey", null);
        parameters.put("resourceKey", "physical-key");
        BoundSql legacy = statement.getBoundSql(parameters);
        assertTrue(legacy.getSql().replaceAll("\\s+", " ").contains("resource_key = ?"));
        assertTrue(legacy.getParameterMappings().stream()
                .anyMatch(mapping -> "resourceKey".equals(mapping.getProperty())));

        parameters.put("logicalFamilyKey",
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        BoundSql logical = statement.getBoundSql(parameters);
        assertTrue(logical.getSql().replaceAll("\\s+", " ")
                .contains("logical_family_key = ?"));
        assertTrue(logical.getParameterMappings().stream()
                .anyMatch(mapping -> "logicalFamilyKey".equals(mapping.getProperty())));
    }

    @Test
    void latestSeenAtQueryRendersPureScopeFilterOnly() throws Exception {
        InfrastructureCatalogQuery query = InfrastructureCatalogQuery.builder()
                .catalogOrigin(InfrastructureCatalogOrigin.REAL)
                .build();

        String sql = renderSql(query, "selectLatestSeenAt");

        assertTrue(sql.contains("select max(last_seen_at)"));
        // 2.0.0：ScopeWhere 收敛为纯 scope 过滤——检索过滤分支（环境/类型/父路径）不再渲染
        assertFalse(sql.contains("environment in"));
        assertFalse(sql.contains("product_type in"));
        assertFalse(sql.contains("parent_path"));
        assertFalse(sql.contains("logical_resource_name"));
    }

    private String renderSql(InfrastructureCatalogQuery query, String statementId)
            throws Exception {
        Configuration configuration = parse("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        return configuration.getMappedStatement(CATALOG_NAMESPACE + "." + statementId)
                .getBoundSql(Collections.singletonMap("query", query))
                .getSql()
                .replaceAll("\\s+", " ")
                .trim();
    }

    @Test
    void sameNameAndParentResourcesRemainIsolatedByProduct() {
        List<ResourceGroupFixture> fixtures = Arrays.asList(
                new ResourceGroupFixture("KAFKA", "TOPIC", "orders", "trade"),
                new ResourceGroupFixture("ROCKETMQ", "TOPIC", "orders", "trade"));

        List<ResourceGroupFixture> kafkaMatches = fixtures.stream()
                .filter(fixture -> "KAFKA".equals(fixture.productType))
                .filter(fixture -> "TOPIC".equals(fixture.resourceType))
                .filter(fixture -> "orders".equals(fixture.resourceName))
                .filter(fixture -> "trade".equals(fixture.parentPath))
                .collect(Collectors.toList());

        assertEquals(1, kafkaMatches.size());
        assertEquals("KAFKA", kafkaMatches.get(0).productType);
    }

    @Test
    void emptyTrustedLocationListIsFailClosed() throws Exception {
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String locationFilter = between(catalogXml, "<sql id=\"TrustedLocationFilter\">", "</sql>");

        assertTrue(locationFilter.contains("size > 0"));
        assertTrue(catalogXml.contains("1 = 0"));
    }

    @Test
    void trustedLocationFilterRestrictsEachLocationToItsAllowedResourceTypes() throws Exception {
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String locationFilter = between(catalogXml, "<sql id=\"TrustedLocationFilter\">", "</sql>");

        assertTrue(locationFilter.contains("location.allowedResourceTypes"));
        assertTrue(locationFilter.contains("resource_type in"));
    }

    @Test
    void trustedLocationFilterKeepsDynamicNacosScopeOnConnectionDataIdsOnly() throws Exception {
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String locationFilter = between(catalogXml, "<sql id=\"TrustedLocationFilter\">", "</sql>");

        assertTrue(locationFilter.contains("location.connectionDataIds"));
        // 1.0.17 PG 方言：~ POSIX 正则（MySQL regexp 等价）
        assertTrue(locationFilter.contains("data_id ~"));
        assertTrue(locationFilter.contains("_conn"));
        assertTrue(locationFilter.contains("properties|yaml|yml|json"));
    }

    @Test
    void wildcardDynamicNacosLocationBuildsTrustedLatestSeenSqlWithoutExactGroupPredicate()
            throws Exception {
        Configuration configuration = parse("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        MappedStatement statement = configuration.getMappedStatement(
                CATALOG_NAMESPACE + ".selectLatestSeenAt");
        InfrastructureAllowedLocation location = InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("qa")
                .regionId("test-region")
                .productType(InfrastructureProductType.MYSQL)
                .registrationAlias("test-registration")
                .instanceId("test-instance")
                .namespaceId("test-namespace")
                .namespaceName("Test Namespace")
                .group("*")
                .connectionDataIds(true)
                .allowedResourceTypes(EnumSet.of(
                        InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.DATABASE,
                        InfrastructureResourceType.TABLE))
                .build();
        InfrastructureCatalogQuery query = InfrastructureCatalogQuery.builder()
                .catalogOrigin(InfrastructureCatalogOrigin.REAL)
                .allowedCatalogLocations(Collections.singletonList(location))
                .build();
        Map<String, Object> parameters = Collections.singletonMap("query", query);

        BoundSql boundSql = statement.getBoundSql(parameters);
        String sql = boundSql.getSql().replaceAll("\\s+", " ").trim();

        assertTrue(sql.contains("provider_type = ?"));
        assertTrue(sql.contains("environment = ?"));
        assertTrue(sql.contains("region_id = ?"));
        assertTrue(sql.contains("product_type = ?"));
        assertTrue(sql.contains("registration_alias = ?"));
        assertTrue(sql.contains("instance_id = ?"));
        assertTrue(sql.contains("namespace_id = ?"));
        assertTrue(sql.contains("namespace_name = ?"));
        assertTrue(sql.contains("resource_type in"));
        // 1.0.17 PG 方言：~ POSIX 正则
        assertTrue(sql.contains("data_id ~"));
        assertTrue(sql.contains("_conn"));
        assertFalse(sql.contains("config_group = ?"));
    }

    @Test
    void exactVerificationTimestampsAreWrittenOnlyByTheVerificationUpdates() throws Exception {
        String catalogXml = readResource("mapper/infrastructure/InfrastructureResourceCatalogMapper.xml");
        String markOneInactive = between(catalogXml, "<update id=\"markOneInactive\"", "</update>");
        String touchVerified = between(catalogXml, "<update id=\"touchVerified\"", "</update>");
        String incrementMissing = between(catalogXml, "<update id=\"incrementMissing\"", "</update>");
        String markInactive = between(catalogXml, "<update id=\"markInactive\"", "</update>");

        assertTrue(markOneInactive.contains("active = false"));
        assertTrue(markOneInactive.contains("last_verified_at = #{updateTime}"));
        assertTrue(touchVerified.contains("last_verified_at = #{verifiedAt}"));
        assertFalse(incrementMissing.contains("last_verified_at"));
        assertFalse(markInactive.contains("last_verified_at"));
    }

    @Test
    void suggestStatementRendersTokenizedPrefixArray() throws Exception {
        // 2026-08-20 事故回归锁（2.0.3 已发勿用）：suggest 的 foreach close 属性误写
        // ")" 曾渲染出 pdb.phrase_prefix( ARRAY[ ? ) ) 的非法 SQL——2,557 个单测全部
        // mock mapper、无一真正渲染动态 SQL，直接漏到 nexus。本测试执行真实
        // MyBatis BoundSql 渲染，锁定 token 数组形态。
        Configuration configuration = parse(
                "mapper/infrastructure/InfrastructureResourceSearchDocMapper.xml");
        MappedStatement statement = configuration.getMappedStatement(
                "io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper.suggest");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("origin", InfrastructureCatalogOrigin.REAL);
        params.put("prefixTokens", Arrays.asList("send", "exchange", "bond"));
        params.put("limit", 8);
        params.put("authzSourceKeys", null);
        BoundSql boundSql = statement.getBoundSql(params);
        String sql = boundSql.getSql().replaceAll("\\s+", " ").trim();
        assertTrue(sql.contains("pdb.phrase_prefix( ARRAY[ ? , ? , ? ] )"),
                "token 数组必须渲染为 ARRAY[? , ? , ?] 方括号闭合——实际: " + sql);

        params.put("prefixTokens", Collections.singletonList("bo"));
        String single = statement.getBoundSql(params).getSql()
                .replaceAll("\\s+", " ").trim();
        assertTrue(single.contains("pdb.phrase_prefix( ARRAY[ ? ] )"),
                "单 token 同样须方括号闭合——实际: " + single);
    }

    /**
     * 2026-11-21 波7 K4：矩阵/审计/统计扩维五条新语句的 BoundSql 真渲染锁——
     * 单测全部 mock mapper，动态 SQL（foreach/比较符转义/嵌套类 resultType）只有
     * 真渲染才能发现装配期错误（沿 suggest 事故判例）。逐条断言：
     * 授权 source_key IN 绑定参数、关键谓词（active/origin/having/桶序）逐字在。
     */
    @Test
    void analyticsStatementsRenderBoundAuthzPushdownAndRequiredPredicates()
            throws Exception {
        Configuration catalogAndState = parse(
                "mapper/infrastructure/InfrastructureResourceCatalogMapper.xml",
                "mapper/infrastructure/InfrastructureResourceScanStateMapper.xml",
                "mapper/infrastructure/InfrastructureResourceLogicalGroupMapper.xml");
        List<String> authz = Arrays.asList(
                repeatHex(64), repeatHex(64).replace('a', 'b'));
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("origin", InfrastructureCatalogOrigin.REAL);
        params.put("authzSourceKeys", authz);

        // 矩阵：instance_id 维度 + active + 授权 IN + 无 LIMIT（基数天然有界）
        String matrix = render(catalogAndState, CATALOG_NAMESPACE
                + ".selectInstanceTypeMatrix", params).replaceAll("\\s+", " ");
        assertTrue(matrix.contains("group by instance_id, resource_type"));
        assertTrue(matrix.contains("active = true"));
        assertTrue(matrix.contains("source_key in ( ? , ? )"));
        assertFalse(matrix.contains("limit"), "矩阵格数有界（实例×类型），刻意不带 LIMIT");

        // 跨源组第一步：HAVING > 1 + displayName LEFT JOIN + 上限/翻页绑定参数
        params.put("limit", 201);
        params.put("offset", 0);
        String groups = render(catalogAndState, CATALOG_NAMESPACE
                + ".selectAdoptionGroups", params).replaceAll("\\s+", " ");
        assertTrue(groups.contains("having count(distinct c.source_key) > 1"));
        assertTrue(groups.contains("left join infra_resource_logical_group g"));
        assertTrue(groups.contains("limit ? offset ?"),
                "2026-11-22 翻页补缺：offset 必须绑定参数（与 200 上限配合真翻页）");

        // 跨源组第二步：identity IN 双列表
        params.put("identities", Arrays.asList(repeatHex(64), repeatHex(64)));
        String sources = render(catalogAndState, CATALOG_NAMESPACE
                + ".selectAdoptionSources", params).replaceAll("\\s+", " ");
        assertTrue(sources.contains("group by logical_identity, source_key"));
        assertTrue(sources.contains("logical_identity in ( ? , ? )"));
        assertTrue(sources.contains("max(last_seen_at) as lastSeenAt"));

        // 孤儿嫌疑：三判据 OR + active_resources > 0 + 注册表 LEFT JOIN
        params.put("staleBefore", java.time.LocalDateTime.of(2026, 11, 20, 0, 0));
        String orphans = render(catalogAndState, SCAN_STATE_NAMESPACE
                + ".selectOrphanSuspects", params).replaceAll("\\s+", " ");
        assertTrue(orphans.contains("s.status = 'FAILED'"));
        assertTrue(orphans.contains("s.consecutive_failures >= 3"));
        assertTrue(orphans.contains("s.last_attempt_at is null"));
        assertTrue(orphans.contains("s.last_attempt_at < ?"));
        assertTrue(orphans.contains("t.active_resources > 0"));
        assertTrue(orphans.contains("left join infra_resource_source_registry r"));
        assertFalse(orphans.contains("${"), "孤儿查询不得出现未绑定拼接");
        // 2026-11-21 R168 事故回归锁（PG 42803）：SELECT 列表相关子查询不得引用
        // 非分组列 s.catalog_origin（GROUP BY 无该列，产线共享 PolarDB 必报错）——
        // 子查询 origin 条件必须走绑定常量（渲染为 ?），与外层 WHERE 等值。
        assertTrue(orphans.contains("c.catalog_origin = ?"),
                "孤儿查询子查询 origin 必须绑定常量——实际: " + orphans);

        // 逻辑组两聚合：EXISTS 半连接授权下推 + 环境 CSV 展开 + 桶序
        String envCounts = render(catalogAndState,
                "io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper"
                        + ".selectEnvironmentGroupCounts", params).replaceAll("\\s+", " ");
        assertTrue(envCounts.contains("unnest(string_to_array(g.environments, ','))"));
        assertTrue(envCounts.contains("authz_c.logical_identity = g.logical_identity"));
        assertTrue(envCounts.contains("authz_c.source_key in ( ? , ? )"));
        assertTrue(envCounts.contains("authz_c.active = true"));
        assertFalse(envCounts.contains("infra_resource_search_doc"),
                "环境维刻意走逻辑组表而非投影表 unnest（超时判例）");

        String histogram = render(catalogAndState,
                "io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper"
                        + ".selectMemberHistogram", params).replaceAll("\\s+", " ");
        assertTrue(histogram.contains("g.member_count <= 256"));
        assertTrue(histogram.contains("else 6"));
        assertTrue(histogram.contains("authz_c.source_key in ( ? , ? )"));

        // 2026-11-21 波8 B3：聚合观测 + catalog-stats 扩维——授权 IN 下推 + 判据谓词
        String unconfirmed = render(catalogAndState, CATALOG_NAMESPACE
                + ".selectUnconfirmedShardCandidates", params).replaceAll("\\s+", " ");
        assertTrue(unconfirmed.contains("shard_pattern = 'PHYSICAL_ONLY'"));
        assertTrue(unconfirmed.contains("logical_resource_name = resource_name"));
        assertTrue(unconfirmed.contains("source_key in ( ? , ? )"));

        String adoptedTotal = render(catalogAndState, CATALOG_NAMESPACE
                + ".selectAdoptedGroupTotal", params).replaceAll("\\s+", " ");
        assertTrue(adoptedTotal.contains("having count(distinct c.source_key) > 1"));
        assertTrue(adoptedTotal.contains("source_key in ( ? , ? )"));

        // 2026-11-22 RocketMQ INSTANCE 面板:同实例计数聚合——类型集合写死 + 绑定参数
        Map<String, Object> instanceParams = new LinkedHashMap<>();
        instanceParams.put("origin", InfrastructureCatalogOrigin.REAL);
        instanceParams.put("productType",
                io.github.dengmeiluan.infra.catalog.InfrastructureProductType.ROCKETMQ);
        instanceParams.put("instanceId", "rmq-cluster");
        String instanceCounts = render(catalogAndState, CATALOG_NAMESPACE
                + ".selectInstanceResourceCounts", instanceParams)
                .replaceAll("\\s+", " ");
        assertTrue(instanceCounts.contains(
                "resource_type in ('TOPIC', 'CONSUMER_GROUP')"));
        assertTrue(instanceCounts.contains("product_type = ?"));
        assertTrue(instanceCounts.contains("instance_id = ?"));
        assertTrue(instanceCounts.contains("group by resource_type"));
        assertFalse(instanceCounts.contains("${"),
                "实例计数查询不得出现未绑定拼接");

        String reconcile = render(catalogAndState, SCAN_STATE_NAMESPACE
                + ".selectCountReconciliation", params).replaceAll("\\s+", " ");
        assertTrue(reconcile.contains("coalesce(s.resource_count, 0) as scannedCount"));
        assertTrue(reconcile.contains("s.status as scanStatus"));
        assertTrue(reconcile.contains("s.error_code as errorCode"));
        assertTrue(reconcile.contains("min(r.product_type) as productType"));
        assertTrue(reconcile.contains("coalesce(agg.catalog_active_count, 0) as catalogActiveCount"));
        assertTrue(reconcile.contains("coalesce(agg.grace_retained_count, 0) as graceRetainedCount"));
        assertTrue(reconcile.contains("sum(case when consecutive_missing_count > 0 then 1 else 0 end)"));
        assertTrue(reconcile.contains("left join ( select catalog_origin, source_key"));
        assertTrue(reconcile.contains("group by s.source_key, s.resource_count, s.status, s.error_code, agg.catalog_active_count, agg.grace_retained_count"));
        assertFalse(reconcile.contains("(select count(1)"),
                "catalog counts must be aggregated once rather than correlated twice per source");
        assertTrue(reconcile.contains("s.source_key in ( ? , ? )"));
        assertTrue(reconcile.contains("source_key in ( ? , ? )"),
                "the catalog aggregate should stay restricted to authorized source keys");
        int catalogAggregateStart =
                reconcile.indexOf("left join ( select catalog_origin, source_key");
        int catalogAggregateEnd = reconcile.indexOf(") agg", catalogAggregateStart);
        String catalogAggregate = reconcile.substring(catalogAggregateStart, catalogAggregateEnd);
        assertTrue(catalogAggregate.contains("where catalog_origin = ?"));

        String providerCounts = render(catalogAndState,
                "io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper"
                        + ".selectProviderGroupCounts", params).replaceAll("\\s+", " ");
        assertTrue(providerCounts.contains("group by g.provider_type"));
        assertTrue(providerCounts.contains("authz_c.source_key in ( ? , ? )"));

        String shardPatternCounts = render(catalogAndState,
                "io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper"
                        + ".selectShardPatternCounts", params).replaceAll("\\s+", " ");
        assertTrue(shardPatternCounts.contains("coalesce(g.shard_pattern, 'NONE')"));
        assertTrue(shardPatternCounts.contains("authz_c.source_key in ( ? , ? )"));

        // 全部新语句零 ${} 拼接（绑定参数形态）
        for (String resource : Arrays.asList(
                "mapper/infrastructure/InfrastructureResourceCatalogMapper.xml",
                "mapper/infrastructure/InfrastructureResourceScanStateMapper.xml",
                "mapper/infrastructure/InfrastructureResourceLogicalGroupMapper.xml")) {
            assertFalse(readResource(resource).matches("(?s).*\\$\\{[^}]+}.*"));
        }

        // R168 源文层防回潮：两条 GROUP BY 查询的 SELECT 相关子查询不得引用
        // 非分组列 s.catalog_origin（渲染层断言见上，此处在 XML 源文直接锁形态）
        String scanStateXml = readResource(
                "mapper/infrastructure/InfrastructureResourceScanStateMapper.xml");
        assertFalse(statement(scanStateXml, "selectOrphanSuspects")
                .contains("c.catalog_origin = s.catalog_origin"));
        assertFalse(statement(scanStateXml, "selectCountReconciliation")
                .contains("c.catalog_origin = s.catalog_origin"));
    }

    private static String render(Configuration configuration, String statementId,
            Map<String, Object> params) {
        return configuration.getMappedStatement(statementId).getBoundSql(params).getSql();
    }

    private static String repeatHex(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append('a');
        }
        return sb.toString();
    }

    @Test
    void mapperInterfacesExposeOnlyTheApprovedPersistenceContract() throws Exception {
        Class<?> catalogMapper = Class.forName(CATALOG_NAMESPACE);
        // 2.0.0：检索/统计/建议的物理表派生方法（selectGroupPage/countGroups/suggestBy*/
        // catalog*/catalogGroup*）已随投影迁移退役删除——集合缩减为维护与回表批准项；
        // 权限下推重构后 selectAuthorizedIdentities 亦退役（EXISTS 半连接替代 identity 物化）。
        // V7 源注册表：upsertSourceRegistry（reconcile 同批同步写入）+
        // selectAuthorizedSourceKeys（授权 source_key 预解析，检索侧数组下推）。
        Set<String> expectedCatalogMethods = new HashSet<>(Arrays.asList(
                "upsertBatch", "selectActiveBySourceKey", "incrementMissing", "resetMissing",
                "markInactive", "selectLatestSeenAt",
                "selectByResourceKey",
                "selectLogicalFamilyLocations", "selectLogicalFamilyLocationsByEnvironments",
                "markOneInactive", "touchVerified",
                // V4/T13 新增批准项：reconcile 回表与投影维护
                "selectActiveByLogicalIdentities", "selectDistinctActiveIdentities",
                "selectActiveKeysBySourceKey",
                // 2.0.21 新批准项:列表装配 DISTINCT ON 去重(source_key 半连接内置)
                "selectActivePositionsByIdentities",
                // V7 源注册表新增批准项
                "upsertSourceRegistry", "selectAuthorizedSourceKeys", "selectAuthorizedSourceKeysForWildcard",
                // 2026-11-13 /sources：来源声明端点读源注册表（来源 × 资源类型）
                "selectSourceRegistryRows", "selectActiveSourceRegistryRows",
                // 2026-11-28 /sources：来源的真实实例名（由已入库资源 instance_name 反推，
                // 供控制台把连接与来源对上；注册表只有 instance_id 与别名，对不上连接实例名）
                "selectInstanceNamesBySourceKeys",
                // 2.0.22 reconcile 性能优化:超时控制
                "setReconcileStatementTimeout",
                // 2.0.60 GC 治理:表级结构指纹投影(签名持久化恢复用)
                "selectTableFingerprintShas",
                // 2026-09-23 跨源收养:扫描期未确认孤行的两级确认(审计缺口②)
                "countConfirmedShardSiblings", "findIsolatedShardPeers",
                // 2026-09-24 stale 失活批:源下线后按 last_seen_at 全局扫尾(审计遗漏①)
                "deactivateStaleRows",
                // 2026-11-21 波7 K4:实例×类型矩阵 + 跨源收养审计两步查询(只读聚合)
                "selectInstanceTypeMatrix", "selectAdoptionGroups", "selectAdoptionSources",
                // 2026-11-21 波8 B3:聚合观测 + catalog-stats 扩维(只读聚合)
                "selectUnconfirmedShardCandidates", "selectAdoptedGroupTotal",
                // 2026-11-22 配置→资源反查(dataId 精确匹配;授权下推;limit=上限+1 truncated 判定)
                "selectReferencingResources",
                // 2026-11-22 RocketMQ INSTANCE 面板:同实例资源类型计数聚合(只读)
                "selectInstanceResourceCounts",
                // 2.0.229 登记对账:孤儿注册行挑选 + 按键退役(唯一 prune 路径)
                "selectSourceRegistryOrphanKeys", "deleteSourceRegistryRows",
                // 云多环境存量自愈（启动期幂等修正 catalog + source_registry + 收集受影响 identity）
                "selectActiveCloudSourcesForEnvHeal", "updateCloudSourceEnvironment",
                "updateSourceRegistryEnvironment", "selectActiveIdentitiesBySourceKey"));
        assertEquals(expectedCatalogMethods,
                Arrays.stream(catalogMapper.getDeclaredMethods()).map(Method::getName).collect(Collectors.toSet()));
        Map<String, List<String>> expectedParamNames = new LinkedHashMap<>();
        expectedParamNames.put("upsertBatch", Collections.singletonList("records"));
        expectedParamNames.put("selectActiveBySourceKey", Arrays.asList("origin", "sourceKey"));
        expectedParamNames.put("incrementMissing", Arrays.asList("origin", "resourceKeys", "updateTime"));
        expectedParamNames.put("resetMissing", Arrays.asList("origin", "resourceKeys", "updateTime"));
        expectedParamNames.put("markInactive", Arrays.asList(
                "origin", "resourceKeys", "threshold", "updateTime"));
        expectedParamNames.put("selectLatestSeenAt", Collections.singletonList("query"));
        expectedParamNames.put("selectByResourceKey", Arrays.asList("origin", "resourceKey"));
        expectedParamNames.put("selectLogicalFamilyLocations",
                Arrays.asList("origin", "logicalFamilyKey", "resourceKey"));
        expectedParamNames.put("selectLogicalFamilyLocationsByEnvironments",
                Arrays.asList("origin", "logicalFamilyKey", "resourceKey", "environments"));
        expectedParamNames.put("markOneInactive", Arrays.asList(
                "origin", "resourceKey", "updateTime"));
        expectedParamNames.put("touchVerified", Arrays.asList(
                "origin", "resourceKeys", "verifiedAt"));
        // V4/T13 新批准项的参数名单
        expectedParamNames.put("selectActiveByLogicalIdentities", Arrays.asList("origin", "identities"));
        expectedParamNames.put("selectActivePositionsByIdentities", Arrays.asList("origin", "identities", "authzSourceKeys"));
        expectedParamNames.put("selectDistinctActiveIdentities", Collections.singletonList("origin"));
        expectedParamNames.put("selectActiveKeysBySourceKey", Arrays.asList("origin", "sourceKey"));
        // V7 源注册表新批准项的参数名单
        expectedParamNames.put("upsertSourceRegistry", Collections.singletonList("records"));
        expectedParamNames.put("selectAuthorizedSourceKeys", Arrays.asList("origin", "authzLocations"));
        // 2026-11-29 2.0.374：ALIYUN 通配坐标的授权来源键（instance-ids: []）
        expectedParamNames.put("selectAuthorizedSourceKeysForWildcard",
                Arrays.asList("origin", "authzLocations"));
        expectedParamNames.put("selectSourceRegistryRows", Arrays.asList("origin", "sourceKeys"));
        expectedParamNames.put("selectActiveSourceRegistryRows", Collections.singletonList("origin"));
        // 2026-11-28：来源→真实实例名（批量），参数与上面同构
        expectedParamNames.put("selectInstanceNamesBySourceKeys", Arrays.asList("origin", "sourceKeys"));
        // 2.0.22 reconcile 性能优化:超时控制
        expectedParamNames.put("setReconcileStatementTimeout", Collections.singletonList("timeoutMs"));
        // 2.0.60 GC 治理:表级结构指纹投影(签名持久化恢复用)
        expectedParamNames.put("selectTableFingerprintShas", Arrays.asList("catalogOrigin", "sourceKey"));
        // 2026-09-23 跨源收养:孤行两级确认的参数名单
        expectedParamNames.put("countConfirmedShardSiblings", Arrays.asList(
                "origin", "sourceKey", "productType", "parentPath", "logicalName"));
        expectedParamNames.put("findIsolatedShardPeers", Arrays.asList(
                "origin", "sourceKey", "productType", "parentPath", "namePrefix"));
        expectedParamNames.put("deactivateStaleRows", Arrays.asList(
                "origin", "staleBefore", "updateTime"));
        // 2026-11-21 波7 K4:矩阵/审计查询的参数名单(授权 source_key IN 下推)
        expectedParamNames.put("selectInstanceTypeMatrix",
                Arrays.asList("origin", "authzSourceKeys"));
        expectedParamNames.put("selectAdoptionGroups",
                Arrays.asList("origin", "authzSourceKeys", "limit", "offset"));
        expectedParamNames.put("selectAdoptionSources",
                Arrays.asList("origin", "authzSourceKeys", "identities"));
        // 2026-11-21 波8 B3:聚合观测 + catalog-stats 扩维的参数名单
        expectedParamNames.put("selectUnconfirmedShardCandidates",
                Arrays.asList("origin", "authzSourceKeys"));
        expectedParamNames.put("selectAdoptedGroupTotal",
                Arrays.asList("origin", "authzSourceKeys"));
        // 2026-11-22 配置→资源反查的参数名单(namespaceId/group 可空=不过滤该维)
        expectedParamNames.put("selectReferencingResources", Arrays.asList(
                "origin", "namespaceId", "group", "dataId", "authzSourceKeys", "limit"));
        // 2026-11-22 RocketMQ INSTANCE 面板:同实例计数聚合的参数名单
        expectedParamNames.put("selectInstanceResourceCounts", Arrays.asList(
                "origin", "productType", "instanceId"));
        // 2.0.229 登记对账:孤儿注册行挑选 + 按键退役
        expectedParamNames.put("selectSourceRegistryOrphanKeys", Arrays.asList(
                "origin", "environment", "providerType", "productType",
                "discoveredKeys", "staleBefore"));
        expectedParamNames.put("deleteSourceRegistryRows", Arrays.asList(
                "origin", "sourceKeys", "staleBefore"));
        // 云多环境存量自愈参数名单
        expectedParamNames.put("selectActiveCloudSourcesForEnvHeal",
                Collections.singletonList("origin"));
        expectedParamNames.put("updateCloudSourceEnvironment",
                Arrays.asList("origin", "sourceKey", "targetEnv", "accountEnv"));
        expectedParamNames.put("updateSourceRegistryEnvironment",
                Arrays.asList("origin", "sourceKey", "targetEnv"));
        expectedParamNames.put("selectActiveIdentitiesBySourceKey",
                Arrays.asList("origin", "sourceKey"));
        for (Method method : catalogMapper.getDeclaredMethods()) {
            assertTrue(Modifier.isPublic(method.getModifiers()));
            assertEquals(expectedParamNames.get(method.getName()), paramNames(method));
        }

        Class<?> scanMapper = Class.forName(SCAN_STATE_NAMESPACE);
        Set<String> expectedScanMethods = new HashSet<>(Arrays.asList(
                "upsert", "selectBySourceKeys", "selectBackoffBlockedSourceKeys",
                "aggregateStatusCounts", "selectFailureRowsBySourceKeys",
                "upsertStructureSignature", "selectStructureSignature",
                // 2026-11-21 波7 K4:孤儿嫌疑查询(adoption-audit 扫描态侧)
                "selectOrphanSuspects",
                // 2026-11-21 波8 B3:扫描计数一致性对账(catalog-stats 附)
                "selectCountReconciliation",
                // 2.0.161:陈旧来源选源(全量状态行,refresh-stale 用)
                "selectAllByOrigin",
                // 2.0.229 登记对账:注册行退役后清理孤儿状态行
                "deleteScanStatesWithoutRegistry",
                // 2.0.180:目录摘要持久化
                "updateReconcileDigest"));
        assertEquals(expectedScanMethods,
                Arrays.stream(scanMapper.getDeclaredMethods()).map(Method::getName).collect(Collectors.toSet()));
        Map<String, List<String>> expectedScanParams = new LinkedHashMap<>();
        expectedScanParams.put("upsert", Collections.singletonList("state"));
        expectedScanParams.put("updateReconcileDigest", Arrays.asList("origin", "sourceKey", "digest"));
        expectedScanParams.put("selectBySourceKeys", Arrays.asList("origin", "sourceKeys"));
        expectedScanParams.put("selectBackoffBlockedSourceKeys", Arrays.asList("origin", "now"));
        expectedScanParams.put("aggregateStatusCounts", Arrays.asList("origin", "sourceKeys"));
        expectedScanParams.put("selectFailureRowsBySourceKeys", Arrays.asList("origin", "sourceKeys"));
        expectedScanParams.put("selectOrphanSuspects",
                Arrays.asList("origin", "authzSourceKeys", "staleBefore"));
        // 2026-11-21 波8 B3:对账查询参数名单
        expectedScanParams.put("selectCountReconciliation",
                Arrays.asList("origin", "authzSourceKeys"));
        // 2.0.60 GC 治理:结构签名持久化
        expectedScanParams.put("upsertStructureSignature",
                Arrays.asList("catalogOrigin", "sourceKey", "signature", "signatureMillis"));
        expectedScanParams.put("selectStructureSignature",
                Arrays.asList("catalogOrigin", "sourceKey"));
        // 2.0.161:refresh-stale 选源(单参数 origin,数百行量级一次取回)
        expectedScanParams.put("selectAllByOrigin", Collections.singletonList("origin"));
        // 2.0.229 登记对账:孤儿状态行按键退役
        expectedScanParams.put("deleteScanStatesWithoutRegistry",
                Arrays.asList("origin", "sourceKeys", "staleBefore"));
        for (Method method : scanMapper.getDeclaredMethods()) {
            assertEquals(expectedScanParams.get(method.getName()), paramNames(method));
        }
    }

    @Test
    void catalogAndScanStateEntitiesContainNoSecretFields() throws Exception {
        Set<String> catalogFields = fieldsOf("io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog");
        assertTrue(catalogFields.containsAll(Arrays.asList(
                "id", "catalogOrigin", "resourceKey", "sourceKey", "providerType",
                "environment", "regionId",
                "productType", "resourceType", "resourceName", "logicalResourceName",
                "logicalFamilyKey", "structureFingerprint", "shardPattern",
                "parentPath", "registrationAlias",
                "instanceId", "instanceName", "namespaceId", "namespaceName", "configGroup", "dataId",
                "safeAttributes", "active", "consecutiveMissingCount", "firstSeenAt", "lastSeenAt",
                "lastVerifiedAt", "createTime", "updateTime")));
        Set<String> scanStateFields = fieldsOf("io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState");
        assertTrue(scanStateFields.containsAll(Arrays.asList(
                "id", "catalogOrigin", "sourceKey", "status", "errorCode", "errorSummary", "lastAttemptAt",
                "lastSuccessAt", "durationMillis", "resourceCount", "createTime", "updateTime")));
        for (String className : Arrays.asList(
                "io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog",
                "io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState")) {
            Class<?> type = Class.forName(className);
            for (Field field : type.getDeclaredFields()) {
                assertFalse(field.getName().toLowerCase().contains("password"));
                assertFalse(field.getName().toLowerCase().contains("secret"));
                assertFalse(field.getName().toLowerCase().contains("token"));
                assertFalse(field.getName().toLowerCase().contains("credential"));
            }
        }
    }

    @Test
    void catalogQueryCarriesOnlyOriginAndLocationWhitelist() throws Exception {
        // 2.0.0：死字段收敛——检索过滤由投影表 Router whereSql 承载（消费 NormalizedQuery），
        // 本类仅剩 catalogOrigin + allowedCatalogLocations 两类参数。
        assertEquals(new HashSet<>(Arrays.asList(
                        "catalogOrigin", "allowedCatalogLocations")),
                fieldsOf("io.github.dengmeiluan.infra.catalog.InfrastructureCatalogQuery"));
    }

    @Test
    void catalogQueryIsImmutableAndCopiesItsCollections() throws Exception {
        Class<?> queryType = Class.forName("io.github.dengmeiluan.infra.catalog.InfrastructureCatalogQuery");
        Method builderMethod = queryType.getMethod("builder");
        Object builder = builderMethod.invoke(null);
        List<InfrastructureAllowedLocation> locations = new java.util.ArrayList<>(
                Collections.singletonList(InfrastructureAllowedLocation.builder().build()));
        builder.getClass().getMethod("allowedCatalogLocations", List.class)
                .invoke(builder, locations);
        Object query = builder.getClass().getMethod("build").invoke(builder);
        locations.add(InfrastructureAllowedLocation.builder().build());

        @SuppressWarnings("unchecked")
        List<InfrastructureAllowedLocation> copied =
                (List<InfrastructureAllowedLocation>) queryType
                        .getMethod("getAllowedCatalogLocations").invoke(query);
        assertEquals(1, copied.size());
        assertThrowsUnsupported(copied);
        assertTrue(Modifier.isFinal(
                queryType.getDeclaredField("allowedCatalogLocations").getModifiers()));
    }

    private static Configuration parse(String... resources) throws IOException {
        Configuration configuration = new Configuration();
        for (String resource : resources) {
            try (InputStream input = Resources.getResourceAsStream(resource)) {
                XMLMapperBuilder parser = new XMLMapperBuilder(
                        input, configuration, resource, configuration.getSqlFragments());
                parser.parse();
            }
        }
        return configuration;
    }

    private static String readResource(String resource) throws IOException {
        try (InputStream input = Resources.getResourceAsStream(resource)) {
            return StreamUtils.copyToString(input, StandardCharsets.UTF_8);
        }
    }

    private static void assertStatementIds(Configuration configuration, String namespace, String... ids) {
        for (String id : ids) {
            assertTrue(configuration.hasStatement(namespace + "." + id), namespace + "." + id);
        }
    }

    private static void assertNoUnboundInterpolation(String xml) {
        assertFalse(xml.matches("(?s).*\\$\\{[^}]+}.*"));
    }

    private static String statement(String xml, String statementId) {
        for (String tag : Arrays.asList("select", "update", "insert", "delete")) {
            String start = "<" + tag + " id=\"" + statementId + "\"";
            if (xml.contains(start)) {
                return between(xml, start, "</" + tag + ">");
            }
        }
        throw new AssertionError("Missing mapper statement: " + statementId);
    }

    private static String between(String text, String start, String end) {
        int from = text.indexOf(start);
        assertTrue(from >= 0, "missing XML section: " + start);
        int to = text.indexOf(end, from);
        assertTrue(to >= 0, "missing XML section end: " + end);
        return text.substring(from, to);
    }

    private static int occurrences(String value, String needle) {
        int count = 0;
        int offset = 0;
        while ((offset = value.indexOf(needle, offset)) >= 0) {
            count++;
            offset += needle.length();
        }
        return count;
    }

    private static void assertBoundNonEmptyKeyList(String statement) {
        assertTrue(statement.contains("resourceKeys != null and resourceKeys.size > 0"));
        assertTrue(statement.contains("resource_key in"));
        assertTrue(statement.matches("(?s).*<otherwise>\\s*(?:and\\s+)?1\\s*=\\s*0\\s*</otherwise>.*"));
    }

    private static List<String> paramNames(Method method) {
        return Arrays.stream(method.getParameters())
                .map(Parameter::getAnnotations)
                .map(annotations -> Arrays.stream(annotations)
                        .filter(annotation -> annotation instanceof org.apache.ibatis.annotations.Param)
                        .map(annotation -> ((org.apache.ibatis.annotations.Param) annotation).value())
                        .findFirst().orElse(null))
                .collect(Collectors.toList());
    }

    private static Set<String> fieldsOf(String className) throws ClassNotFoundException {
        return Arrays.stream(Class.forName(className).getDeclaredFields())
                .filter(field -> !field.isSynthetic())
                .map(Field::getName)
                .collect(Collectors.toSet());
    }

    private static void assertThrowsUnsupported(List<?> value) {
        try {
            @SuppressWarnings("unchecked")
            List<Object> mutable = (List<Object>) value;
            mutable.add(new Object());
            throw new AssertionError("expected an unmodifiable list");
        } catch (UnsupportedOperationException expected) {
            // expected
        }
    }

    private static final class ResourceGroupFixture {
        private final String productType;
        private final String resourceType;
        private final String resourceName;
        private final String parentPath;

        private ResourceGroupFixture(String productType, String resourceType,
                                     String resourceName, String parentPath) {
            this.productType = productType;
            this.resourceType = resourceType;
            this.resourceName = resourceName;
            this.parentPath = parentPath;
        }
    }
}
