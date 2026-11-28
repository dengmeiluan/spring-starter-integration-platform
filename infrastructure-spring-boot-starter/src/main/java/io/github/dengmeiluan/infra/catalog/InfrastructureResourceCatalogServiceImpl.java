package io.github.dengmeiluan.infra.catalog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureDataSourceConfig;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalogKeyProjection;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class InfrastructureResourceCatalogServiceImpl
        implements InfrastructureResourceCatalogService {

    private static final int MISSING_SUCCESS_THRESHOLD = 2;
    private static final int MAX_KEY_LENGTH = 256;
    /** 1.0.17：catalog upsert 分批大小（PG 大报文断连实测教训；200 行×27 列量级安全）。 */
    private static final int UPSERT_BATCH_SIZE = 200;
    private static final Pattern LOCATOR_CONNECTION_ID =
            Pattern.compile("^infra-[0-9a-f]{64}$");
    private static final Pattern LOCATOR_SOURCE_KEY = Pattern.compile("^[0-9a-f]{64}$");
    private static final Set<String> LOCATOR_CONFIG_FORMATS =
            Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
                    "properties", "json", "yaml", "yml")));
    private static final Set<String> LOCATOR_CATEGORIES =
            Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
                    "DATABASE", "CACHE", "SEARCH", "MESSAGE_QUEUE",
                    "VECTOR_DATABASE", "UNKNOWN")));

    private final InfrastructureResourceCatalogMapper catalogMapper;
    private final InfrastructureResourceScanStateMapper scanStateMapper;
    private final InfrastructureResourceIdentityValidator identityValidator;
    private final SafeResourceAttributeValidator safeAttributeValidator;
    private final InfrastructureResourceKeyFactory keyFactory;
    private final ObjectMapper objectMapper;
    private final InfrastructureCatalogRuntime runtime;
    /** V4 汇总表双写；null（旧 7 参构造）= 跳过双写，行为与历史一致。 */
    private final InfrastructureLogicalGroupMaintenanceService logicalGroupMaintenance;
    /** T14 退避封顶秒数（默认 3600；properties 可空——旧构造兜底）。 */
    private final int scanBackoffMaxSeconds;
    /** 跨源收养批量阈值（默认 5000，2.0.178）：超过则跳过收养，避免大库拖垮整库。 */
    private final int adoptionMaxBatch;
    /** 跨源收养（2026-09-23）：孤行表名形态判定的纯内存实例。 */
    private final LogicalTableNameClassifier tableClassifier =
            new LogicalTableNameClassifier();

    /**
     * Spring wiring uses the existing application ObjectMapper and the closed validators/factory.
     */
    /**
     * 1.0.17：InfrastructureLogicalGroupMaintenanceService 默认不装配（内存检索退役，开关默认关）——
     * ObjectProvider 可空注入，缺席时跳过双写（与旧 7 参构造语义一致）。
     */
    @Autowired
    public InfrastructureResourceCatalogServiceImpl(
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureResourceScanStateMapper scanStateMapper,
            ObjectMapper objectMapper,
            InfrastructureCatalogRuntime runtime,
            org.springframework.beans.factory.ObjectProvider<InfrastructureLogicalGroupMaintenanceService> logicalGroupMaintenance,
            io.github.dengmeiluan.infra.config.InfrastructureModuleProperties properties) {
        this(catalogMapper, scanStateMapper,
                new InfrastructureResourceIdentityValidator(),
                new SafeResourceAttributeValidator(),
                new InfrastructureResourceKeyFactory(), objectMapper, runtime,
                logicalGroupMaintenance.getIfAvailable(), properties);
    }

    public InfrastructureResourceCatalogServiceImpl(
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureResourceScanStateMapper scanStateMapper,
            InfrastructureResourceIdentityValidator identityValidator,
            SafeResourceAttributeValidator safeAttributeValidator,
            InfrastructureResourceKeyFactory keyFactory,
            ObjectMapper objectMapper,
            InfrastructureCatalogRuntime runtime) {
        this(catalogMapper, scanStateMapper, identityValidator, safeAttributeValidator,
                keyFactory, objectMapper, runtime, null, null);
    }

    public InfrastructureResourceCatalogServiceImpl(
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureResourceScanStateMapper scanStateMapper,
            InfrastructureResourceIdentityValidator identityValidator,
            SafeResourceAttributeValidator safeAttributeValidator,
            InfrastructureResourceKeyFactory keyFactory,
            ObjectMapper objectMapper,
            InfrastructureCatalogRuntime runtime,
            InfrastructureLogicalGroupMaintenanceService logicalGroupMaintenance) {
        this(catalogMapper, scanStateMapper, identityValidator, safeAttributeValidator,
                keyFactory, objectMapper, runtime, logicalGroupMaintenance, null);
    }

    public InfrastructureResourceCatalogServiceImpl(
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureResourceScanStateMapper scanStateMapper,
            InfrastructureResourceIdentityValidator identityValidator,
            SafeResourceAttributeValidator safeAttributeValidator,
            InfrastructureResourceKeyFactory keyFactory,
            ObjectMapper objectMapper,
            InfrastructureCatalogRuntime runtime,
            InfrastructureLogicalGroupMaintenanceService logicalGroupMaintenance,
            io.github.dengmeiluan.infra.config.InfrastructureModuleProperties properties) {
        this.catalogMapper = require(catalogMapper);
        this.scanStateMapper = require(scanStateMapper);
        this.identityValidator = require(identityValidator);
        this.safeAttributeValidator = require(safeAttributeValidator);
        this.keyFactory = require(keyFactory);
        this.objectMapper = require(objectMapper);
        this.runtime = require(runtime);
        this.logicalGroupMaintenance = logicalGroupMaintenance;
        this.scanBackoffMaxSeconds = properties != null
                && properties.getResourceCatalog() != null
                ? properties.getResourceCatalog().getScanBackoffMaxSeconds() : 3_600;
        this.adoptionMaxBatch = properties != null
                && properties.getResourceCatalog() != null
                ? Math.max(0, properties.getResourceCatalog().getAdoptionMaxBatch()) : 5_000;
    }

    @Override
    // 2.0.0 修正：事务显式指定 infrastructureTransactionManager（历史注解静默落宿主
    // @Primary 的 MySQL 管理器，PG mapper 实际 autocommit，catalog/registry/逻辑组/
    // 投影四写非原子——详见 InfraSearchDocMaintainer.rebuildProjection javadoc 事故记录）。
    @Transactional(transactionManager = InfrastructureDataSourceConfig.TRANSACTION_MANAGER_BEAN)
    public void reconcile(InfrastructureSource source, InfrastructureScanBatch batch) {
        try {
            reconcileInternal(source, batch);
        } catch (RuntimeException rejected) {
            // 临时诊断（2026-11-29）：OSS reconcile 只回 INVALID_REQUEST，逐点埋点未命中，
            // 这里一次性把完整栈前 6 帧打出来，定位后移除。
            if (source != null && source.getProductType() == InfrastructureProductType.OSS) {
                StringBuilder frames = new StringBuilder();
                StackTraceElement[] stack = rejected.getStackTrace();
                for (int i = 0; i < Math.min(6, stack.length); i++) {
                    frames.append(" | ").append(stack[i]);
                }
                org.slf4j.LoggerFactory.getLogger(InfrastructureResourceCatalogServiceImpl.class)
                        .warn("[OSS-RECONCILE-FAIL] msg={} stack={}",
                                rejected.getMessage(), frames);
            }
            throw rejected;
        }
    }

    private void reconcileInternal(InfrastructureSource source, InfrastructureScanBatch batch) {
        LocalDateTime attemptedAt = validateBatchInputs(source, batch);
        if (batch.getStatus() == InfrastructureScanStatus.FAILED) {
            persistState(source, batch, attemptedAt);
            return;
        }

        // Build every row before the first write so one unsafe resource rejects the whole batch.
        List<InfrastructureResourceCatalog> incoming = toEntities(
                source, batch.getResources(), attemptedAt);
        // 2026-09-23 跨源收养：紧随 toEntities（校验边界之后）且先于首写——失败=零写交互
        // 契约不变；FAILED 批在方法开头已 return，不会走到。
        // 2026-11-26（2.0.178）：statement_timeout 豁免提前到收养之前（校验已完成，拒批路径
        // 仍零写交互）；大库（>adoption-max-batch，默认 5000）跳过收养——4 万表库一轮按族
        // 数百次百万行 COUNT 会 timeout、整批 reconcile 失败，收养只是兜底校正。
        if (!incoming.isEmpty()) {
            catalogMapper.setReconcileStatementTimeout(300_000);
        }
        if (incoming.size() <= adoptionMaxBatch) {
            confirmCrossSourceFamilies(source, incoming);
        } else {
            org.slf4j.LoggerFactory.getLogger(InfrastructureResourceCatalogServiceImpl.class)
                    .info("[CROSS-SOURCE-ADOPT] skipped sourceKey={} resources={} threshold={}",
                            source.getSourceKey(), incoming.size(), adoptionMaxBatch);
        }
        if (!incoming.isEmpty()) {
            // 1.0.17：分批落库——单源大批次 multi-row INSERT 在 PG 侧报文过大被掐
            // （An I/O error occurred while sending to the backend 实测）；同事务分批语义不变
            for (int from = 0; from < incoming.size(); from += UPSERT_BATCH_SIZE) {
                catalogMapper.upsertBatch(incoming.subList(
                        from, Math.min(from + UPSERT_BATCH_SIZE, incoming.size())));
            }
            // V7 源注册表同步（2.0.0 性能终局）：同事务拍平本批源坐标——检索侧授权
            // source_key 预解析的数据源（坐标超集语义，见 V7__source_registry.sql）。
            // (source_key, resource_type) 去重：同一条 multi-row INSERT 的 ON CONFLICT
            // 不能二次命中同一行；脏行（key/type 缺失）跳过——超集语义允许漏写。
            catalogMapper.upsertSourceRegistry(distinctSourceRegistryRows(incoming));
        }
        if (batch.getStatus() == InfrastructureScanStatus.PARTIAL) {
            // V4 双写（PARTIAL）：只刷 incoming 涉及的 identity——不做 missing 标记，存量组不动
            refreshLogicalGroups(incoming, Collections.emptyList());
            persistState(source, batch, attemptedAt);
            return;
        }

        Set<String> seen = new LinkedHashSet<>();
        for (InfrastructureResourceCatalog row : incoming) {
            seen.add(row.getResourceKey());
        }
        // T13 内存预算：存量比对只取关键列投影（不再把 safe_attributes JSON 全量读进堆）
        List<InfrastructureResourceCatalogKeyProjection> activeKeys =
                catalogMapper.selectActiveKeysBySourceKey(
                        runtime.origin(), source.getSourceKey());
        if (activeKeys == null) {
            throw internalError();
        }
        Set<String> missingSet = new LinkedHashSet<>();
        for (InfrastructureResourceCatalogKeyProjection row : activeKeys) {
            if (row == null || !isSafeKey(row.getResourceKey())) {
                throw internalError();
            }
            if (!seen.contains(row.getResourceKey())) {
                missingSet.add(row.getResourceKey());
            }
        }

        if (!seen.isEmpty()) {
            resetMissingBatched(new ArrayList<>(seen), attemptedAt);
        }
        if (!missingSet.isEmpty()) {
            List<String> missing = new ArrayList<>(missingSet);
            incrementMissingBatched(missing, attemptedAt);
            markInactiveBatched(missing, attemptedAt);
        }
        // V4 双写（SUCCESS）：incoming + 存量投影（含 missing）涉及的 identity 全刷
        refreshLogicalGroups(incoming, activeKeys);
        persistState(source, batch, attemptedAt);
    }

    /** T14：状态落库统一收口——写入前按退避策略计算 consecutive_failures/next_attempt_after。 */
    private void persistState(InfrastructureSource source, InfrastructureScanBatch batch,
                              LocalDateTime attemptedAt) {
        InfrastructureResourceScanState state = toState(source, batch, attemptedAt);
        applyBackoff(state, batch);
        scanStateMapper.upsert(state);
    }

    /** T14 退避：读旧行失败计数 → 按 ScanBackoffPolicy 计算新值（成功即复位）。 */
    private void applyBackoff(InfrastructureResourceScanState state, InfrastructureScanBatch batch) {
        // 2026-09-18 降噪批：深扫失败前必先放入 INSTANCE 行，「仅 INSTANCE 的 PARTIAL」
        // = 连不上/列不出元数据，不算有产出——否则退避被永久中和，网络长期不通的源
        // 每轮调度重复扫描报错。
        boolean success = batch.getStatus() == InfrastructureScanStatus.SUCCESS
                || (batch.getStatus() == InfrastructureScanStatus.PARTIAL
                && hasSubstantiveResources(batch));
        int current = 0;
        List<InfrastructureResourceScanState> previous = scanStateMapper.selectBySourceKeys(
                runtime.origin(), Collections.singletonList(state.getSourceKey()));
        if (previous != null && !previous.isEmpty() && previous.get(0) != null
                && previous.get(0).getConsecutiveFailures() != null) {
            current = previous.get(0).getConsecutiveFailures();
        }
        ScanBackoffPolicy.Decision decision = ScanBackoffPolicy.next(
                current, success, state.getLastAttemptAt(), scanBackoffMaxSeconds);
        state.setConsecutiveFailures(decision.getConsecutiveFailures());
        state.setNextAttemptAfter(decision.getNextAttemptAfter());
    }

    /** PARTIAL 是否带实质产出（INSTANCE 行以外任一资源即算）。 */
    private static boolean hasSubstantiveResources(InfrastructureScanBatch batch) {
        for (ScannedInfrastructureResource resource : batch.getResources()) {
            if (resource.getResourceType() != InfrastructureResourceType.INSTANCE) {
                return true;
            }
        }
        return false;
    }

    /** T13：巨型 IN 更新分批（3.6 万 key 的单条 UPDATE 既压 DB 解析也拉长事务）。 */
    private static final int MISSING_UPDATE_BATCH = 1_000;

    private void resetMissingBatched(List<String> keys, LocalDateTime attemptedAt) {
        for (int from = 0; from < keys.size(); from += MISSING_UPDATE_BATCH) {
            catalogMapper.resetMissing(runtime.origin(),
                    keys.subList(from, Math.min(from + MISSING_UPDATE_BATCH, keys.size())), attemptedAt);
        }
    }

    private void incrementMissingBatched(List<String> keys, LocalDateTime attemptedAt) {
        for (int from = 0; from < keys.size(); from += MISSING_UPDATE_BATCH) {
            catalogMapper.incrementMissing(runtime.origin(),
                    keys.subList(from, Math.min(from + MISSING_UPDATE_BATCH, keys.size())), attemptedAt);
        }
    }

    private void markInactiveBatched(List<String> keys, LocalDateTime attemptedAt) {
        for (int from = 0; from < keys.size(); from += MISSING_UPDATE_BATCH) {
            catalogMapper.markInactive(runtime.origin(),
                    keys.subList(from, Math.min(from + MISSING_UPDATE_BATCH, keys.size())),
                    MISSING_SUCCESS_THRESHOLD, attemptedAt);
        }
    }

    /**
     * V4 reconcile 双写：汇总表按涉及 identity 增量重算（同事务）。
     * 未装配（旧 7 参构造）时跳过，行为与历史一致。
     */
    private void refreshLogicalGroups(List<InfrastructureResourceCatalog> incoming,
                                      List<InfrastructureResourceCatalogKeyProjection> activeKeys) {
        if (logicalGroupMaintenance == null) {
            return;
        }
        Set<String> touched = new LinkedHashSet<>();
        for (InfrastructureResourceCatalog row : incoming) {
            touched.add(InfrastructureLogicalGroupMaintenanceService.logicalIdentityOf(row));
        }
        for (InfrastructureResourceCatalogKeyProjection row : activeKeys) {
            touched.add(row.getLogicalIdentity());
        }
        logicalGroupMaintenance.refreshIdentities(runtime.origin(), touched);
    }

    @Override
    // 同 reconcile：starter 侧 PG 事务显式落 infrastructureTransactionManager。
    @Transactional(transactionManager = InfrastructureDataSourceConfig.TRANSACTION_MANAGER_BEAN)
    public void recordVerification(InfrastructureVerificationResult result) {
        if (result == null || result.getStatus() == null
                || !isSafeKey(result.getSourceKey())
                || !isSafeKey(result.getResourceKey())) {
            throw invalidRequest();
        }
        LocalDateTime attemptedAt = utc(result.getAttemptedAt());
        validateDuration(result.getDurationMillis());
        switch (result.getStatus()) {
            case FOUND:
                if (result.getErrorCode() != null) {
                    throw invalidRequest();
                }
                requireVerificationOwnership(result);
                catalogMapper.touchVerified(
                        runtime.origin(),
                        Collections.singletonList(result.getResourceKey()), attemptedAt);
                return;
            case NOT_FOUND:
                if (result.getErrorCode() != InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND) {
                    throw invalidRequest();
                }
                requireVerificationOwnership(result);
                catalogMapper.markOneInactive(
                        runtime.origin(), result.getResourceKey(), attemptedAt);
                return;
            case PARTIAL:
            case FAILED:
                if (result.getErrorCode() == null) {
                    throw invalidRequest();
                }
                return;
            default:
                throw invalidRequest();
        }
    }

    private LocalDateTime validateBatchInputs(
            InfrastructureSource source, InfrastructureScanBatch batch) {
        if (source == null || batch == null || batch.getStatus() == null
                || batch.getAttemptedAt() == null || batch.getResources() == null) {
            throw invalidRequest();
        }
        try {
            identityValidator.validateSource(source);
        } catch (RuntimeException rejected) {
            org.slf4j.LoggerFactory.getLogger(InfrastructureResourceCatalogServiceImpl.class)
                    .warn("[RECONCILE-REJECT] validateSource product={} key={} env={} instance={} msg={}",
                            source.getProductType(), source.getSourceKey(),
                            source.getEnvironment(), source.getInstanceId(),
                            rejected.getMessage());
            throw rejected;
        }
        String recomputed;
        try {
            recomputed = keyFactory.sourceKey(source);
        } catch (RuntimeException rejected) {
            org.slf4j.LoggerFactory.getLogger(InfrastructureResourceCatalogServiceImpl.class)
                    .warn("[RECONCILE-REJECT] sourceKey recompute product={} key={} msg={}",
                            source.getProductType(), source.getSourceKey(), rejected.getMessage());
            throw rejected;
        }
        if (!isSafeKey(source.getSourceKey()) || !source.getSourceKey().equals(recomputed)) {
            org.slf4j.LoggerFactory.getLogger(InfrastructureResourceCatalogServiceImpl.class)
                    .warn("[RECONCILE-REJECT] key mismatch product={} given={} recomputed={}",
                            source.getProductType(), source.getSourceKey(), recomputed);
            throw invalidRequest();
        }
        validateDuration(batch.getDurationMillis());
        if (batch.getStatus() == InfrastructureScanStatus.SUCCESS) {
            if (batch.getErrorCode() != null || batch.getErrorSummary() != null) {
                throw invalidRequest();
            }
        } else if (batch.getStatus() == InfrastructureScanStatus.PARTIAL) {
            if (batch.getErrorCode() == null) {
                throw invalidRequest();
            }
        } else if (batch.getStatus() == InfrastructureScanStatus.FAILED) {
            if (batch.getErrorCode() == null || !batch.getResources().isEmpty()) {
                throw invalidRequest();
            }
        } else {
            throw invalidRequest();
        }
        return utc(batch.getAttemptedAt());
    }

    private void requireVerificationOwnership(InfrastructureVerificationResult result) {
        InfrastructureResourceCatalog persisted =
                catalogMapper.selectByResourceKey(
                        runtime.origin(), result.getResourceKey());
        if (persisted == null
                || !result.getResourceKey().equals(persisted.getResourceKey())
                || !result.getSourceKey().equals(persisted.getSourceKey())) {
            throw invalidRequest();
        }
    }

    /** V7：本批行按 (source_key, resource_type) 去重——registry 的源×类型粒度
     * （同源多资源行只留一行坐标）。脏行（key/type 缺失）跳过：registry 为坐标
     * 超集，漏写不会泄漏越权（检索侧 EXISTS 的 catalog.active 过滤兑底）。 */
    private static List<InfrastructureResourceCatalog> distinctSourceRegistryRows(
            List<InfrastructureResourceCatalog> rows) {
        Map<String, InfrastructureResourceCatalog> distinct = new LinkedHashMap<>();
        for (InfrastructureResourceCatalog row : rows) {
            if (row == null || row.getSourceKey() == null || row.getResourceType() == null) {
                continue;
            }
            distinct.putIfAbsent(row.getSourceKey() + '\n' + row.getResourceType().name(), row);
        }
        return new ArrayList<>(distinct.values());
    }

    private List<InfrastructureResourceCatalog> toEntities(
            InfrastructureSource source,
            List<ScannedInfrastructureResource> resources,
            LocalDateTime attemptedAt) {
        List<InfrastructureResourceCatalog> result = new ArrayList<>(resources.size());
        Set<String> keys = new LinkedHashSet<>();
        for (ScannedInfrastructureResource resource : resources) {
            if (resource == null) {
                throw invalidRequest();
            }
            try {
                identityValidator.validateLogicalMetadata(resource);
            } catch (RuntimeException rejected) {
                org.slf4j.LoggerFactory.getLogger(InfrastructureResourceCatalogServiceImpl.class)
                        .warn("[TO-ENTITIES-REJECT] logical product={} type={} name={} logical={} "
                                        + "shard={} attrs={} msg={}",
                                source.getProductType(), resource.getResourceType(),
                                resource.getResourceName(), resource.getLogicalResourceName(),
                                resource.getShardPattern(), resource.getSafeAttributes(),
                                rejected.getMessage());
                throw rejected;
            }
            Map<String, String> safeAttributes;
            try {
                safeAttributes = safeAttributeValidator.validate(
                        source.getProductType(), resource.getResourceType(),
                        resource.getSafeAttributes());
            } catch (RuntimeException rejected) {
                org.slf4j.LoggerFactory.getLogger(InfrastructureResourceCatalogServiceImpl.class)
                        .warn("[TO-ENTITIES-REJECT] attributes product={} type={} attrs={} msg={}",
                                source.getProductType(), resource.getResourceType(),
                                resource.getSafeAttributes(), rejected.getMessage());
                throw rejected;
            }
            // 2026-09-01 临时诊断（ES:INDEX 六键落库排查）：打出每行 validate 前后的属性键
            if (resource.getResourceType() == InfrastructureResourceType.INDEX) {
                org.slf4j.LoggerFactory.getLogger(InfrastructureResourceCatalogServiceImpl.class)
                        .info("[TO-ENTITIES-DIAG] {} in={} out={} name={}",
                                source.getProductType(), resource.getSafeAttributes().keySet(),
                                safeAttributes.keySet(), resource.getResourceName());
            }
            String resourceKey = keyFactory.resourceKey(source, resource);
            if (!isSafeKey(resourceKey) || !keys.add(resourceKey)) {
                throw invalidRequest();
            }
            result.add(toEntity(source, resource, resourceKey, safeAttributes, attemptedAt));
        }
        return result;
    }

    private InfrastructureResourceCatalog toEntity(
            InfrastructureSource source,
            ScannedInfrastructureResource resource,
            String resourceKey,
            Map<String, String> safeAttributes,
            LocalDateTime attemptedAt) {
        InfrastructureResourceCatalog row = new InfrastructureResourceCatalog();
        row.setCatalogOrigin(runtime.origin());
        row.setResourceKey(resourceKey);
        row.setSourceKey(source.getSourceKey());
        row.setProviderType(source.getProviderType());
        row.setEnvironment(source.getEnvironment());
        row.setRegionId(source.getRegionId());
        row.setProductType(source.getProductType());
        row.setResourceType(resource.getResourceType());
        row.setResourceName(resource.getResourceName());
        row.setLogicalResourceName(resource.getLogicalResourceName());
        row.setLogicalFamilyKey(keyFactory.logicalFamilyKey(
                source.getProductType(), resource.getResourceType(),
                resource.getParentPath(), resource.getLogicalResourceName()));
        row.setStructureFingerprint(resource.getStructureFingerprint());
        row.setShardPattern(resource.getShardPattern());
        row.setParentPath(resource.getParentPath());
        row.setRegistrationAlias(source.getRegistrationAlias());
        row.setInstanceId(source.getInstanceId());
        row.setInstanceName(source.getInstanceName());
        row.setNamespaceId(source.getNamespaceId());
        row.setNamespaceName(source.getNamespaceName());
        row.setConfigGroup(source.getGroup());
        row.setDataId(source.getDataId());
        row.setSafeAttributes(serialize(safeAttributes));
        row.setActive(true);
        row.setConsecutiveMissingCount(0);
        row.setFirstSeenAt(attemptedAt);
        row.setLastSeenAt(attemptedAt);
        row.setLastVerifiedAt(null);
        row.setCreateTime(attemptedAt);
        row.setUpdateTime(attemptedAt);
        return row;
    }

    /**
     * 2026-09-23 跨源收养（审计缺口②）：单源扫描桶内候选 &lt;2 永远不确认——
     * sec_indicator_supplement_1 在 A 实例、_2 在 B 实例时两源各只有一张候选，
     * 22 行/11 族孤悬。此处对本源「扫描期未确认」（logical == 物理、PHYSICAL_ONLY）
     * 的 TABLE 孤行做两级确认（均排除本源、parent_path 相等、product_type 相等）：
     * tier a=其他源已有同名已确认族兄弟；tier b=其他源同样孤悬但同形态的同伴 ≥1。
     * 命中即就地改写为分片成员（族键按收养名重算），同事务随 upsertBatch 落库。
     */
    private void confirmCrossSourceFamilies(
            InfrastructureSource source, List<InfrastructureResourceCatalog> incoming) {
        /*
         * 2026-11-26（2.0.173）：同一次 reconcile 内按「产品+父路径+逻辑族名」缓存收养证据。
         * 此前每张孤悬分表都跑一次 130 万行 count(*)，一天几十个分片族 × 上百张表 →
         * 数千次重 COUNT，负载期 statement timeout、整批 reconcile 失败。同一逻辑族的
         * 判定结果完全相同，缓存后每族最多一次 tier-a 计数 + 一次 tier-b 前缀查询。
         */
        java.util.Map<String, Integer> siblingCounts = new java.util.HashMap<String, Integer>();
        java.util.Map<String, List<String>> peerCache =
                new java.util.HashMap<String, List<String>>();
        for (InfrastructureResourceCatalog row : incoming) {
            if (row.getResourceType() != InfrastructureResourceType.TABLE
                    || row.getShardPattern() != InfrastructureShardPattern.PHYSICAL_ONLY
                    || row.getResourceName() == null
                    || !row.getResourceName().equals(row.getLogicalResourceName())) {
                continue;
            }
            LogicalTableNameClassifier.Match match = safeClassify(row.getResourceName());
            if (match == null || !match.isCandidate()) {
                continue;
            }
            String tier = null;
            String familyKey = String.valueOf(row.getProductType()) + (char) 0
                    + String.valueOf(row.getParentPath()) + (char) 0 + match.getLogicalName();
            Integer siblingCount = siblingCounts.get(familyKey);
            if (siblingCount == null) {
                siblingCount = Integer.valueOf(catalogMapper.countConfirmedShardSiblings(
                        runtime.origin(), source.getSourceKey(), row.getProductType(),
                        row.getParentPath(), match.getLogicalName()));
                siblingCounts.put(familyKey, siblingCount);
            }
            if (siblingCount.intValue() > 0) {
                tier = "a";
            } else {
                List<String> peers = peerCache.get(familyKey);
                if (peers == null) {
                    peers = catalogMapper.findIsolatedShardPeers(
                            runtime.origin(), source.getSourceKey(), row.getProductType(),
                            row.getParentPath(), likePrefix(match.getLogicalName()));
                    peerCache.put(familyKey, peers == null
                            ? Collections.<String>emptyList() : peers);
                }
                for (String peer : peers) {
                    LogicalTableNameClassifier.Match peerMatch = safeClassify(peer);
                    if (peerMatch != null && peerMatch.isCandidate()
                            && peerMatch.getPattern() == match.getPattern()
                            && peerMatch.getLogicalName().equals(match.getLogicalName())) {
                        tier = "b";
                        break;
                    }
                }
            }
            if (tier == null) {
                continue;
            }
            row.setLogicalResourceName(match.getLogicalName());
            row.setShardPattern(match.getPattern());
            row.setLogicalFamilyKey(keyFactory.logicalFamilyKey(
                    row.getProductType(), InfrastructureResourceType.TABLE,
                    row.getParentPath(), match.getLogicalName()));
            org.slf4j.LoggerFactory.getLogger(InfrastructureResourceCatalogServiceImpl.class)
                    .info("[CROSS-SOURCE-ADOPT] tier={} instance={} resource={} logical={}",
                            tier, source.getInstanceName(), row.getResourceName(),
                            match.getLogicalName());
        }
    }

    /** 孤行/同伴名的形态判定：不安全名（超长、含空白等）一律视为非 candidate。 */
    private LogicalTableNameClassifier.Match safeClassify(String tableName) {
        try {
            return tableClassifier.classify(tableName);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /** tier b 前缀参数：logicalName 含下划线，LIKE 前先转义为 `\_`（PG LIKE 默认转义符即反斜杠）。 */
    private static String likePrefix(String logicalName) {
        return logicalName.replace("_", "\\_") + "%";
    }

    private InfrastructureResourceScanState toState(
            InfrastructureSource source,
            InfrastructureScanBatch batch,
            LocalDateTime attemptedAt) {
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setCatalogOrigin(runtime.origin());
        state.setSourceKey(source.getSourceKey());
        copyLocatorSnapshot(source, state);
        state.setStatus(batch.getStatus());
        state.setErrorCode(batch.getErrorCode());
        state.setErrorSummary(batch.getErrorCode() == null
                ? null : batch.getErrorCode().getSafeMessage());
        state.setLastAttemptAt(attemptedAt);
        state.setLastSuccessAt(batch.getStatus() == InfrastructureScanStatus.SUCCESS
                ? attemptedAt : null);
        state.setDurationMillis(batch.getDurationMillis());
        state.setResourceCount(batch.getResources().size());
        state.setCreateTime(attemptedAt);
        state.setUpdateTime(attemptedAt);
        return state;
    }

    private static void copyLocatorSnapshot(
            InfrastructureSource source, InfrastructureResourceScanState state) {
        if (source.getProviderType() != InfrastructureProviderType.NACOS) {
            return;
        }
        SourceLocator locator = source.getConnectionLocator();
        if (locator == null) {
            throw invalidRequest();
        }
        if (!LOCATOR_CONNECTION_ID.matcher(value(locator.getConnectionId())).matches()
                || !LOCATOR_SOURCE_KEY.matcher(value(locator.getConnectionSourceKey())).matches()
                || !LOCATOR_CONFIG_FORMATS.contains(locator.getConfigFormat())
                || !LOCATOR_CATEGORIES.contains(locator.getCategory())
                || !expectedLocatorCategory(source.getProductType())
                .equals(locator.getCategory())
                || !same(locator.getRegionId(), source.getRegionId())
                || !same(locator.getInstanceId(), source.getInstanceId())
                || !same(locator.getInstanceName(), source.getInstanceName())
                || !same(locator.getNamespaceId(), source.getNamespaceId())
                || !same(locator.getNamespace(), source.getNamespaceName())
                || !same(locator.getGroup(), source.getGroup())
                || !same(locator.getDataId(), source.getDataId())
                || source.getProductType() == null
                || !source.getProductType().name().equals(locator.getProductType())
                || unsafeLocatorValue(locator.getConnectionId())
                || unsafeLocatorValue(locator.getConnectionSourceKey())
                || unsafeLocatorValue(locator.getConfigFormat())
                || unsafeLocatorValue(locator.getCategory())) {
            throw invalidRequest();
        }
        state.setLocatorConnectionId(locator.getConnectionId());
        state.setLocatorSourceKey(locator.getConnectionSourceKey());
        state.setLocatorConfigFormat(locator.getConfigFormat());
        state.setLocatorCategory(locator.getCategory());
    }

    private static String expectedLocatorCategory(
            InfrastructureProductType productType) {
        if (productType == null) {
            throw invalidRequest();
        }
        switch (productType) {
            case MYSQL:
            case POLARDB_MYSQL:
            case POSTGRESQL:
            case POLARDB_POSTGRESQL:
                return "DATABASE";
            case REDIS:
                return "CACHE";
            case ELASTICSEARCH:
                return "SEARCH";
            case KAFKA:
            case ROCKETMQ:
            case RABBITMQ:
                return "MESSAGE_QUEUE";
            case MILVUS:
                return "VECTOR_DATABASE";
            default:
                throw invalidRequest();
        }
    }

    private static boolean unsafeLocatorValue(String value) {
        return value == null
                || !value.equals(InfrastructureSafeText.normalize(value))
                || InfrastructureSafeText.hasIsoControl(value)
                || InfrastructureSafeText.isUrl(value)
                || InfrastructureSafeText.hasUserInfo(value)
                || InfrastructureSafeText.isCredentialShaped(value)
                || InfrastructureSafeText.isCredentialKey(value);
    }

    private static boolean same(String first, String second) {
        return first == null ? second == null : first.equals(second);
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private String serialize(Map<String, String> safeAttributes) {
        try {
            return objectMapper.writeValueAsString(safeAttributes);
        } catch (JsonProcessingException | RuntimeException exception) {
            throw internalError();
        }
    }

    private static void validateDuration(long durationMillis) {
        if (durationMillis < 0L) {
            throw invalidRequest();
        }
    }

    private static boolean isSafeKey(String value) {
        if (value == null) {
            return false;
        }
        String normalized = InfrastructureSafeText.normalize(value);
        return !normalized.isEmpty()
                && normalized.equals(value)
                && normalized.length() <= MAX_KEY_LENGTH
                && !InfrastructureSafeText.hasIsoControl(normalized)
                && !InfrastructureSafeText.isUrl(normalized)
                && !InfrastructureSafeText.hasUserInfo(normalized)
                && !InfrastructureSafeText.isCredentialShaped(normalized);
    }

    private static LocalDateTime utc(Instant instant) {
        if (instant == null) {
            throw invalidRequest();
        }
        try {
            return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
        } catch (DateTimeException | ArithmeticException exception) {
            throw invalidRequest();
        }
    }

    private static InfrastructureCatalogException invalidRequest() {
        return new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }

    private static InfrastructureCatalogException internalError() {
        return new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INTERNAL_ERROR);
    }

    private static <T> T require(T value) {
        if (value == null) {
            throw new IllegalArgumentException("Infrastructure catalog dependency is required");
        }
        return value;
    }
}
