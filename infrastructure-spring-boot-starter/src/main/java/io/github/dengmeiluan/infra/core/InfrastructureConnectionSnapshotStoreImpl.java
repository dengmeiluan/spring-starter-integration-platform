package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfraUnifiedSearchDocMaintainer;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshot;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSourceState;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSearchDocMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionSourceStatusVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.github.dengmeiluan.infra.config.InfrastructureDataSourceConfig;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Requirements: SNAP-02, SNAP-04, SNAP-05, SNAP-08, SNAP-09, SNAP-10, DB-03, DB-04.
 *
 * Transactional implementation of the durable snapshot store. A candidate is
 * staged as {@code BUILDING} in one narrow transaction, then promoted to
 * {@code PUBLISHED} in a second narrow transaction that supersedes the
 * previous publication under lock. Any failure removes only the candidate;
 * the previous published snapshot is never deleted or mutated while a
 * candidate is being built.
 */
@Component
public class InfrastructureConnectionSnapshotStoreImpl
        implements InfrastructureConnectionSnapshotStore {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureConnectionSnapshotStoreImpl.class);

    private static final String PUBLICATION_FAILED =
            "Infrastructure snapshot publication failed";
    private static final String SOURCE_STATE_REJECTED =
            "Infrastructure source state rejected";

    private static final String STATE_SUCCESS = "SUCCESS";
    private static final String STATE_FAILED = "FAILED";
    private static final String STATE_NOT_CONFIGURED = "NOT_CONFIGURED";

    /** 连接检索投影 origin 恒 'DEFAULT'：连接快照体系无 origin 概念（V5 初始化同款字面量）。 */
    static final String CONNECTION_CATALOG_ORIGIN = "DEFAULT";

    private final InfrastructureConnectionSnapshotMapper mapper;
    private final InfrastructureConnectionSearchDocMapper docMapper;
    private final InfrastructureConnectionSnapshotCodec codec;
    private final InfrastructureFacetValueRebuildService facetValueRebuildService;
    private final InfraUnifiedSearchDocMaintainer unifiedDocMaintainer;
    private final TransactionTemplate transactionTemplate;
    /** 2.0.53 第八轮：快照记录的 connection_source_key 统一为扫描侧 canonical key。 */
    private final io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory keyFactory =
            new io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory();

    public InfrastructureConnectionSnapshotStoreImpl(
            InfrastructureConnectionSnapshotMapper mapper,
            InfrastructureConnectionSearchDocMapper docMapper,
            InfrastructureConnectionSnapshotCodec codec,
            InfrastructureFacetValueRebuildService facetValueRebuildService,
            InfraUnifiedSearchDocMaintainer unifiedDocMaintainer,
            // 2.0.5 修正：按名注入 infra PG 事务模板——历史上注入宿主 Boot 自动装配的
            // 模板（绑 @Primary MySQL 管理器），PG 语句 autocommit，发布事务名存实亡
            // （markSnapshotPublished 已提交、投影重写被打断无法回滚——2026-08-20 20:52
            // 实测连接列表口径错位归零）。见 InfrastructureDataSourceConfig 同名 bean。
            @org.springframework.beans.factory.annotation.Qualifier(
                    InfrastructureDataSourceConfig.TRANSACTION_TEMPLATE_BEAN)
            TransactionTemplate transactionTemplate) {
        this.mapper = mapper;
        this.docMapper = docMapper;
        this.codec = codec;
        this.facetValueRebuildService = facetValueRebuildService;
        this.unifiedDocMaintainer = unifiedDocMaintainer;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public Optional<InfrastructureConnectionSnapshotCache.CachedSnapshot> loadPublished(
            Instant l1ExpiresAt) {
        InfrastructureConnectionSnapshot header = mapper.selectPublishedSnapshot();
        if (header == null) {
            return Optional.empty();
        }
        List<InfrastructureConnectionSnapshotRecord> rows =
                mapper.selectRecordsBySnapshotId(header.getId());
        List<InfrastructureConnectionVO> records = new ArrayList<>();
        Map<String, SourceLocator> locators = new LinkedHashMap<>();
        if (rows != null) {
            for (InfrastructureConnectionSnapshotRecord row : rows) {
                records.add(restoreRecord(row));
                locators.put(row.getConnectionId(), toLocator(row));
            }
        }
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                records,
                codec.decodeOptions(header.getOptionsJson()),
                codec.decodeWarnings(header.getWarningsJson()),
                l1ExpiresAt,
                true,
                header.getSnapshotVersion(),
                instant(header.getLastAttemptAt()),
                instant(header.getLastSuccessAt()),
                loadSourceStates());
        return Optional.of(new InfrastructureConnectionSnapshotCache.CachedSnapshot(
                list, locators, l1ExpiresAt));
    }

    @Override
    public void publish(InfrastructureConnectionListVO list,
                        Map<String, SourceLocator> locators,
                        Instant l1ExpiresAt) {
        LocalDateTime now = LocalDateTime.now();
        InfrastructureConnectionSnapshot header = new InfrastructureConnectionSnapshot();
        header.setSnapshotVersion(list.getSnapshotVersion());
        header.setStatus("BUILDING");
        header.setRecordCount(list.getRecords().size());
        header.setWarningsJson(codec.encodeWarnings(list.getWarnings()));
        header.setOptionsJson(codec.encodeOptions(list.getOptions()));
        header.setLastAttemptAt(local(list.getLastAttemptAt(), now));
        header.setLastSuccessAt(local(list.getLastSuccessfulRefreshAt(), now));
        header.setCreateTime(now);
        header.setUpdateTime(now);

        try {
            transactionTemplate.execute(status -> {
                mapper.insertBuildingSnapshot(header);
                List<InfrastructureConnectionSnapshotRecord> rows =
                        stagedRecords(header.getId(), list, locators, now);
                if (!rows.isEmpty()) {
                    mapper.insertSnapshotRecords(rows);
                }
                return null;
            });
        } catch (RuntimeException stagingFailure) {
            deleteCandidateQuietly(header.getId());
            throw stagingFailure;
        }

        try {
            List<InfrastructureConnectionSnapshotRecord> publishedRows =
                    transactionTemplate.execute(status -> {
                LocalDateTime publishedAt = LocalDateTime.now();
                InfrastructureConnectionSnapshot previous =
                        mapper.selectPublishedSnapshotForUpdate();
                if (previous != null && !previous.getId().equals(header.getId())) {
                    if (mapper.markPublishedSnapshotSuperseded(
                            previous.getId(), publishedAt) != 1) {
                        throw new IllegalStateException(PUBLICATION_FAILED);
                    }
                    // 旧快照行仍持最新 LIVE 验证写回：继承到新 staged 行后再发布，
                    // 验证状态跨快照连续（连接的属性，而非快照的属性）。
                    // 复用 publishedAt：同事务内 supersede/继承/发布共享同一时间戳。
                    mapper.carryOverVerification(previous.getId(), header.getId(),
                            publishedAt);
                    // 2026-11-28：carryOver 改写了 connectivity（健康结论的输入之一），
                    // 必须按最终列值重算健康，否则新快照会留下「连通=权限受限、
                    // 健康=不适用验证」的矛盾行（线上 329 条里 30 条）。
                    recomputeHealthAfterCarryOver(header.getId(),
                            mapper.selectRecordsBySnapshotId(header.getId()));
                }
                if (mapper.markSnapshotPublished(header.getId(), publishedAt) != 1) {
                    throw new IllegalStateException(PUBLICATION_FAILED);
                }
                // 连接检索投影（V5）与状态翻转同事务重写：投影失败即发布失败整体回滚，
                // 读侧永远只见与 PUBLISHED 快照一致的投影（无中间空窗）。
                List<InfrastructureConnectionSnapshotRecord> published =
                        rewriteConnectionSearchDocs(header.getId(), header.getSnapshotVersion());
                // facet 值域（V9/V6）同事务整表重算：快照发布与其值域必须同时可见，
                // 否则命令面板会在窗口期内搜到旧快照的候选值。复用上面已读回的行，不再查库。
                facetValueRebuildService.rebuild(header.getSnapshotVersion(), published);
                return published;
            });
            // 统一搜索文档（V11）的 CONNECTION 分区**刻意在发布事务之外**刷新，与上面
            // 两处同事务维护形成对照：那两张表是连接列表与 facet 的唯一读路径，
            // 与发布不一致就是界面数据错了；V11 是命令面板的二级索引，没有主干页面读它。
            // 把它挂进发布事务，等于让「命令面板少一类候选」有权回滚整次快照发布——
            // 失效放大方向反了（Task 6 在 facet 上踩过同一个坑）。
            // 代价：统一文档比发布晚若干毫秒可见，对命令面板可接受。
            unifiedDocMaintainer.refreshConnectionDocsQuietly(publishedRows);
        } catch (RuntimeException publicationFailure) {
            deleteCandidateQuietly(header.getId());
            throw publicationFailure;
        }
    }

    @Override
    public Optional<SourceLocator> findPublishedLocator(String connectionId) {
        InfrastructureConnectionSnapshotRecord row =
                mapper.selectPublishedRecordByConnectionId(connectionId);
        return row == null ? Optional.empty() : Optional.of(toLocator(row));
    }

    @Override
    public void updateSourceState(InfrastructureConnectionSourceStatusVO status) {
        if (status == null || status.getSourceKey() == null
                || status.getSourceKey().trim().isEmpty()) {
            throw new IllegalArgumentException(SOURCE_STATE_REJECTED);
        }
        LocalDateTime now = LocalDateTime.now();
        String[] keyParts = status.getSourceKey().split("\\|", -1);
        InfrastructureConnectionSourceState state =
                new InfrastructureConnectionSourceState();
        state.setConnectionSourceKey(sha256Hex(status.getSourceKey()));
        state.setConnectionId("");
        state.setProviderType(keyParts.length > 0 ? keyParts[0] : null);
        state.setEnvironment(keyParts.length > 1 ? keyParts[1] : null);
        state.setProductType("");
        state.setInstanceName(status.getSourceDisplayName());
        state.setStatus(sourceStateStatus(status));
        state.setReasonCode(status.getReasonCode());
        state.setLastAttemptAt(local(status.getLastAttemptAt(), now));
        // A failed attempt writes NULL so the upsert's
        // COALESCE(VALUES(last_success_at), last_success_at) keeps the
        // previous successful refresh time.
        state.setLastSuccessAt(status.isAvailable()
                ? local(status.getLastSuccessfulAt(), now) : null);
        state.setDurationMillis(status.getDurationMillis());
        state.setCreateTime(now);
        state.setUpdateTime(now);
        mapper.upsertSourceState(state);
    }

    @Override
    public List<InfrastructureConnectionSourceStatusVO> loadSourceStates() {
        List<InfrastructureConnectionSourceState> states = mapper.selectAllSourceStates();
        List<InfrastructureConnectionSourceStatusVO> statuses = new ArrayList<>();
        if (states == null) {
            return statuses;
        }
        for (InfrastructureConnectionSourceState state : states) {
            boolean available = STATE_SUCCESS.equals(state.getStatus());
            boolean stale = STATE_FAILED.equals(state.getStatus())
                    && state.getLastSuccessAt() != null;
            statuses.add(new InfrastructureConnectionSourceStatusVO(
                    state.getConnectionSourceKey(),
                    state.getInstanceName(),
                    !STATE_NOT_CONFIGURED.equals(state.getStatus()),
                    available,
                    stale,
                    instant(state.getLastAttemptAt()),
                    instant(state.getLastSuccessAt()),
                    0,
                    state.getReasonCode(),
                    // 健康域文案随行下发（narrative 单点）；流程域码（SOURCE_REFRESH_FAILED）
                    // 得 null，前端流程文案表兜底。
                    InfrastructureHealthNarrative.reasonText(state.getReasonCode()),
                    state.getDurationMillis()));
        }
        return statuses;
    }

    @Override
    public void updateVerification(String connectionId, ConnectionVerificationResult result) {
        InfrastructureConnectionSnapshotRecord record =
                new InfrastructureConnectionSnapshotRecord();
        record.setConnectionId(connectionId);
        record.setConnectivityStatus(result.getConnectivityStatus());
        record.setReasonCode(result.getReasonCode());
        record.setLastVerifiedAt(local(result.getVerifiedAt(), LocalDateTime.now()));
        record.setLatencyMs(result.getLatencyMs());
        record.setVerificationOrigin("LIVE");
        record.setVerificationReusableUntil(null);
        record.setUpdateTime(LocalDateTime.now());
        // 健康结论必须跟着 connectivity 一起前进——它是 connectivity 的派生值。
        // 必须在两条 UPDATE 之前算好：两处写回同一批值，才不会记录表与投影各说一套。
        reprojectHealth(connectionId, record);
        mapper.updatePublishedRecordVerification(record);
        syncVerificationToSearchDocs(connectionId, record);
    }

    /**
     * 按本次 LIVE 验证结论<b>重算</b>健康四列，写到 {@code patch} 上供两条 UPDATE 复用。
     *
     * <p><b>为什么是「重算」而不是「复制」</b>：健康结论是
     * (parseStatus, connectivityStatus, secretState, proofStatus, environment, reasonCode)
     * 的派生值。验证改掉了其中两个输入，把旧的健康值原样搬过来就得到一行自相矛盾的数据
     * ——「连通性：可达」旁边挂着「健康：未验证」。复制是让它出错的原因，不是修法。</p>
     *
     * <p>重算需要的另两个输入（secretState / permissionProofStatus）只存在于 record_json，
     * 且与本次验证无关、不会被本次验证改变，因此从已发布行取是安全的。</p>
     *
     * <p><b>算不出来就一列都不写</b>（{@code healthState} 留 null，两条 UPDATE 的
     * {@code <if>} 据此整块跳过）：没有已发布行 / payload 解不开时，写一批 null 会把
     * 上一次快照轮转算出的结论<b>抹掉</b>——null 在前端是「没有解释」，比一个略旧的
     * 结论更坏。同理失败只 warn 不上抛：验证主流程的结论已经写进记录表了，
     * 一个派生列没算出来没有资格让用户的验证操作报错。</p>
     */
    private void reprojectHealth(
            String connectionId, InfrastructureConnectionSnapshotRecord patch) {
        try {
            InfrastructureConnectionSnapshotRecord published =
                    mapper.selectPublishedRecordByConnectionId(connectionId);
            if (published == null) {
                return;
            }
            Map<String, Object> payload = codec.decodeRecordAsMap(published.getRecordJson());
            // 单独一行做派生：project() 若中途抛异常，patch 上不会留下半套健康值。
            InfrastructureConnectionSnapshotRecord derived =
                    new InfrastructureConnectionSnapshotRecord();
            derived.setParseStatus(published.getParseStatus());
            derived.setEnvironment(published.getEnvironment());
            derived.setConnectivityStatus(patch.getConnectivityStatus());
            derived.setReasonCode(patch.getReasonCode());
            InfrastructureConnectionSnapshotHealthProjector.project(derived,
                    promoteString(payload, "secretState"),
                    promoteString(payload, "permissionProofStatus"));
            patch.setHealthState(derived.getHealthState());
            patch.setHealthReasonCode(derived.getHealthReasonCode());
            patch.setHealthReasonText(derived.getHealthReasonText());
            patch.setHealthNextAction(derived.getHealthNextAction());
        } catch (RuntimeException failure) {
            log.warn("INFRA_VERIFICATION_HEALTH_REPROJECTION_FAILED connectionId={}",
                    connectionId);
        }
    }

    /**
     * LIVE 验证结论对称写回连接检索投影提升列：记录表已 patch（上方），投影不 patch
     * 会让 Task 8 的 list()（records 读投影提升列）在验证完成后仍显示旧结论——
     * 体验回归（旧内存路径读 L1 patched 值即时）。
     * <p>snapshot_version 取当前 PUBLISHED 头（无锁读，非本事务一致性要求）：
     * 与发布事务的投影重写竞争下 where 不命中即自然 no-op（该行会被新代际投影
     * 整行重写覆盖，结论经 carryOver 继承）。仅覆盖提升列，detail_json 时点值不动。
     * 失败仅 log.warn 安全错误码（SNAP-07 同款——不阻断验证主流程，记录表结论已持久）。</p>
     * <p>健康四列与记录表写<b>同一批重算值</b>（见 {@link #reprojectHealth}）：
     * 两边各自算一次就是两个口径，各自算错的方式还会不同。</p>
     */
    private void syncVerificationToSearchDocs(
            String connectionId, InfrastructureConnectionSnapshotRecord record) {
        try {
            InfrastructureConnectionSnapshot published = mapper.selectPublishedSnapshot();
            if (published == null) {
                return;
            }
            docMapper.updateVerificationColumns(CONNECTION_CATALOG_ORIGIN, connectionId,
                    published.getSnapshotVersion(), record.getConnectivityStatus(),
                    record.getLatencyMs(), record.getLastVerifiedAt(),
                    record.getHealthState(), record.getHealthReasonCode(),
                    record.getHealthReasonText(), record.getHealthNextAction());
        } catch (RuntimeException exception) {
            log.warn("INFRA_VERIFICATION_PROJECTION_SYNC_FAILED connectionId={}",
                    connectionId);
        }
    }

    /**
     * 连接检索文本：connection_id + 实例/命名空间/分组/dataId/地域坐标空格拼接
     * （口径锁：V5 初始化 concat_ws 同一坐标序，payload 键名以 codec RecordPayload
     * 为准——config_group 列对应 payload 字段 group）。null 与空串都跳过。
     */
    static String buildConnectionSearchText(String connectionId, Map<String, Object> record) {
        return joinNonBlank(connectionId,
                str(record, "instanceName"), str(record, "namespaceName"),
                str(record, "group"), str(record, "dataId"), str(record, "regionId"));
    }

    /** 状态列提升（V5 record_json ->> 同义）：record_json 值直接字符串化，缺失返回 null。 */
    static String promoteString(Map<String, Object> record, String key) {
        Object v = record.get(key);
        return v == null ? null : String.valueOf(v);
    }

    /**
     * 三百零三批（用户令「权限未验证的逐条定性要能再分类」）：凭据筛选值域在
     * UNPROVEN 时按健康原因细分为三档，让 81 条大桶在筛选下拉即可分类：
     * UNPROVEN_PRECHECK=生产待只读预检（管控流）；UNPROVEN_UNREACHABLE=验证
     * 未通过（不可达/认证失败/刷新失败/受限）；UNPROVEN=其余待验证（无通道/
     * 新发现/SQL 待扫描证明）。非 UNPROVEN 值原样透传。
     */
    static String credentialStatusOf(String proofStatus, String healthReasonCode) {
        // 2026-11-28：proofStatus 为 null 时此前**原样返回 null**，凭据筛选里该行直接消失。
        // 线上实测 329 条中 30 条如此（ROCKETMQ 15 条居多），且它们的
        // healthReasonCode 全是 VERIFICATION_NOT_APPLICABLE——用户在「凭据状态」任何一档
        // 都筛不到它们。null 的语义是「未证明」，与 InfrastructureConnectionCapabilities
        // 的既有归一口径（null→UNPROVEN）必须一致，不能这里另立一套。
        String proof = (proofStatus == null || proofStatus.trim().isEmpty())
                ? "UNPROVEN" : proofStatus;
        if (!"UNPROVEN".equals(proof)) {
            return proof;
        }
        if ("PRODUCTION_READ_ONLY_APPROVAL_REQUIRED".equals(healthReasonCode)) {
            return "UNPROVEN_PRECHECK";
        }
        if ("TARGET_UNREACHABLE".equals(healthReasonCode)
                || "SOURCE_REFRESH_FAILED".equals(healthReasonCode)
                || "AUTH_FAILED".equals(healthReasonCode)
                || "AUTH_PERMISSION_LIMITED".equals(healthReasonCode)) {
            return "UNPROVEN_UNREACHABLE";
        }
        return "UNPROVEN";
    }

    /** Plan2-C0：record_json 布尔值提升（Jackson 反序列化产物为 Boolean，容错字符串形态）。 */
    static Boolean promoteBoolean(Map<String, Object> record, String key) {
        Object v = record.get(key);
        if (v instanceof Boolean) {
            return (Boolean) v;
        }
        return v == null ? null : Boolean.valueOf(String.valueOf(v));
    }

    /** Plan2-C0：record_json 字符串列表提升（空白项剔除；缺失/空返回 null——聚合侧与空等价）。 */
    static List<String> promoteStringList(Map<String, Object> record, String key) {
        Object v = record.get(key);
        if (!(v instanceof List)) {
            return null;
        }
        List<String> out = new ArrayList<String>();
        for (Object item : (List<?>) v) {
            String value = item == null ? "" : String.valueOf(item).trim();
            if (!value.isEmpty()) {
                out.add(value);
            }
        }
        return out;
    }

    private static String str(Map<String, Object> record, String key) {
        return promoteString(record, key);
    }

    private static String joinNonBlank(String first, String... rest) {
        StringBuilder joined = new StringBuilder(first == null ? "" : first);
        for (String part : rest) {
            if (part == null || part.isEmpty()) {
                continue;
            }
            if (joined.length() > 0) {
                joined.append(' ');
            }
            joined.append(part);
        }
        return joined.toString();
    }

    /**
     * 快照 publish 状态翻转事务内整行重写连接检索投影（V5 infra_connection_search_doc）：
     * 先清旧投影再全量 upsert——清旧投影保证「新快照中消失的连接」同步消失。
     * 空快照仅清投影（发布空集 = 投影空集），upsertBatch 非空契约由 isEmpty 守卫。
     * 返回读回的快照行，供同事务内的 facet 值域重算复用（避免二次查库）。
     */
    private List<InfrastructureConnectionSnapshotRecord> rewriteConnectionSearchDocs(
            Long snapshotId, String snapshotVersion) {
        List<InfrastructureConnectionSnapshotRecord> rows =
                mapper.selectRecordsBySnapshotId(snapshotId);
        List<InfrastructureConnectionSearchDoc> docs = new ArrayList<>();
        if (rows != null) {
            for (InfrastructureConnectionSnapshotRecord row : rows) {
                docs.add(toConnDoc(snapshotVersion, row));
            }
        }
        docMapper.deleteByOrigin(CONNECTION_CATALOG_ORIGIN);
        if (!docs.isEmpty()) {
            docMapper.upsertBatch(docs);
        }
        return rows == null ? Collections.<InfrastructureConnectionSnapshotRecord>emptyList() : rows;
    }

    /**
     * carryOver 之后按**最终列值**重算健康四列并写回变化行（2026-11-28）。
     *
     * <p>必须落在记录表层、紧接 carryOver：carryOver 改写了 {@code connectivity_status}
     * （它是健康结论的输入之一），而 staging 阶段的健康是按「纯解析结果」算的（那时
     * connectivity 多为 null）。不重算就会留下「连通=权限受限、健康=不适用验证」的
     * 自相矛盾行——线上 329 条里 30 条。投影仍原样搬运记录表（它必须是镜子），
     * 所以修正点只能在记录表。</p>
     *
     * <p>只写**真正变化**的行：正常轮转下绝大多数行重算值与现值相同，一条 UPDATE 都不发；
     * 历史毒化的行在第一次轮转时被纠正，之后保持稳定。</p>
     */
    private void recomputeHealthAfterCarryOver(
            Long snapshotId, List<InfrastructureConnectionSnapshotRecord> rows) {
        if (rows == null) {
            return;
        }
        for (InfrastructureConnectionSnapshotRecord row : rows) {
            try {
                Map<String, Object> payload = codec.decodeRecordAsMap(row.getRecordJson());
                InfrastructureConnectionSnapshotRecord derived =
                        new InfrastructureConnectionSnapshotRecord();
                derived.setParseStatus(row.getParseStatus());
                derived.setEnvironment(row.getEnvironment());
                derived.setConnectivityStatus(row.getConnectivityStatus());
                derived.setReasonCode(row.getReasonCode());
                InfrastructureConnectionSnapshotHealthProjector.project(derived,
                        promoteString(payload, "secretState"),
                        promoteString(payload, "permissionProofStatus"));
                if (Objects.equals(derived.getHealthState(), row.getHealthState())
                        && Objects.equals(derived.getHealthReasonCode(), row.getHealthReasonCode())
                        && Objects.equals(derived.getHealthReasonText(), row.getHealthReasonText())
                        && Objects.equals(derived.getHealthNextAction(), row.getHealthNextAction())) {
                    continue;
                }
                mapper.updateRecordHealth(snapshotId, row.getConnectionId(),
                        derived.getHealthState(), derived.getHealthReasonCode(),
                        derived.getHealthReasonText(), derived.getHealthNextAction());
                row.setHealthState(derived.getHealthState());
                row.setHealthReasonCode(derived.getHealthReasonCode());
                row.setHealthReasonText(derived.getHealthReasonText());
                row.setHealthNextAction(derived.getHealthNextAction());
            } catch (RuntimeException failure) {
                // 单行重算失败不阻断整次发布：该行保留旧值（与修复前现状一致），
                // 也不能让一次快照发布因为派生列回滚。
                log.warn("INFRA_SNAPSHOT_HEALTH_RECOMPUTE_FAILED connectionId={}",
                        row.getConnectionId());
            }
        }
    }

    /**
     * 单行投影：列口径与 V5 存量初始化逐字一致——安全验证列取快照记录表列
     * （同事务可见 carryOver 继承值），credential_status/architecture 自 record_json
     * 提升，detail_json 复用 record_json 原始字符串（codec 唯一序列化边界产物），
     * name_exact/display_name 取 connection_id（V5 初始化同款，NOT NULL 列不依赖可空 payload）。
     *
     * <p><b>健康四列（V15）：从记录表列原样搬运，不在这里重算。</b>
     * 记录表是健康结论的唯一产出点（staging 时由
     * {@link InfrastructureConnectionSnapshotHealthProjector} 派生），投影是它的镜子。
     * 在这里改成「按读回的行重算」看似更新鲜（能吃到 carryOver 之后的 connectivity），
     * 实际是造出第二个健康口径——记录表存 A、投影存 B，两处必然漂移，
     * 而列表读投影、L1 缓存读记录表。镜子照的是源，源不对就修源。
     * record_json 里没有任何健康数据（codec 刻意不编码它们），所以这四列不能靠
     * detail_json 顶过去——这正是 Task 8 漏掉它们后「健康五字段恒为 null」的根因。</p>
     */
    private InfrastructureConnectionSearchDoc toConnDoc(
            String snapshotVersion, InfrastructureConnectionSnapshotRecord row) {
        Map<String, Object> record = codec.decodeRecordAsMap(row.getRecordJson());
        InfrastructureConnectionSearchDoc doc = new InfrastructureConnectionSearchDoc();
        doc.setCatalogOrigin(CONNECTION_CATALOG_ORIGIN);
        doc.setConnectionId(row.getConnectionId());
        doc.setSnapshotVersion(snapshotVersion);
        doc.setSearchText(buildConnectionSearchText(row.getConnectionId(), record));
        doc.setNameExact(row.getConnectionId());
        doc.setDisplayName(row.getConnectionId());
        // 与 V21 回填同口径：namespaceId 优先（key 作用域绑定的是它），lower 归一。
        String ns = row.getNamespaceId() != null && !row.getNamespaceId().trim().isEmpty()
                ? row.getNamespaceId() : row.getNamespaceName();
        doc.setNamespace(ns == null ? null : ns.trim().toLowerCase(java.util.Locale.ROOT));
        doc.setEnvironment(row.getEnvironment());
        doc.setProviderType(row.getProviderType());
        doc.setProductType(row.getProductType());
        doc.setCategory(row.getCategory());
        doc.setParseStatus(row.getParseStatus());
        doc.setConnectivityStatus(row.getConnectivityStatus());
        doc.setCredentialStatus(credentialStatusOf(
                promoteString(record, "permissionProofStatus"), row.getHealthReasonCode()));
        doc.setArchitecture(promoteString(record, "architectureType"));
        doc.setLastVerifiedAt(row.getLastVerifiedAt());
        doc.setLatencyMs(row.getLatencyMs());
        doc.setDetailJson(row.getRecordJson());
        doc.setHealthState(row.getHealthState());
        doc.setHealthReasonCode(row.getHealthReasonCode());
        doc.setHealthReasonText(row.getHealthReasonText());
        doc.setHealthNextAction(row.getHealthNextAction());
        // Plan2-C0：六个 scope 提升列——scopeSummary 聚合下推的数据基础（V16）。
        // 与上方 credential_status/architecture 同款「自 record_json 提升」，不在这里重算。
        List<String> allowedActions = promoteStringList(record, "allowedActions");
        List<String> copyFormats = promoteStringList(record, "allowedCopyFormats");
        List<String> revealFields = promoteStringList(record, "allowedRevealFields");
        doc.setStale(promoteBoolean(record, "stale"));
        doc.setAccessMode(promoteString(record, "accessMode"));
        doc.setPermissionProofStatus(promoteString(record, "permissionProofStatus"));
        doc.setAllowedActionsCsv(allowedActions == null || allowedActions.isEmpty()
                ? null : String.join(",", allowedActions));
        doc.setHasCopyable(allowedActions != null && allowedActions.contains("COPY_CONNECTION")
                && copyFormats != null && !copyFormats.isEmpty());
        doc.setHasRevealable(allowedActions != null && allowedActions.contains("REVEAL_SECRET")
                && revealFields != null && !revealFields.isEmpty());
        return doc;
    }

    private List<InfrastructureConnectionSnapshotRecord> stagedRecords(
            Long snapshotId,
            InfrastructureConnectionListVO list,
            Map<String, SourceLocator> locators,
            LocalDateTime now) {
        List<InfrastructureConnectionSnapshotRecord> rows = new ArrayList<>();
        for (InfrastructureConnectionVO record : list.getRecords()) {
            SourceLocator locator = locators == null
                    ? null : locators.get(record.getConnectionId());
            InfrastructureConnectionSnapshotRecord row =
                    new InfrastructureConnectionSnapshotRecord();
            row.setSnapshotId(snapshotId);
            row.setConnectionId(record.getConnectionId());
            // 2.0.53 第八轮：connection_source_key 统一为扫描侧 canonical key——
            // 此处 locator 携带的是连接解析器的旧摘要键，与 infra_resource_catalog
            // 的 source_key（InfrastructureResourceKeyFactory 生成）键空间零交集，
            // 连接→资源计数读侧 JOIN 恒空（298 条连接 resourceCount 全 null 的
            // 实测根因）。坐标齐全时重算 canonical；坐标不全（异常 locator）保持
            // 原键不变。connectionId 仍由旧摘要派生，连接身份不漂移。
            row.setConnectionSourceKey(canonicalConnectionSourceKey(locator));
            row.setEnvironment(record.getEnvironment());
            row.setProviderType(record.getProviderType());
            row.setProductType(record.getProductType());
            row.setCategory(record.getCategory());
            row.setParseStatus(record.getParseStatus());
            row.setConnectivityStatus(record.getConnectivityStatus());
            row.setReasonCode(record.getReasonCode());
            row.setLastVerifiedAt(record.getLastVerifiedAt() == null
                    ? null : local(record.getLastVerifiedAt(), now));
            row.setLatencyMs(record.getLatencyMs());
            row.setVerificationOrigin(record.getVerificationOrigin());
            row.setVerificationReusableUntil(record.getVerificationReusableUntil() == null
                    ? null : local(record.getVerificationReusableUntil(), now));
            row.setRegionId(locator == null ? record.getRegionId() : locator.getRegionId());
            row.setInstanceId(locator == null
                    ? record.getInstanceId() : locator.getInstanceId());
            row.setInstanceName(locator == null
                    ? record.getInstanceName() : locator.getInstanceName());
            row.setNamespaceId(locator == null
                    ? record.getNamespaceId() : locator.getNamespaceId());
            row.setNamespaceName(locator == null
                    ? record.getNamespaceName() : locator.getNamespace());
            row.setConfigGroup(locator == null ? record.getGroup() : locator.getGroup());
            row.setDataId(locator == null ? record.getDataId() : locator.getDataId());
            row.setConfigFormat(locator == null
                    ? record.getConfigFormat() : locator.getConfigFormat());
            row.setRecordJson(codec.encodeRecord(record));
            row.setCreateTime(now);
            row.setUpdateTime(now);
            // 健康结论在所有原始状态 set 完之后派生——顺序依赖，不可上移。
            // secretState 在 VO 上是枚举，evaluate() 要 String，且允许 null 入参降级。
            InfrastructureConnectionSnapshotHealthProjector.project(
                    row,
                    record.getSecretState() == null ? null : record.getSecretState().name(),
                    record.getPermissionProofStatus());
            rows.add(row);
        }
        return rows;
    }

    /**
     * 2.0.53 第八轮：按扫描侧同源算法重算 NACOS 连接的 canonical source key。
     * locator 坐标齐全时以 KeyFactory 重算（与 infra_resource_catalog.source_key
     * 同键空间，连接→资源计数投影因此可 JOIN）；坐标异常时产出的键不会命中任何
     * 目录行，读侧安全降级为 null（「不知道」），不会产生错误计数。
     * connectionId 仍由连接解析器旧摘要派生，连接身份不因键统一而漂移。
     */
    private String canonicalConnectionSourceKey(SourceLocator locator) {
        if (locator == null) {
            return null;
        }
        return keyFactory.nacosConnectionSourceKey(
                locator.getRegionId(),
                locator.getInstanceId(),
                locator.getNamespaceId(),
                locator.getGroup(),
                locator.getDataId());
    }

    private InfrastructureConnectionVO restoreRecord(
            InfrastructureConnectionSnapshotRecord row) {
        // The safe verification columns are the durable conclusion and win
        // over the values captured inside record_json at staging time.
        return codec.decodeRecord(row.getRecordJson()).toBuilder()
                .connectivityStatus(row.getConnectivityStatus())
                .reasonCode(row.getReasonCode())
                .lastVerifiedAt(instant(row.getLastVerifiedAt()))
                .latencyMs(row.getLatencyMs())
                .verificationOrigin(row.getVerificationOrigin())
                .verificationReusableUntil(instant(row.getVerificationReusableUntil()))
                // 健康结论同样只存在于派生列（record_json 里没有），必须在这里投影。
                // 标签不落库，由文案层从动作码现算——文案改版无需重刷历史快照。
                .healthState(row.getHealthState())
                .healthReasonCode(row.getHealthReasonCode())
                .healthReasonText(row.getHealthReasonText())
                .healthNextAction(row.getHealthNextAction())
                .healthNextActionLabel(
                        InfrastructureHealthNarrative.nextActionLabel(row.getHealthNextAction()))
                .build();
    }

    private SourceLocator toLocator(InfrastructureConnectionSnapshotRecord row) {
        // 75 轮：connection_source_key 列自 2.0.53 第八轮起落库 canonical key
        //（资源目录 JOIN 键空间）。SourceLocator.connectionSourceKey 的消费语义
        // 仍是旧摘要键（requireSource 校验/验证历史/secret 授权日志都以它为键），
        // 这里用行五坐标重算旧摘要——否则重启/列表缓存过期后 requireSource
        // 以旧摘要口径重算必不等（恒 400「连接定位信息无效」，产线 13:15 实证）。
        // 落库列保持 canonical 不动，JOIN 不受影响。
        String legacySourceKey = InfrastructureSourceKeyDigest.digest(
                row.getRegionId(), row.getInstanceId(), row.getNamespaceId(),
                row.getConfigGroup(), row.getDataId());
        return new SourceLocator(
                row.getConnectionId(),
                legacySourceKey,
                row.getRegionId(),
                row.getInstanceId(),
                row.getInstanceName(),
                row.getNamespaceId(),
                row.getNamespaceName(),
                row.getConfigGroup(),
                row.getDataId(),
                row.getConfigFormat(),
                row.getCategory(),
                row.getProductType());
    }

    private void deleteCandidateQuietly(Long snapshotId) {
        if (snapshotId == null) {
            return;
        }
        try {
            transactionTemplate.execute(status -> {
                mapper.deleteBuildingSnapshot(snapshotId);
                return null;
            });
        } catch (RuntimeException cleanupFailure) {
            log.warn("Failed to delete building infrastructure snapshot {}",
                    snapshotId, cleanupFailure);
        }
    }

    private String sourceStateStatus(InfrastructureConnectionSourceStatusVO status) {
        if (!status.isConfigured()) {
            return STATE_NOT_CONFIGURED;
        }
        return status.isAvailable() ? STATE_SUCCESS : STATE_FAILED;
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte item : hash) {
                hex.append(Character.forDigit((item >> 4) & 0xF, 16));
                hex.append(Character.forDigit(item & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(SOURCE_STATE_REJECTED);
        }
    }

    private static LocalDateTime local(Instant instant, LocalDateTime fallback) {
        return instant == null
                ? fallback : LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
    }

    private static Instant instant(LocalDateTime time) {
        return time == null ? null : time.atZone(ZoneId.systemDefault()).toInstant();
    }
}
