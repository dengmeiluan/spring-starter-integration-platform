package io.github.dengmeiluan.infra.mcp.action;

import io.github.dengmeiluan.infra.catalog.*;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.*;
import io.github.dengmeiluan.infra.core.*;
import io.github.dengmeiluan.infra.dto.*;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.*;
import io.github.dengmeiluan.infra.mcp.key.*;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.vo.*;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static io.github.dengmeiluan.infra.mcp.action.McpActionArguments.*;
import static io.github.dengmeiluan.infra.mcp.action.McpActionCache.scopeFingerprint;
import static io.github.dengmeiluan.infra.mcp.action.McpActionCache.sorted;
import static io.github.dengmeiluan.infra.mcp.action.McpResponseEnvelopeFactory.*;
import static io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard.*;

/** Table inspect, cross-env table schema diff, database inspect & ES/Milvus index inspect actions. */
public final class McpTableAndIndexInspectActions {

    private static final int MAX_DDL_DIFF_LINES = 200;
    private static final int MAX_DDL_DIFF_CHARS = 16 * 1024;
    private static final int MAX_DDL_LCS_SIDE_LINES = 400;
    private static final int MAX_MAPPING_FIELDS = 100;

    private final McpActionServices services;
    private final McpResourceActions resourceActions;
    private final McpTopicAndConsumerInspectActions topicActions;

    public McpTableAndIndexInspectActions(McpActionServices services,
                                          McpResourceActions resourceActions,
                                          McpTopicAndConsumerInspectActions topicActions) {
        this.services = services;
        this.resourceActions = resourceActions;
        this.topicActions = topicActions;
    }

    /** ES index-mapping 含 _settings 时显式抽出 number_of_shards / number_of_replicas 等结构化摘要；无 settings 原样透传 VO。 */
    public Object enrichIndexMappingWithSettings(Object raw, String environment) {
        if (!(raw instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO)) {
            return raw;
        }
        io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO vo =
                (io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO) raw;
        String text = vo.getDefinitionText();
        if (text == null || text.trim().isEmpty() || !text.trim().startsWith("{")) {
            return raw;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode root = services.objectMapper.readTree(text);
            if (root == null || !root.isObject() || !root.has("settings")) {
                return raw;
            }
            com.fasterxml.jackson.databind.JsonNode settingsNode = root.get("settings");
            com.fasterxml.jackson.databind.JsonNode indexSettings =
                    settingsNode != null && settingsNode.has("index") && settingsNode.get("index").isObject()
                            ? settingsNode.get("index") : settingsNode;
            Map<String, Object> extracted = new LinkedHashMap<String, Object>();
            if (indexSettings != null && indexSettings.isObject()) {
                copyJsonScalar(indexSettings, "number_of_shards", extracted);
                copyJsonScalar(indexSettings, "number_of_replicas", extracted);
                copyJsonScalar(indexSettings, "refresh_interval", extracted);
            }
            if (extracted.isEmpty() && environment == null) {
                return raw;
            }
            Map<String, Object> enriched = new LinkedHashMap<String, Object>();
            enriched.put("definitionText", text);
            if (!extracted.isEmpty()) {
                enriched.put("settings", extracted);
            }
            if (environment != null) {
                enriched.put("environment", environment);
            }
            return enriched;
        } catch (Exception ignored) {
            return raw;
        }
    }

    private static void copyJsonScalar(com.fasterxml.jackson.databind.JsonNode node,
                                       String field, Map<String, Object> target) {
        com.fasterxml.jackson.databind.JsonNode value = node.get(field);
        if (value != null && !value.isNull() && value.isValueNode()) {
            target.put(field, value.asText());
        }
    }

    /**
     * P1 一站式表排障（infra_resources.table-inspect）：一次调用拿齐表定位、托管实例、安全脱敏连接摘要、
     * 估算行数、存储字节（dataBytes/indexBytes/totalBytes）、列、索引与 DDL。绝不暴露生产写凭据。
     */
    public Object invokeTableInspect(McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = str(args, "resourceKey");
        String tableName = str(args, "tableName");
        String environment = str(args, "environment");
        String database = str(args, "database");
        String rawVariant = str(args, "structureVariantId");
        final String variant = (rawVariant == null || rawVariant.trim().isEmpty())
                ? null : rawVariant.trim();
        final String envFilter = (environment == null || environment.trim().isEmpty())
                ? null : environment.trim();
        final InfrastructureAccessScope scope = resourceActions.resourceScope(principal);

        if ((resourceKey == null || resourceKey.trim().isEmpty())
                && (tableName == null || tableName.trim().isEmpty())) {
            throw McpException.invalidParams("请至少提供 resourceKey 或 tableName");
        }
        String resolvedKey = resourceKey == null ? null : resourceKey.trim();
        if (resolvedKey == null || resolvedKey.isEmpty()) {
            Object resolution = topicActions.resolveResourceByName(
                    tableName.trim(), InfrastructureResourceType.TABLE, envFilter, database, scope);
            if (resolution instanceof Map) {
                return resolution;
            }
            resolvedKey = String.valueOf(resolution);
        }
        final String finalKey = resolvedKey;
        return resourceActions.translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                InfrastructureResourceDetailVO detail = services.resourceLocatorService.detail(finalKey, scope);
                io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO meta =
                        services.resourceLocatorService.tableMetadata(finalKey, variant, envFilter, scope);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("resourceKey", finalKey);
                String resolvedName = detail != null && detail.getResource() != null
                        ? detail.getResource().getResourceName()
                        : (tableName == null ? null : tableName.trim());
                out.put("tableName", resolvedName);
                out.put("productType", detail != null && detail.getResource() != null
                        && detail.getResource().getProductType() != null
                        ? detail.getResource().getProductType().name() : null);
                out.put("environment", envFilter != null ? envFilter : McpTopicAndConsumerInspectActions.firstEnvironmentOf(detail));
                out.put("database", database != null && !database.trim().isEmpty()
                        ? database.trim() : McpTopicAndConsumerInspectActions.firstParentPathOf(detail, envFilter));
                out.put("hosting", McpTopicAndConsumerInspectActions.safeHostingSummary(detail, envFilter));
                out.put("connections", topicActions.safeRelatedConnections(principal, detail, "table-inspect"));
                String resolvedVariant = variant;
                if (resolvedVariant == null && detail != null && detail.getStructureVariants() != null
                        && !detail.getStructureVariants().isEmpty()
                        && detail.getStructureVariants().get(0) != null) {
                    resolvedVariant = detail.getStructureVariants().get(0).getStructureVariantId();
                }
                if (meta != null) {
                    out.put("structureVariantId", resolvedVariant);
                    out.put("tableComment", meta.getTableComment());
                    out.put("estimatedRows", meta.getEstimatedRows());
                    out.put("estimatedRowsSource", meta.getEstimatedRowsSource());
                    out.put("statisticsUpdatedAt", meta.getStatisticsUpdatedAt());
                    out.put("dataBytes", meta.getDataBytes());
                    out.put("indexBytes", meta.getIndexBytes());
                    out.put("totalBytes", meta.getTotalBytes());
                    out.put("columns", meta.getColumns());
                    out.put("indexes", meta.getIndexes());
                    out.put("ddl", meta.getDdl());
                    out.put("ddlTruncated", Boolean.valueOf(meta.isDdlTruncated()));
                    out.put("ddlSections", meta.getDdlSections());
                }
                return out;
            }
        });
    }

    /**
     * P1 一站式 Topic 健康诊断（infra_resources.topic-health）：一次调用拿齐分区数、关联/在线消费组数、
     * 总堆积、归一化健康状态、托管实例、安全脱敏连接摘要与消费组明细。
     */

    public Object invokeTableSchemaDiff(final McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = trimToNullText(str(args, "resourceKey"));
        final String tableName = trimToNullText(str(args, "tableName"));
        final String database = trimToNullText(str(args, "database"));
        final String leftEnv = trimToNullText(str(args, "leftEnvironment"));
        final String rightEnv = trimToNullText(str(args, "rightEnvironment"));
        final String leftVariant = trimToNullText(str(args, "leftVariantId"));
        final String rightVariant = trimToNullText(str(args, "rightVariantId"));
        final InfrastructureAccessScope scope = resourceActions.resourceScope(principal);

        if (resourceKey == null && tableName == null) {
            throw McpException.invalidParams("请至少提供 resourceKey 或 tableName");
        }
        boolean hasBothEnvs = leftEnv != null && rightEnv != null;
        boolean hasBothVariants = leftVariant != null && rightVariant != null;
        if (!hasBothEnvs && !hasBothVariants) {
            if ((leftEnv != null) != (rightEnv != null)) {
                throw McpException.invalidParams("跨环境对比必须同时提供 leftEnvironment 与 rightEnvironment");
            }
            if ((leftVariant != null) != (rightVariant != null)) {
                throw McpException.invalidParams("跨结构变体对比必须同时提供 leftVariantId 与 rightVariantId");
            }
            throw McpException.invalidParams(
                    "请指定对比两侧：提供 leftEnvironment + rightEnvironment，或提供 leftVariantId + rightVariantId");
        }
        boolean sameEnv = (leftEnv == null && rightEnv == null)
                || (leftEnv != null && rightEnv != null && leftEnv.equalsIgnoreCase(rightEnv));
        boolean sameVariant = (leftVariant == null && rightVariant == null)
                || (leftVariant != null && rightVariant != null && leftVariant.equals(rightVariant));
        if (sameEnv && sameVariant) {
            throw McpException.invalidParams("左右对比坐标完全相同，请指定不同的环境或结构变体");
        }

        String resolvedKey = resourceKey;
        if (resolvedKey == null) {
            Object resolution = topicActions.resolveResourceByName(
                    tableName, InfrastructureResourceType.TABLE, null, database, scope);
            if (resolution instanceof Map) {
                return resolution;
            }
            resolvedKey = String.valueOf(resolution);
        }
        final String finalKey = resolvedKey;
        return resourceActions.translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
                McpTaskStore.reportProgress("fetching_table_metadata", 0, 2, null, null);
                final io.github.dengmeiluan.infra.core.InfrastructureCancelContext.CancelToken cancelToken =
                        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.current();

                java.util.concurrent.Callable<io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO> leftTask =
                        new java.util.concurrent.Callable<io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO>() {
                            @Override
                            public io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO call() {
                                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.Scope s =
                                        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.enter(cancelToken);
                                try {
                                    io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
                                    return services.resourceLocatorService.tableMetadata(finalKey, leftVariant, leftEnv, scope);
                                } finally {
                                    s.close();
                                }
                            }
                        };
                java.util.concurrent.Callable<io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO> rightTask =
                        new java.util.concurrent.Callable<io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO>() {
                            @Override
                            public io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO call() {
                                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.Scope s =
                                        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.enter(cancelToken);
                                try {
                                    io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
                                    return services.resourceLocatorService.tableMetadata(finalKey, rightVariant, rightEnv, scope);
                                } finally {
                                    s.close();
                                }
                            }
                        };

                List<io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO> pair =
                        runParallelPair(leftTask, rightTask);
                io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO leftMeta = pair.get(0);
                io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO rightMeta = pair.get(1);
                if (leftMeta == null || rightMeta == null) {
                    throw McpException.invalidParams("未能同时获取左右两侧表元数据（left="
                            + (leftMeta != null) + ", right=" + (rightMeta != null) + "）");
                }
                McpTaskStore.reportProgress("computing_schema_diff", 2, 2, null, null);

                Map<String, Object> columnDiff = diffTableColumns(leftMeta.getColumns(), rightMeta.getColumns());
                Map<String, Object> indexDiff = diffTableIndexes(leftMeta.getIndexes(), rightMeta.getIndexes());
                Map<String, Object> rowCountDiff = diffRowCount(leftMeta, rightMeta);
                Map<String, Object> storageBytesDiff = diffStorageBytes(leftMeta, rightMeta);
                Map<String, Object> ddlDiff = diffTableDdl(leftMeta.getDdl(), rightMeta.getDdl());

                boolean columnsIdentical = Boolean.TRUE.equals(columnDiff.get("identical"));
                boolean indexesIdentical = Boolean.TRUE.equals(indexDiff.get("identical"));
                boolean identical = columnsIdentical && indexesIdentical;

                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("resourceKey", finalKey);
                out.put("tableName", McpTopicAndConsumerInspectActions.firstNonBlankString(
                        leftMeta.getPhysicalResourceName(), rightMeta.getPhysicalResourceName(), tableName));
                out.put("identical", Boolean.valueOf(identical));
                out.put("left", tableDiffSideSummary(leftMeta, leftEnv, leftVariant));
                out.put("right", tableDiffSideSummary(rightMeta, rightEnv, rightVariant));
                out.put("columnDiff", columnDiff);
                out.put("indexDiff", indexDiff);
                out.put("rowCountDiff", rowCountDiff);
                out.put("storageBytesDiff", storageBytesDiff);
                out.put("ddlDiff", ddlDiff);
                return out;
            }
        });
    }

    /**
     * 3) 一站式数据库巡检（infra_resources.database-inspect）：
     * 返回库状态与面板摘要、经 McpCredentialPolicy 裁剪的托管连接以及归属该库的分页表清单。
     */
    public Object invokeDatabaseInspect(final McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = trimToNullText(str(args, "resourceKey"));
        final String dbNameArg = trimToNullText(str(args, "databaseName"));
        final String envFilter = trimToNullText(str(args, "environment"));
        final String keyword = trimToNullText(str(args, "keyword"));
        final int pageNum = boundedIntArg(args, "pageNum", 1, 1, 10000);
        final int pageSize = boundedIntArg(args, "pageSize", 20, 1, 100);
        final boolean refresh = bool(args, "refresh", false);
        final InfrastructureAccessScope scope = resourceActions.resourceScope(principal);

        if (resourceKey == null && dbNameArg == null) {
            throw McpException.invalidParams("请至少提供 resourceKey 或 databaseName");
        }
        String resolvedKey = resourceKey;
        if (resolvedKey == null) {
            try {
                Object resolution = topicActions.resolveResourceByName(
                        dbNameArg, InfrastructureResourceType.DATABASE, envFilter, null, scope);
                if (resolution instanceof Map) {
                    return resolution;
                }
                resolvedKey = String.valueOf(resolution);
            } catch (McpException notFoundInDb) {
                Object schemaResolution = topicActions.resolveResourceByName(
                        dbNameArg, InfrastructureResourceType.SCHEMA, envFilter, null, scope);
                if (schemaResolution instanceof Map) {
                    return schemaResolution;
                }
                resolvedKey = String.valueOf(schemaResolution);
            }
        }
        final String finalKey = resolvedKey;
        return resourceActions.translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                InfrastructureResourceDetailVO detail = services.resourceLocatorService.detail(finalKey, scope);
                String resolvedDbName = detail != null && detail.getResource() != null
                        && detail.getResource().getResourceName() != null
                        ? detail.getResource().getResourceName() : dbNameArg;
                InfrastructureProductType productEnum = detail != null && detail.getResource() != null
                        ? detail.getResource().getProductType() : null;
                String resourceTypeName = detail != null && detail.getResource() != null
                        && detail.getResource().getResourceType() != null
                        ? detail.getResource().getResourceType().name() : "DATABASE";
                String resolvedEnv = envFilter != null ? envFilter : McpTopicAndConsumerInspectActions.firstEnvironmentOf(detail);

                List<String> notes = new ArrayList<String>();
                io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel = null;
                try {
                    Object panelObj = resourceActions.detailPanelsCached(principal, finalKey, envFilter, refresh);
                    if (panelObj instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) {
                        panel = (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) panelObj;
                    }
                } catch (RuntimeException ex) {
                    notes.add("实时面板暂不可用（" + ex.getClass().getSimpleName() + "），仅返回目录与表清单");
                }

                Map<String, Object> panelSummary = extractFlatPanelSummary(panel);
                String status = McpTopicAndConsumerInspectActions.firstStringFromMap(panelSummary, "状态", "健康状态", "运行状态", "status", "health");
                if (status == null) {
                    status = panel != null ? "AVAILABLE" : "CATALOG_ONLY";
                }

                // 分页查询归属该数据库的表清单
                InfrastructureResourceQuery tableQuery = new InfrastructureResourceQuery();
                tableQuery.setResourceTypes(Collections.singletonList(InfrastructureResourceType.TABLE));
                if (resolvedDbName != null) {
                    tableQuery.setParentPath(resolvedDbName);
                }
                if (envFilter != null) {
                    tableQuery.setEnvironments(Collections.singletonList(envFilter));
                }
                if (productEnum != null) {
                    tableQuery.setProductTypes(Collections.singletonList(productEnum));
                }
                if (keyword != null) {
                    tableQuery.setKeyword(keyword);
                }
                tableQuery.setPageNum(pageNum);
                tableQuery.setPageSize(pageSize);

                PageResult<InfrastructureResourceGroupVO> tablePage =
                        services.resourceLocatorService.search(tableQuery, scope);
                List<Map<String, Object>> tables = new ArrayList<Map<String, Object>>();
                long tableTotal = 0L;
                if (tablePage != null) {
                    tableTotal = tablePage.getTotal();
                    if (tablePage.getRecords() != null) {
                        for (InfrastructureResourceGroupVO item : tablePage.getRecords()) {
                            if (item == null) {
                                continue;
                            }
                            Map<String, Object> row = new LinkedHashMap<String, Object>();
                            row.put("resourceKey", item.getResourceKey());
                            row.put("tableName", item.getResourceName());
                            row.put("logicalResourceName", item.getLogicalResourceName());
                            row.put("productType", item.getProductType() == null ? null : item.getProductType().name());
                            row.put("parentPaths", item.getParentPaths());
                            row.put("environments", item.getEnvironments());
                            row.put("structureStatus", item.getStructureStatus() == null
                                    ? null : item.getStructureStatus().name());
                            row.put("instanceCount", Integer.valueOf(item.getInstanceCount()));
                            row.put("physicalResourceCount", Integer.valueOf(item.getPhysicalResourceCount()));
                            tables.add(row);
                        }
                    }
                }
                boolean hasMore = ((long) pageNum * (long) pageSize) < tableTotal;

                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("resourceKey", finalKey);
                out.put("databaseName", resolvedDbName);
                out.put("resourceType", resourceTypeName);
                out.put("productType", productEnum == null ? null : productEnum.name());
                out.put("environment", resolvedEnv);
                out.put("status", status);
                out.put("panelSummary", panelSummary);
                out.put("panelSource", panel == null ? null : panel.getPanelKind());
                out.put("hosting", McpTopicAndConsumerInspectActions.safeHostingSummary(detail, envFilter));
                out.put("connections", topicActions.safeRelatedConnections(principal, detail, "database-inspect"));
                out.put("tables", tables);
                out.put("tableTotal", Long.valueOf(tableTotal));
                out.put("pageNum", Integer.valueOf(pageNum));
                out.put("pageSize", Integer.valueOf(pageSize));
                out.put("hasMore", Boolean.valueOf(hasMore));
                if (!notes.isEmpty()) {
                    out.put("notes", notes);
                }
                return out;
            }
        });
    }

    /**
     * 4) 一站式索引 / 向量集合诊断（infra_resources.index-inspect）：
     * 同时兼容 Elasticsearch INDEX（健康、分片、文档数、存储字节、settings、mapping 字段摘要、别名）
     * 与 Milvus COLLECTION（loadState、entityCount、vectorDimension、metricType、indexType、schema、分区）。
     */
    public Object invokeIndexInspect(final McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = trimToNullText(str(args, "resourceKey"));
        final String indexNameArg = trimToNullText(str(args, "indexName"));
        final String collectionNameArg = trimToNullText(str(args, "collectionName"));
        final String envFilter = trimToNullText(str(args, "environment"));
        final boolean refresh = bool(args, "refresh", false);
        final InfrastructureAccessScope scope = resourceActions.resourceScope(principal);

        if (resourceKey == null && indexNameArg == null && collectionNameArg == null) {
            throw McpException.invalidParams("请至少提供 resourceKey、indexName 或 collectionName");
        }
        String resolvedKey = resourceKey;
        if (resolvedKey == null) {
            if (collectionNameArg != null && indexNameArg == null) {
                Object resolution = topicActions.resolveResourceByName(
                        collectionNameArg, InfrastructureResourceType.COLLECTION, envFilter, null, scope);
                if (resolution instanceof Map) {
                    return resolution;
                }
                resolvedKey = String.valueOf(resolution);
            } else {
                String lookupName = indexNameArg != null ? indexNameArg : collectionNameArg;
                try {
                    Object resolution = topicActions.resolveResourceByName(
                            lookupName, InfrastructureResourceType.INDEX, envFilter, null, scope);
                    if (resolution instanceof Map) {
                        return resolution;
                    }
                    resolvedKey = String.valueOf(resolution);
                } catch (McpException notFoundIndex) {
                    Object resolution = topicActions.resolveResourceByName(
                            lookupName, InfrastructureResourceType.COLLECTION, envFilter, null, scope);
                    if (resolution instanceof Map) {
                        return resolution;
                    }
                    resolvedKey = String.valueOf(resolution);
                }
            }
        }
        final String finalKey = resolvedKey;
        return resourceActions.translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                InfrastructureResourceDetailVO detail = services.resourceLocatorService.detail(finalKey, scope);
                InfrastructureResourceType rType = detail != null && detail.getResource() != null
                        ? detail.getResource().getResourceType() : null;
                InfrastructureProductType pType = detail != null && detail.getResource() != null
                        ? detail.getResource().getProductType() : null;
                String resolvedName = detail != null && detail.getResource() != null
                        && detail.getResource().getResourceName() != null
                        ? detail.getResource().getResourceName()
                        : McpTopicAndConsumerInspectActions.firstNonBlankString(collectionNameArg, indexNameArg);
                String resolvedEnv = envFilter != null ? envFilter : McpTopicAndConsumerInspectActions.firstEnvironmentOf(detail);

                List<String> notes = new ArrayList<String>();
                io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel = null;
                try {
                    Object panelObj = resourceActions.detailPanelsCached(principal, finalKey, envFilter, refresh);
                    if (panelObj instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) {
                        panel = (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) panelObj;
                    }
                } catch (RuntimeException ex) {
                    notes.add("实时面板暂不可用（" + ex.getClass().getSimpleName() + "），已尝试元信息补全");
                }

                boolean isMilvus = rType == InfrastructureResourceType.COLLECTION
                        || pType == InfrastructureProductType.MILVUS
                        || (panel != null && "MILVUS_COLLECTION".equalsIgnoreCase(panel.getPanelKind()));

                if (isMilvus) {
                    return buildMilvusCollectionInspect(
                            principal, detail, panel, finalKey, resolvedName,
                            pType == null ? "MILVUS" : pType.name(), resolvedEnv, envFilter, notes);
                }
                return buildElasticsearchIndexInspect(
                        principal, scope, detail, panel, finalKey, resolvedName,
                        pType == null ? "ELASTICSEARCH" : pType.name(), resolvedEnv, envFilter, notes);
            }
        });
    }

    private Map<String, Object> buildElasticsearchIndexInspect(
            McpPrincipal principal, InfrastructureAccessScope scope,
            InfrastructureResourceDetailVO detail,
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel,
            String finalKey, String indexName, String productType,
            String resolvedEnv, final String envFilter, List<String> notes) {
        String health = null;
        String status = null;
        Integer primaryShards = null;
        Integer replicaShards = null;
        Long docsCount = null;
        Long deletedDocs = null;
        String storeSize = null;
        Long storeBytes = null;
        String refreshInterval = null;
        Set<String> aliases = new LinkedHashSet<String>();
        Map<String, Object> shardsSummary = new LinkedHashMap<String, Object>();

        if (panel != null && panel.getSections() != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section : panel.getSections()) {
                if (section == null) {
                    continue;
                }
                if (section.getEntries() != null) {
                    for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Entry entry
                            : section.getEntries()) {
                        if (entry == null || entry.getLabel() == null) {
                            continue;
                        }
                        String lbl = entry.getLabel().trim();
                        String val = trimToNullText(entry.getValue());
                        if (val == null) {
                            continue;
                        }
                        if (health == null && ("健康".equals(lbl) || "健康状态".equals(lbl) || "health".equalsIgnoreCase(lbl))) {
                            health = val;
                        } else if (status == null && ("状态".equals(lbl) || "索引状态".equals(lbl) || "status".equalsIgnoreCase(lbl))) {
                            status = val;
                        } else if (primaryShards == null && ("主分片".equals(lbl) || "主分片数".equals(lbl))) {
                            primaryShards = McpTopicAndConsumerInspectActions.parseFirstInteger(val);
                        } else if (replicaShards == null && ("副本分片".equals(lbl) || "副本数".equals(lbl) || "副本分片数".equals(lbl))) {
                            replicaShards = McpTopicAndConsumerInspectActions.parseFirstInteger(val);
                        } else if (docsCount == null && ("文档数".equals(lbl) || "总文档数".equals(lbl))) {
                            docsCount = McpTopicAndConsumerInspectActions.parseCountLong(val);
                        } else if (deletedDocs == null && ("已删除文档".equals(lbl) || "删除文档数".equals(lbl))) {
                            deletedDocs = McpTopicAndConsumerInspectActions.parseCountLong(val);
                        } else if (storeSize == null && ("存储".equals(lbl) || "存储大小".equals(lbl) || "占用空间".equals(lbl))) {
                            storeSize = val;
                            storeBytes = parseHumanBytes(val);
                        } else if (refreshInterval == null && ("刷新间隔".equals(lbl) || "refresh_interval".equalsIgnoreCase(lbl))) {
                            refreshInterval = val;
                        }
                    }
                }
                String secKey = section.getKey() == null ? "" : section.getKey().toLowerCase(Locale.ROOT);
                if ("aliases".equals(secKey) && section.getRows() != null) {
                    for (List<String> row : section.getRows()) {
                        if (row != null && !row.isEmpty() && trimToNullText(row.get(0)) != null) {
                            aliases.add(row.get(0).trim());
                        }
                    }
                } else if ("shards".equals(secKey) && section.getRows() != null) {
                    int total = 0;
                    int started = 0;
                    int unassigned = 0;
                    List<String> cols = section.getColumns();
                    for (List<String> row : section.getRows()) {
                        if (row == null || row.isEmpty()) {
                            continue;
                        }
                        total++;
                        for (int i = 0; i < row.size(); i++) {
                            String col = cols != null && i < cols.size() ? cols.get(i) : "";
                            String cell = row.get(i);
                            if (cell != null && (col.contains("状态") || col.toLowerCase(Locale.ROOT).contains("state"))) {
                                if ("STARTED".equalsIgnoreCase(cell.trim())) {
                                    started++;
                                } else if ("UNASSIGNED".equalsIgnoreCase(cell.trim())) {
                                    unassigned++;
                                }
                            }
                        }
                    }
                    shardsSummary.put("totalShards", Integer.valueOf(total));
                    shardsSummary.put("startedShards", Integer.valueOf(started));
                    shardsSummary.put("unassignedShards", Integer.valueOf(unassigned));
                }
            }
        }

        // 解析 indexMapping JSON（settings + mappings.properties + aliases）
        Map<String, Object> settings = new LinkedHashMap<String, Object>();
        List<Map<String, Object>> mappingFields = new ArrayList<Map<String, Object>>();
        boolean mappingTruncated = false;
        try {
            final String normalizedEnv = envFilter == null ? "" : envFilter.toLowerCase(Locale.ROOT);
            String cacheKind = normalizedEnv.isEmpty() ? "INDEX_MAPPING" : "INDEX_MAPPING|env=" + normalizedEnv;
            Object rawDef = resourceActions.definitionCached(principal, cacheKind, finalKey,
                    new java.util.function.Supplier<Object>() {
                        @Override
                        public Object get() {
                            if (normalizedEnv.isEmpty()) {
                                return services.resourceLocatorService.indexMapping(finalKey, scope);
                            }
                            return services.resourceLocatorService.indexMapping(finalKey, envFilter, scope);
                        }
                    });
            if (rawDef instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO) {
                String defText = ((io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO) rawDef)
                        .getDefinitionText();
                if (defText != null && defText.trim().startsWith("{")) {
                    com.fasterxml.jackson.databind.JsonNode root = services.objectMapper.readTree(defText);
                    if (root != null && root.isObject()) {
                        // ES 原始响应可能是 { "<indexName>": { mappings: ..., settings: ..., aliases: ... } }
                        com.fasterxml.jackson.databind.JsonNode container = root;
                        if (!root.has("mappings") && !root.has("settings") && !root.has("properties")
                                && root.size() == 1) {
                            com.fasterxml.jackson.databind.JsonNode first = root.elements().next();
                            if (first != null && first.isObject()) {
                                container = first;
                            }
                        }
                        com.fasterxml.jackson.databind.JsonNode settingsNode = container.get("settings");
                        if (settingsNode != null && settingsNode.isObject()) {
                            com.fasterxml.jackson.databind.JsonNode idxSettings =
                                    settingsNode.has("index") && settingsNode.get("index").isObject()
                                            ? settingsNode.get("index") : settingsNode;
                            copyJsonScalar(idxSettings, "number_of_shards", settings);
                            copyJsonScalar(idxSettings, "number_of_replicas", settings);
                            copyJsonScalar(idxSettings, "refresh_interval", settings);
                            copyJsonScalar(idxSettings, "creation_date", settings);
                            copyJsonScalar(idxSettings, "provided_name", settings);
                            if (primaryShards == null && settings.get("number_of_shards") != null) {
                                primaryShards = McpTopicAndConsumerInspectActions.parseFirstInteger(String.valueOf(settings.get("number_of_shards")));
                            }
                            if (replicaShards == null && settings.get("number_of_replicas") != null) {
                                replicaShards = McpTopicAndConsumerInspectActions.parseFirstInteger(String.valueOf(settings.get("number_of_replicas")));
                            }
                            if (refreshInterval == null && settings.get("refresh_interval") != null) {
                                refreshInterval = String.valueOf(settings.get("refresh_interval"));
                            }
                        }
                        com.fasterxml.jackson.databind.JsonNode aliasesNode = container.get("aliases");
                        if (aliasesNode != null && aliasesNode.isObject()) {
                            java.util.Iterator<String> names = aliasesNode.fieldNames();
                            while (names.hasNext()) {
                                aliases.add(names.next());
                            }
                        }
                        com.fasterxml.jackson.databind.JsonNode propsNode = null;
                        if (container.has("mappings") && container.get("mappings").isObject()) {
                            propsNode = container.get("mappings").get("properties");
                        } else if (container.has("properties") && container.get("properties").isObject()) {
                            propsNode = container.get("properties");
                        }
                        if (propsNode != null && propsNode.isObject()) {
                            int[] totalSeen = new int[]{0};
                            collectEsMappingFields("", propsNode, 0, mappingFields, totalSeen);
                            mappingTruncated = totalSeen[0] > mappingFields.size();
                        }
                    }
                }
            }
        } catch (Exception ex) {
            notes.add("index-mapping 详情暂不可用（" + ex.getClass().getSimpleName() + "）");
        }

        if (refreshInterval != null && !settings.containsKey("refresh_interval")) {
            settings.put("refresh_interval", refreshInterval);
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("resourceKey", finalKey);
        out.put("kind", "ELASTICSEARCH_INDEX");
        out.put("indexName", indexName);
        out.put("productType", productType);
        out.put("environment", resolvedEnv);
        out.put("health", health);
        out.put("status", status);
        out.put("primaryShards", primaryShards);
        out.put("replicaShards", replicaShards);
        out.put("docsCount", docsCount);
        if (deletedDocs != null) {
            out.put("deletedDocs", deletedDocs);
        }
        out.put("storeSize", storeSize);
        out.put("storeBytes", storeBytes);
        out.put("settings", settings);
        out.put("mappingFieldCount", Integer.valueOf(mappingFields.size()));
        out.put("mappingFields", mappingFields);
        out.put("mappingTruncated", Boolean.valueOf(mappingTruncated));
        out.put("aliases", new ArrayList<String>(aliases));
        if (!shardsSummary.isEmpty()) {
            out.put("shards", shardsSummary);
        }
        out.put("hosting", McpTopicAndConsumerInspectActions.safeHostingSummary(detail, envFilter));
        out.put("connections", topicActions.safeRelatedConnections(principal, detail, "index-inspect"));
        out.put("panelSource", panel == null ? null : panel.getPanelKind());
        if (!notes.isEmpty()) {
            out.put("notes", notes);
        }
        return out;
    }

    private Map<String, Object> buildMilvusCollectionInspect(
            McpPrincipal principal,
            InfrastructureResourceDetailVO detail,
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel,
            String finalKey, String collectionName, String productType,
            String resolvedEnv, String envFilter, List<String> notes) {
        String loadState = null;
        Long entityCount = null;
        Integer vectorDimension = null;
        String metricType = null;
        String indexType = null;
        Integer partitionCount = null;
        Integer shardsNum = null;
        String consistencyLevel = null;
        Set<String> partitions = new LinkedHashSet<String>();
        List<Map<String, Object>> schemaFields = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> indexes = new ArrayList<Map<String, Object>>();

        if (panel != null && panel.getSections() != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section : panel.getSections()) {
                if (section == null) {
                    continue;
                }
                if (section.getEntries() != null) {
                    for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Entry entry
                            : section.getEntries()) {
                        if (entry == null || entry.getLabel() == null) {
                            continue;
                        }
                        String lbl = entry.getLabel().trim();
                        String lower = lbl.toLowerCase(Locale.ROOT);
                        String val = trimToNullText(entry.getValue());
                        if (val == null) {
                            continue;
                        }
                        if (loadState == null && ("加载状态".equals(lbl) || "状态".equals(lbl) || lower.contains("load"))) {
                            loadState = val;
                        } else if (entityCount == null && ("行数".equals(lbl) || "实体数".equals(lbl)
                                || "向量数".equals(lbl) || lower.contains("entity") || lower.contains("row"))) {
                            entityCount = McpTopicAndConsumerInspectActions.parseCountLong(val);
                        } else if (vectorDimension == null && ("向量维度".equals(lbl) || "维度".equals(lbl)
                                || lower.contains("dim"))) {
                            vectorDimension = McpTopicAndConsumerInspectActions.parseFirstInteger(val);
                        } else if (indexType == null && ("向量索引".equals(lbl) || "索引类型".equals(lbl)
                                || lower.contains("index_type") || lower.contains("indextype"))) {
                            indexType = val;
                        } else if (metricType == null && ("度量类型".equals(lbl) || "距离度量".equals(lbl)
                                || lower.contains("metric"))) {
                            metricType = val;
                        } else if (partitionCount == null && ("分区数".equals(lbl) || lower.contains("partition_count"))) {
                            partitionCount = McpTopicAndConsumerInspectActions.parseFirstInteger(val);
                        } else if ("分区列表".equals(lbl) || "分区".equals(lbl)) {
                            McpTopicAndConsumerInspectActions.parseCommaTokens(val, partitions);
                        } else if (shardsNum == null && ("分片数".equals(lbl) || lower.contains("shard"))) {
                            shardsNum = McpTopicAndConsumerInspectActions.parseFirstInteger(val);
                        } else if (consistencyLevel == null && ("一致性级别".equals(lbl) || lower.contains("consistency"))) {
                            consistencyLevel = val;
                        }
                    }
                }
                String secKey = section.getKey() == null ? "" : section.getKey().toLowerCase(Locale.ROOT);
                List<String> cols = section.getColumns();
                if (section.getRows() != null && !section.getRows().isEmpty()) {
                    if ("schema".equals(secKey) || "fields".equals(secKey)) {
                        for (List<String> row : section.getRows()) {
                            if (row == null || row.isEmpty()) {
                                continue;
                            }
                            Map<String, Object> field = new LinkedHashMap<String, Object>();
                            field.put("name", row.get(0));
                            for (int i = 0; i < row.size(); i++) {
                                String col = cols != null && i < cols.size() ? cols.get(i) : "";
                                String cell = trimToNullText(row.get(i));
                                if (cell == null) {
                                    continue;
                                }
                                String lc = col.toLowerCase(Locale.ROOT);
                                if (col.contains("类型") || lc.contains("type")) {
                                    field.put("dataType", cell);
                                } else if (col.contains("维度") || lc.contains("dim")) {
                                    Integer dim = McpTopicAndConsumerInspectActions.parseFirstInteger(cell);
                                    if (dim != null) {
                                        field.put("dimension", dim);
                                        if (vectorDimension == null) {
                                            vectorDimension = dim;
                                        }
                                    }
                                } else if (col.contains("主键") || lc.contains("primary")) {
                                    field.put("primaryKey", Boolean.valueOf(
                                            "true".equalsIgnoreCase(cell) || "是".equals(cell) || "PK".equalsIgnoreCase(cell)));
                                } else if (col.contains("描述") || lc.contains("desc")) {
                                    field.put("description", cell);
                                }
                            }
                            schemaFields.add(field);
                        }
                    } else if ("indexes".equals(secKey) || "index".equals(secKey)) {
                        for (List<String> row : section.getRows()) {
                            if (row == null || row.isEmpty()) {
                                continue;
                            }
                            Map<String, Object> idx = new LinkedHashMap<String, Object>();
                            for (int i = 0; i < row.size(); i++) {
                                String col = cols != null && i < cols.size() ? cols.get(i) : "";
                                String cell = trimToNullText(row.get(i));
                                if (cell == null) {
                                    continue;
                                }
                                String lc = col.toLowerCase(Locale.ROOT);
                                if (col.contains("索引名") || lc.equals("name")) {
                                    idx.put("indexName", cell);
                                } else if (col.contains("字段") || lc.contains("field")) {
                                    idx.put("fieldName", cell);
                                } else if (col.contains("索引类型") || lc.contains("index_type") || lc.contains("indextype")) {
                                    idx.put("indexType", cell);
                                    if (indexType == null) {
                                        indexType = cell;
                                    }
                                } else if (col.contains("度量") || lc.contains("metric")) {
                                    idx.put("metricType", cell);
                                    if (metricType == null) {
                                        metricType = cell;
                                    }
                                } else if (col.contains("参数") || lc.contains("param")) {
                                    idx.put("params", cell);
                                }
                            }
                            if (!idx.isEmpty()) {
                                indexes.add(idx);
                            }
                        }
                    } else if ("partitions".equals(secKey)) {
                        for (List<String> row : section.getRows()) {
                            if (row != null && !row.isEmpty() && trimToNullText(row.get(0)) != null) {
                                partitions.add(row.get(0).trim());
                            }
                        }
                    }
                }
            }
        }

        // 目录 safeAttributes 兜底
        if (detail != null && detail.getLocations() != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO loc : detail.getLocations()) {
                if (loc == null || loc.getSafeAttributes() == null) {
                    continue;
                }
                if (envFilter != null && (loc.getEnvironment() == null
                        || !envFilter.equalsIgnoreCase(loc.getEnvironment().trim()))) {
                    continue;
                }
                Map<String, String> attrs = loc.getSafeAttributes();
                if (loadState == null) {
                    loadState = McpTopicAndConsumerInspectActions.firstNonBlankString(attrs.get("loadState"), attrs.get("status"));
                }
                if (entityCount == null) {
                    entityCount = McpTopicAndConsumerInspectActions.parseCountLong(McpTopicAndConsumerInspectActions.firstNonBlankString(attrs.get("entityCount"), attrs.get("rowCount")));
                }
                if (vectorDimension == null) {
                    vectorDimension = McpTopicAndConsumerInspectActions.parseFirstInteger(McpTopicAndConsumerInspectActions.firstNonBlankString(attrs.get("vectorDimension"), attrs.get("dimension")));
                }
                if (metricType == null) {
                    metricType = McpTopicAndConsumerInspectActions.firstNonBlankString(attrs.get("metricType"), attrs.get("metric_type"));
                }
                if (indexType == null) {
                    indexType = McpTopicAndConsumerInspectActions.firstNonBlankString(attrs.get("indexType"), attrs.get("index_type"));
                }
                if (partitions.isEmpty() && attrs.get("partitions") != null) {
                    McpTopicAndConsumerInspectActions.parseCommaTokens(attrs.get("partitions"), partitions);
                }
            }
        }
        if (partitionCount == null && !partitions.isEmpty()) {
            partitionCount = Integer.valueOf(partitions.size());
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("resourceKey", finalKey);
        out.put("kind", "MILVUS_COLLECTION");
        out.put("collectionName", collectionName);
        out.put("productType", productType);
        out.put("environment", resolvedEnv);
        out.put("loadState", loadState);
        out.put("entityCount", entityCount);
        out.put("vectorDimension", vectorDimension);
        out.put("metricType", metricType);
        out.put("indexType", indexType);
        out.put("schemaFields", schemaFields);
        if (!indexes.isEmpty()) {
            out.put("indexes", indexes);
        }
        out.put("partitionCount", partitionCount);
        out.put("partitions", new ArrayList<String>(partitions));
        if (shardsNum != null) {
            out.put("shardsNum", shardsNum);
        }
        if (consistencyLevel != null) {
            out.put("consistencyLevel", consistencyLevel);
        }
        out.put("hosting", McpTopicAndConsumerInspectActions.safeHostingSummary(detail, envFilter));
        out.put("connections", topicActions.safeRelatedConnections(principal, detail, "index-inspect"));
        out.put("panelSource", panel == null ? null : panel.getPanelKind());
        if (!notes.isEmpty()) {
            out.put("notes", notes);
        }
        return out;
    }

    /**
     * 5) 一站式连接逆向影响面分析（infra_connections.connection-impact）：
     * 按类型/环境聚合托管资源、返回定义 Nacos 配置坐标，并在严格 1,500ms 预算内脱敏反查引用该连接的
     * 业务 Nacos DataId（绝不越权、绝不泄露隐藏端点或明文密码）。
     */

    private static Map<String, Object> tableDiffSideSummary(
            io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO meta,
            String requestedEnv, String requestedVariant) {
        Map<String, Object> side = new LinkedHashMap<String, Object>();
        side.put("environment", McpTopicAndConsumerInspectActions.firstNonBlankString(meta.getEnvironment(), requestedEnv));
        if (requestedVariant != null) {
            side.put("structureVariantId", requestedVariant);
        }
        side.put("instanceName", meta.getInstanceName());
        side.put("parentPath", meta.getParentPath());
        side.put("tableComment", meta.getTableComment());
        side.put("columnCount", Integer.valueOf(meta.getColumns() == null ? 0 : meta.getColumns().size()));
        side.put("indexCount", Integer.valueOf(meta.getIndexes() == null ? 0 : meta.getIndexes().size()));
        side.put("estimatedRows", meta.getEstimatedRows());
        side.put("dataBytes", meta.getDataBytes());
        side.put("indexBytes", meta.getIndexBytes());
        side.put("totalBytes", meta.getTotalBytes());
        return side;
    }

    private static Map<String, Object> diffTableColumns(
            List<io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> leftCols,
            List<io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> rightCols) {
        Map<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> leftByKey =
                new LinkedHashMap<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO>();
        if (leftCols != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO c : leftCols) {
                if (c != null && c.getName() != null) {
                    leftByKey.put(c.getName().toLowerCase(Locale.ROOT), c);
                }
            }
        }
        Map<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> rightByKey =
                new LinkedHashMap<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO>();
        if (rightCols != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO c : rightCols) {
                if (c != null && c.getName() != null) {
                    rightByKey.put(c.getName().toLowerCase(Locale.ROOT), c);
                }
            }
        }
        List<Map<String, Object>> added = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> removed = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> changed = new ArrayList<Map<String, Object>>();

        for (Map.Entry<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> entry : rightByKey.entrySet()) {
            if (!leftByKey.containsKey(entry.getKey())) {
                added.add(columnSummary(entry.getValue()));
            }
        }
        for (Map.Entry<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> entry : leftByKey.entrySet()) {
            io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO l = entry.getValue();
            io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO r = rightByKey.get(entry.getKey());
            if (r == null) {
                removed.add(columnSummary(l));
                continue;
            }
            List<Map<String, Object>> fieldChanges = new ArrayList<Map<String, Object>>();
            compareAttr(fieldChanges, "type", l.getType(), r.getType());
            compareAttr(fieldChanges, "length", l.getLength(), r.getLength());
            compareAttr(fieldChanges, "precision", l.getPrecision(), r.getPrecision());
            compareAttr(fieldChanges, "scale", l.getScale(), r.getScale());
            compareAttr(fieldChanges, "nullable", Boolean.valueOf(l.isNullable()), Boolean.valueOf(r.isNullable()));
            compareAttr(fieldChanges, "defaultValue", l.getDefaultValue(), r.getDefaultValue());
            compareAttr(fieldChanges, "primaryKeyPosition", l.getPrimaryKeyPosition(), r.getPrimaryKeyPosition());
            compareAttr(fieldChanges, "autoIncrement", Boolean.valueOf(l.isAutoIncrement()), Boolean.valueOf(r.isAutoIncrement()));
            compareAttr(fieldChanges, "generated", Boolean.valueOf(l.isGenerated()), Boolean.valueOf(r.isGenerated()));
            compareAttr(fieldChanges, "comment", l.getComment(), r.getComment());
            if (!fieldChanges.isEmpty()) {
                Map<String, Object> diff = new LinkedHashMap<String, Object>();
                diff.put("name", l.getName());
                diff.put("changes", fieldChanges);
                diff.put("left", columnSummary(l));
                diff.put("right", columnSummary(r));
                changed.add(diff);
            }
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("identical", Boolean.valueOf(added.isEmpty() && removed.isEmpty() && changed.isEmpty()));
        out.put("added", added);
        out.put("removed", removed);
        out.put("changed", changed);
        return out;
    }

    private static Map<String, Object> columnSummary(io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO c) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("name", c.getName());
        m.put("type", c.getType());
        if (c.getLength() != null) {
            m.put("length", c.getLength());
        }
        if (c.getPrecision() != null) {
            m.put("precision", c.getPrecision());
        }
        if (c.getScale() != null) {
            m.put("scale", c.getScale());
        }
        m.put("nullable", Boolean.valueOf(c.isNullable()));
        if (c.getDefaultValue() != null) {
            m.put("defaultValue", c.getDefaultValue());
        }
        if (c.getPrimaryKeyPosition() != null) {
            m.put("primaryKeyPosition", c.getPrimaryKeyPosition());
        }
        if (c.isAutoIncrement()) {
            m.put("autoIncrement", Boolean.TRUE);
        }
        if (c.getComment() != null) {
            m.put("comment", c.getComment());
        }
        return m;
    }

    private static Map<String, Object> diffTableIndexes(
            List<io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> leftIdxs,
            List<io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> rightIdxs) {
        Map<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> leftByKey =
                new LinkedHashMap<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO>();
        if (leftIdxs != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO idx : leftIdxs) {
                if (idx != null && idx.getName() != null) {
                    leftByKey.put(idx.getName().toLowerCase(Locale.ROOT), idx);
                }
            }
        }
        Map<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> rightByKey =
                new LinkedHashMap<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO>();
        if (rightIdxs != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO idx : rightIdxs) {
                if (idx != null && idx.getName() != null) {
                    rightByKey.put(idx.getName().toLowerCase(Locale.ROOT), idx);
                }
            }
        }
        List<Map<String, Object>> added = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> removed = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> changed = new ArrayList<Map<String, Object>>();

        for (Map.Entry<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> entry : rightByKey.entrySet()) {
            if (!leftByKey.containsKey(entry.getKey())) {
                added.add(indexSummary(entry.getValue()));
            }
        }
        for (Map.Entry<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> entry : leftByKey.entrySet()) {
            io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO l = entry.getValue();
            io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO r = rightByKey.get(entry.getKey());
            if (r == null) {
                removed.add(indexSummary(l));
                continue;
            }
            List<Map<String, Object>> fieldChanges = new ArrayList<Map<String, Object>>();
            compareAttr(fieldChanges, "primary", Boolean.valueOf(l.isPrimary()), Boolean.valueOf(r.isPrimary()));
            compareAttr(fieldChanges, "unique", Boolean.valueOf(l.isUnique()), Boolean.valueOf(r.isUnique()));
            compareAttr(fieldChanges, "columns", l.getColumns(), r.getColumns());
            compareAttr(fieldChanges, "prefixLengths", l.getPrefixLengths(), r.getPrefixLengths());
            if (!fieldChanges.isEmpty()) {
                Map<String, Object> diff = new LinkedHashMap<String, Object>();
                diff.put("name", l.getName());
                diff.put("changes", fieldChanges);
                diff.put("left", indexSummary(l));
                diff.put("right", indexSummary(r));
                changed.add(diff);
            }
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("identical", Boolean.valueOf(added.isEmpty() && removed.isEmpty() && changed.isEmpty()));
        out.put("added", added);
        out.put("removed", removed);
        out.put("changed", changed);
        return out;
    }

    private static Map<String, Object> indexSummary(io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO idx) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("name", idx.getName());
        m.put("primary", Boolean.valueOf(idx.isPrimary()));
        m.put("unique", Boolean.valueOf(idx.isUnique()));
        m.put("columns", idx.getColumns());
        if (idx.getPrefixLengths() != null && !idx.getPrefixLengths().isEmpty()) {
            m.put("prefixLengths", idx.getPrefixLengths());
        }
        return m;
    }

    private static void compareAttr(List<Map<String, Object>> changes, String field, Object left, Object right) {
        boolean eq;
        if (left == null && right == null) {
            eq = true;
        } else if (left instanceof String && right instanceof String) {
            eq = ((String) left).equalsIgnoreCase((String) right);
        } else {
            eq = left != null && left.equals(right);
        }
        if (!eq) {
            Map<String, Object> c = new LinkedHashMap<String, Object>();
            c.put("field", field);
            c.put("left", left);
            c.put("right", right);
            changes.add(c);
        }
    }

    private static Map<String, Object> diffRowCount(
            io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO left,
            io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO right) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        Long l = left.getEstimatedRows();
        Long r = right.getEstimatedRows();
        out.put("leftEstimatedRows", l);
        out.put("rightEstimatedRows", r);
        out.put("delta", (l != null && r != null) ? Long.valueOf(r.longValue() - l.longValue()) : null);
        return out;
    }

    private static Map<String, Object> diffStorageBytes(
            io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO left,
            io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO right) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("leftDataBytes", left.getDataBytes());
        out.put("rightDataBytes", right.getDataBytes());
        out.put("dataBytesDelta", diffLong(left.getDataBytes(), right.getDataBytes()));
        out.put("leftIndexBytes", left.getIndexBytes());
        out.put("rightIndexBytes", right.getIndexBytes());
        out.put("indexBytesDelta", diffLong(left.getIndexBytes(), right.getIndexBytes()));
        out.put("leftTotalBytes", left.getTotalBytes());
        out.put("rightTotalBytes", right.getTotalBytes());
        out.put("totalBytesDelta", diffLong(left.getTotalBytes(), right.getTotalBytes()));
        return out;
    }

    private static Long diffLong(Long left, Long right) {
        return (left != null && right != null) ? Long.valueOf(right.longValue() - left.longValue()) : null;
    }

    /** 有界 DDL 逐行 Diff（支持 LCS 精准比对，大 DDL 自动降级线性比对，严格限制行数与字符数）。 */
    private static Map<String, Object> diffTableDdl(String leftDdl, String rightDdl) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        if (leftDdl == null && rightDdl == null) {
            out.put("available", Boolean.FALSE);
            out.put("identical", Boolean.TRUE);
            out.put("addedLineCount", Integer.valueOf(0));
            out.put("removedLineCount", Integer.valueOf(0));
            out.put("truncated", Boolean.FALSE);
            return out;
        }
        String normLeft = leftDdl == null ? "" : leftDdl.replace("\r\n", "\n").trim();
        String normRight = rightDdl == null ? "" : rightDdl.replace("\r\n", "\n").trim();
        out.put("available", Boolean.TRUE);
        if (normLeft.equals(normRight)) {
            out.put("identical", Boolean.TRUE);
            out.put("addedLineCount", Integer.valueOf(0));
            out.put("removedLineCount", Integer.valueOf(0));
            out.put("truncated", Boolean.FALSE);
            out.put("unified", "");
            return out;
        }

        String[] a = normLeft.isEmpty() ? new String[0] : normLeft.split("\n", -1);
        String[] b = normRight.isEmpty() ? new String[0] : normRight.split("\n", -1);
        List<String> diffLines = new ArrayList<String>();
        int addedCount = 0;
        int removedCount = 0;

        if (a.length <= MAX_DDL_LCS_SIDE_LINES && b.length <= MAX_DDL_LCS_SIDE_LINES) {
            int n = a.length;
            int m = b.length;
            int[][] dp = new int[n + 1][m + 1];
            for (int i = n - 1; i >= 0; i--) {
                for (int j = m - 1; j >= 0; j--) {
                    if (a[i].equals(b[j])) {
                        dp[i][j] = dp[i + 1][j + 1] + 1;
                    } else {
                        dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
                    }
                }
            }
            int i = 0;
            int j = 0;
            while (i < n || j < m) {
                if (i < n && j < m && a[i].equals(b[j])) {
                    i++;
                    j++;
                } else if (j < m && (i == n || dp[i][j + 1] >= dp[i + 1][j])) {
                    diffLines.add("+ " + b[j]);
                    addedCount++;
                    j++;
                } else {
                    diffLines.add("- " + a[i]);
                    removedCount++;
                    i++;
                }
            }
        } else {
            int maxLen = Math.max(a.length, b.length);
            for (int i = 0; i < maxLen; i++) {
                String la = i < a.length ? a[i] : null;
                String lb = i < b.length ? b[i] : null;
                if (la != null && la.equals(lb)) {
                    continue;
                }
                if (la != null) {
                    diffLines.add("- " + la);
                    removedCount++;
                }
                if (lb != null) {
                    diffLines.add("+ " + lb);
                    addedCount++;
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        boolean truncated = false;
        int emitted = 0;
        for (String line : diffLines) {
            if (emitted >= MAX_DDL_DIFF_LINES || sb.length() + line.length() + 1 > MAX_DDL_DIFF_CHARS) {
                truncated = true;
                break;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
            emitted++;
        }

        out.put("identical", Boolean.FALSE);
        out.put("addedLineCount", Integer.valueOf(addedCount));
        out.put("removedLineCount", Integer.valueOf(removedCount));
        out.put("truncated", Boolean.valueOf(truncated));
        out.put("unified", sb.toString());
        return out;
    }

    private static Map<String, Object> extractFlatPanelSummary(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel) {
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        if (panel == null || panel.getSections() == null) {
            return summary;
        }
        for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section : panel.getSections()) {
            if (section == null || section.getEntries() == null) {
                continue;
            }
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Entry entry : section.getEntries()) {
                if (entry == null || trimToNullText(entry.getLabel()) == null) {
                    continue;
                }
                String k = entry.getLabel().trim();
                if (!summary.containsKey(k)) {
                    summary.put(k, entry.getValue());
                }
            }
        }
        return summary;
    }

    private static void collectEsMappingFields(
            String prefix, com.fasterxml.jackson.databind.JsonNode propsNode, int depth,
            List<Map<String, Object>> out, int[] totalSeen) {
        if (propsNode == null || !propsNode.isObject() || depth > 3) {
            return;
        }
        java.util.Iterator<Map.Entry<String, com.fasterxml.jackson.databind.JsonNode>> it = propsNode.fields();
        while (it.hasNext()) {
            Map.Entry<String, com.fasterxml.jackson.databind.JsonNode> e = it.next();
            String fieldName = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            com.fasterxml.jackson.databind.JsonNode def = e.getValue();
            if (def == null || !def.isObject()) {
                continue;
            }
            totalSeen[0]++;
            if (out.size() < MAX_MAPPING_FIELDS) {
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("field", fieldName);
                String type = def.has("type") && def.get("type").isValueNode()
                        ? def.get("type").asText()
                        : (def.has("properties") ? "object" : null);
                item.put("type", type);
                if (def.has("analyzer") && def.get("analyzer").isValueNode()) {
                    item.put("analyzer", def.get("analyzer").asText());
                }
                if (def.has("fields") && def.get("fields").isObject()) {
                    item.put("multiFieldsCount", Integer.valueOf(def.get("fields").size()));
                }
                out.add(item);
            }
            if (def.has("properties") && def.get("properties").isObject()) {
                collectEsMappingFields(fieldName, def.get("properties"), depth + 1, out, totalSeen);
            }
        }
    }

    private static Long parseHumanBytes(String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        String cleaned = text.trim().replace(",", "");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("([0-9]+(?:\\.[0-9]+)?)\\s*(tb|tib|gb|gib|mb|mib|kb|kib|b)?",
                        java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(cleaned);
        if (!m.find()) {
            return null;
        }
        try {
            double num = Double.parseDouble(m.group(1));
            String unit = m.group(2) == null ? "b" : m.group(2).toLowerCase(Locale.ROOT);
            double mult = 1.0;
            if (unit.startsWith("k")) {
                mult = 1024.0;
            } else if (unit.startsWith("m")) {
                mult = 1024.0 * 1024.0;
            } else if (unit.startsWith("g")) {
                mult = 1024.0 * 1024.0 * 1024.0;
            } else if (unit.startsWith("t")) {
                mult = 1024.0 * 1024.0 * 1024.0 * 1024.0;
            }
            return Long.valueOf(Math.round(num * mult));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static void incrementCounter(Map<String, Integer> map, String key) {
        Integer cur = map.get(key);
        map.put(key, Integer.valueOf(cur == null ? 1 : cur.intValue() + 1));
    }

    /**
     * connection-impact 专用：严格 1,500ms 预算内的业务 Nacos DataId 逆向引用扫描。
     * 安全硬约束：
     *  1) 仅从 redactedConn（已经过 McpCredentialPolicy 裁剪）提取端点 host 搜索词，meta 档绝不泄漏隐藏端点；
     *  2) 仅扫描调用方允许访问的命名空间；
     *  3) 疑似密钥行只回坐标 + redacted=true + snippet=null；普通行仍经 ConfigSecretMasker 按调用方口径打码。
     */
}
