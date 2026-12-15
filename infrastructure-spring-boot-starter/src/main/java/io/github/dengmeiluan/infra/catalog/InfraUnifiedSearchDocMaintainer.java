package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceConfig;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 统一搜索文档（V11 infra_unified_search_doc）的维护链——命令面板「一次输入搜三类对象」
 * 的写入侧。
 *
 * <p><b>为什么不并进 InfraSearchDocMaintainer</b>：那个类的契约是「**必须**与事实表
 * 同事务、**禁止** REQUIRES_NEW」——因为 infra_resource_search_doc 是资源列表的
 * 唯一读路径，投影与事实表漂移就等于界面数据是错的。本类的契约**恰好相反**：
 * 统一搜索文档是命令面板的**二级便利索引**，没有任何主干页面读它。两个相反的
 * 事务契约写在同一个类里，迟早有人照着隔壁方法的样子把本类的方法挂进主事务。
 * 分开放，并把理由写在这里。</p>
 *
 * <p><b>降级策略（Task 6 的教训在本表上的延伸）</b>：Task 6 发现 facet 重算挂在快照
 * 发布同事务里，一条坏 record_json 会把「搜索少一个候选项」放大成「控制台没有数据」。
 * 本表的失效放大方向必须一致地被掐断：所有维护入口都是 {@code ...Quietly} 形态，
 * 失败只记 warn 并返回 false，绝不向调用方抛。</p>
 *
 * <p><b>try/catch 必须在事务边界之外</b>——这是本类用 TransactionTemplate 而不是
 * {@code @Transactional} 的直接原因（也与 StoreImpl 的既有形态一致，见
 * InfrastructureDataSourceConfig 的 2.0.5 事故记录：{@code @Transactional} 会静默
 * 绑到宿主 @Primary 的 MySQL 管理器上，PG 语句全部 autocommit）。若把 catch 写在
 * 事务方法内部，PG 在语句失败后事务已进入 aborted 状态，后续提交照样炸——catch
 * 等于没写。这里 catch 包住整个 {@code transactionTemplate.execute}，语义才成立。</p>
 *
 * <p><b>调用时机：主事务提交之后</b>。三个入口都会自起事务（delete + 灌入原子提交，
 * 分区内无中间空窗）。代价是统一文档比主数据晚若干毫秒可见——对命令面板这是可
 * 接受的，对「发布失败整体回滚」那条主干链路则不可接受，故两者刻意不共事务。</p>
 *
 * <p>Java 8：无 {@code List.of} / {@code var}。</p>
 */
@Component
public class InfraUnifiedSearchDocMaintainer {

    private static final Logger log =
            LoggerFactory.getLogger(InfraUnifiedSearchDocMaintainer.class);

    /** object_type 取值域，与 V11 的 chk_infra_unified_search_doc_type 逐字一致。 */
    public static final String CONNECTION = "CONNECTION";
    public static final String RESOURCE = "RESOURCE";
    public static final String PLATFORM_LINK = "PLATFORM_LINK";
    public static final String CONFIG = "CONFIG";

    /** 单批 upsert 行数，对齐 InfraSearchDocMaintainer.UPSERT_BATCH。 */
    static final int UPSERT_BATCH = 500;

    private final InfrastructureUnifiedSearchDocMapper docMapper;
    private final TransactionTemplate transactionTemplate;
    /** Identities whose previous projection attempt failed and must be retried next refresh. */
    private final Set<String> dirtyConnectionIdentities =
            ConcurrentHashMap.newKeySet();

    public InfraUnifiedSearchDocMaintainer(
            InfrastructureUnifiedSearchDocMapper docMapper,
            // 按名注入 infra PG 事务模板：注入宿主 Boot 自动装配的模板会绑 @Primary
            // MySQL 管理器，PG 语句 autocommit，delete + 灌入不再原子（2.0.5 事故同款）。
            @Qualifier(InfrastructureDataSourceConfig.TRANSACTION_TEMPLATE_BEAN)
            TransactionTemplate transactionTemplate) {
        if (docMapper == null) {
            throw new IllegalArgumentException("Unified search doc mapper is required");
        }
        if (transactionTemplate == null) {
            throw new IllegalArgumentException("Transaction template is required");
        }
        this.docMapper = docMapper;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * 增量维护 CONNECTION 分区。入参是快照发布路径**已经读进内存**的那批记录
     * （StoreImpl.rewriteConnectionSearchDocs 的返回值），不再读连接事实表。
     *
     * <p>只读 record 的**强类型列**，从不碰 record_json——所以「一条坏 record_json」
     * 这个 Task 6 踩过的失效模式在本路径上根本不存在，而不只是被 catch 兜住。</p>
     *
     * @return true 表示分区已刷新；false 表示已降级跳过（命令面板暂看旧连接候选）
     */
    public boolean refreshConnectionDocsQuietly(
            List<InfrastructureConnectionSnapshotRecord> rows) {
        final List<InfrastructureUnifiedSearchDoc> docs = new ArrayList<InfrastructureUnifiedSearchDoc>();
        if (rows != null) {
            for (InfrastructureConnectionSnapshotRecord row : rows) {
                if (row != null && row.getConnectionId() != null) {
                    docs.add(toConnectionDoc(row));
                }
            }
        }
        return runQuietly(CONNECTION, new Runnable() {
            @Override
            public void run() {
                Set<String> currentKeys = new LinkedHashSet<String>();
                for (InfrastructureUnifiedSearchDoc doc : docs) {
                    currentKeys.add(doc.getObjectKey());
                }
                List<String> existing = docMapper.findObjectKeysByType(CONNECTION);
                for (int from = 0; from < docs.size(); from += UPSERT_BATCH) {
                    int to = Math.min(from + UPSERT_BATCH, docs.size());
                    // 非空契约：空集合会生成 VALUES 后悬空的非法 SQL。
                    docMapper.upsertBatch(new ArrayList<InfrastructureUnifiedSearchDoc>(
                            docs.subList(from, to)));
                }
                if (!dirtyConnectionIdentities.isEmpty()) {
                    // A failed batch is retried from the next full snapshot. The current
                    // input is authoritative, so identities no longer present are cleaned
                    // by the same diff below rather than retained forever.
                    dirtyConnectionIdentities.clear();
                }
                if (existing != null && !existing.isEmpty()) {
                    List<String> stale = new ArrayList<String>();
                    for (String existingKey : existing) {
                        if (!currentKeys.contains(existingKey)) {
                            stale.add(existingKey);
                        }
                    }
                    for (int from = 0; from < stale.size(); from += UPSERT_BATCH) {
                        int to = Math.min(from + UPSERT_BATCH, stale.size());
                        docMapper.deleteByObjectKeys(CONNECTION,
                                new ArrayList<String>(stale.subList(from, to)));
                    }
                }
            }
        }, docs);
    }

    /**
     * 重写 RESOURCE 分区（set-based，83 万行不进 Java）。
     * 首条 SET LOCAL 豁免语句超时：本重算是 83 万行 × BM25 索引维护，与 V5
     * rebuildProjection 同量级，实测会被连接级 5s statement_timeout 掐断。
     */
    public boolean refreshResourceDocsQuietly(final InfrastructureCatalogOrigin origin) {
        if (origin == null) {
            return false;
        }
        return runQuietly(RESOURCE, new Runnable() {
            @Override
            public void run() {
                docMapper.setMaintenanceStatementTimeout();
                docMapper.deleteByObjectType(RESOURCE);
                docMapper.rebuildResourceDocs(origin);
            }
        });
    }

    /**
     * 增量重写 RESOURCE 分区的一批 identity（2.0.218）。调用时机：资源对账主事务
     * **提交之后**（与全量重灌同一契约：次级索引晚若干毫秒可见，失败不外抛）。
     * 用 identity 过滤代替全分区 delete+重灌——对账每批只变几百个 identity，
     * 全量重灌在持续扫描期会让该分区反复进出空窗。
     */
    public boolean upsertResourceDocsQuietly(final InfrastructureCatalogOrigin origin,
                                             final List<String> identities) {
        if (origin == null || identities == null || identities.isEmpty()) {
            return true;
        }
        final List<String> all = new ArrayList<String>(identities);
        return runQuietly(RESOURCE, new Runnable() {
            @Override
            public void run() {
                for (int from = 0; from < all.size(); from += UPSERT_BATCH) {
                    int to = Math.min(from + UPSERT_BATCH, all.size());
                    docMapper.upsertResourceDocsByIdentities(
                            origin, new ArrayList<String>(all.subList(from, to)));
                }
            }
        });
    }

    /** 增量删除 RESOURCE 分区的一批 identity（与 upsert 成对；空集合=无操作）。 */
    public boolean deleteResourceDocsQuietly(final List<String> identities) {
        if (identities == null || identities.isEmpty()) {
            return true;
        }
        final List<String> all = new ArrayList<String>(identities);
        return runQuietly(RESOURCE, new Runnable() {
            @Override
            public void run() {
                for (int from = 0; from < all.size(); from += UPSERT_BATCH) {
                    int to = Math.min(from + UPSERT_BATCH, all.size());
                    docMapper.deleteResourceDocsByIdentities(
                            new ArrayList<String>(all.subList(from, to)));
                }
            }
        });
    }

    /** 重写 PLATFORM_LINK 分区（set-based；软删的链接同步消失）。 */
    public boolean refreshPlatformLinkDocsQuietly() {
        return runQuietly(PLATFORM_LINK, new Runnable() {
            @Override
            public void run() {
                docMapper.deleteByObjectType(PLATFORM_LINK);
                docMapper.rebuildPlatformLinkDocs();
            }
        });
    }

    /** Incremental projection from already masked config snapshots. */
    public boolean refreshConfigDocsQuietly(
            List<InfrastructureConfigSnapshotStore.SnapshotRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return true;
        }
        final List<InfrastructureUnifiedSearchDoc> docs = new ArrayList<>(rows.size());
        for (InfrastructureConfigSnapshotStore.SnapshotRow row : rows) {
            if (row != null) {
                docs.add(toConfigDoc(row));
            }
        }
        return runQuietly(CONFIG, new Runnable() {
            @Override
            public void run() {
                for (int from = 0; from < docs.size(); from += UPSERT_BATCH) {
                    int to = Math.min(from + UPSERT_BATCH, docs.size());
                    docMapper.upsertBatch(new ArrayList<>(docs.subList(from, to)));
                }
            }
        });
    }

    /** Remove configuration documents whose snapshot coordinates were deleted. */
    public boolean deleteConfigDocsQuietly(List<String> objectKeys) {
        if (objectKeys == null || objectKeys.isEmpty()) {
            return true;
        }
        final List<String> keys = new ArrayList<>(objectKeys);
        return runQuietly(CONFIG, new Runnable() {
            @Override
            public void run() {
                for (int from = 0; from < keys.size(); from += UPSERT_BATCH) {
                    int to = Math.min(from + UPSERT_BATCH, keys.size());
                    docMapper.deleteByObjectKeys(CONFIG,
                            new ArrayList<>(keys.subList(from, to)));
                }
            }
        });
    }

    /**
     * Repair a missing CONFIG partition without loading masked content into Java. The
     * INSERT...SELECT uses ON CONFLICT so simultaneous application instances converge.
     */
    public boolean backfillConfigDocsIfEmptyQuietly() {
        return backfillConfigDocsIfUnderpopulatedQuietly(1L);
    }

    /**
     * Repair a missing or underpopulated CONFIG partition (for example after an upgrade
     * where a single live config write raced ahead of startup backfill).
     */
    public boolean backfillConfigDocsIfUnderpopulatedQuietly(long minExpectedCount) {
        long threshold = Math.max(1L, minExpectedCount);
        try {
            Boolean rebuilt = transactionTemplate.execute(status -> {
                if (docMapper.countByObjectType(CONFIG) >= threshold) {
                    return Boolean.FALSE;
                }
                docMapper.setMaintenanceStatementTimeout();
                docMapper.rebuildConfigDocsFromSnapshots();
                return Boolean.TRUE;
            });
            return Boolean.TRUE.equals(rebuilt);
        } catch (RuntimeException failure) {
            log.warn("统一搜索文档 CONFIG 分区启动补齐失败，已降级跳过", failure);
            return false;
        }
    }

    /**
     * 事务边界 + 降级边界。catch 在 execute **之外**——写在里面等于没写
     * （PG 语句失败后事务已 aborted，提交照样炸）。
     */
    private boolean runQuietly(String objectType, final Runnable body) {
        return runQuietly(objectType, body, null);
    }

    private boolean runQuietly(String objectType, final Runnable body,
                               List<InfrastructureUnifiedSearchDoc> retryDocs) {
        try {
            transactionTemplate.execute(status -> {
                body.run();
                return null;
            });
            return true;
        } catch (RuntimeException failure) {
            // 刻意降级而非上抛：统一搜索文档是命令面板的二级索引，没有主干页面读它。
            // 让它的故障回滚快照发布 / 资源对账 / 链接保存，是把「命令面板少一类候选」
            // 放大成「主功能不可用」——失效放大方向反了（Task 6 同款判断）。
            log.warn("统一搜索文档 {} 分区刷新失败，已降级跳过；命令面板该分区暂看旧数据",
                    objectType, failure);
            if (CONNECTION.equals(objectType) && retryDocs != null) {
                for (InfrastructureUnifiedSearchDoc doc : retryDocs) {
                    if (doc != null && doc.getObjectKey() != null) {
                        dirtyConnectionIdentities.add(doc.getObjectKey());
                    }
                }
            }
            return false;
        }
    }

    /**
     * 连接 → 统一文档的单行投影。
     *
     * <p>title 取 dataId 剥配置后缀的显示名（与前端 connectionPrimaryName 同口径；
     * dataId 缺失回退 connection_id）——title 是命令面板的实际展示文本，此前直接放
     * connection_id 哈希（V5 对齐旧口径），用户看到的是「infra-849827f7b9…」裸哈希，
     * 观感与可用性双差（2026-09-01 用户拍板收口）。title 同时是 {@code ::pdb.literal}
     * 精确档列：展示名入库后「输入连接名 → 精确置顶」自然成立。召回不受影响
     * （走 search_text，connection_id 与显示名都在其中）。</p>
     *
     * <p>search_text 全部取强类型坐标列（不碰 record_json），口径与
     * StoreImpl.buildConnectionSearchText 对齐：连接 id 打头，后接产品/环境/实例/
     * 命名空间/分组/dataId/地域，再补 dataId 剥配置后缀的裸名（2026-08-31 实测：
     * 用户按连接名搜索输入的是「tdmysql_tx_spider_conn」这一裸形，而索引里的
     * dataId 带 .properties 后缀，BM25 分词 token 不相交——面板按名搜连接恒空）。
     * 剥后缀口径与前端 connectionPrimaryName 一致。</p>
     */
    static InfrastructureUnifiedSearchDoc toConnectionDoc(
            InfrastructureConnectionSnapshotRecord row) {
        InfrastructureUnifiedSearchDoc doc = new InfrastructureUnifiedSearchDoc();
        doc.setObjectType(CONNECTION);
        doc.setObjectKey(row.getConnectionId());
        final String dataId = row.getDataId();
        final String bareDataId = stripConfigSuffix(dataId);
        // 无后缀时裸名与 dataId 相同，不重复追加（joinNonBlank 会把两者都拼进去）
        final boolean bareDiffers = bareDataId != null && !bareDataId.isEmpty()
                && !bareDataId.equals(dataId == null ? "" : dataId.trim());
        doc.setTitle(bareDiffers ? bareDataId : row.getConnectionId());
        doc.setSubtitle(joinNonBlank(" · ", row.getProductType(),
                row.getInstanceName() != null && !row.getInstanceName().isEmpty()
                        ? row.getInstanceName() : row.getNamespaceName()));
        doc.setSearchText(joinNonBlank(" ", row.getConnectionId(), row.getProductType(),
                row.getEnvironment(), row.getInstanceName(), row.getNamespaceName(),
                row.getConfigGroup(), row.getDataId(),
                bareDiffers ? bareDataId : null, row.getRegionId()));
        doc.setEnvironment(row.getEnvironment());
        doc.setProductType(row.getProductType());
        // 仅连接有值（V11 定义）——「待处理」分组据此筛异常。
        doc.setHealthState(row.getHealthState());
        return doc;
    }

    static InfrastructureUnifiedSearchDoc toConfigDoc(
            InfrastructureConfigSnapshotStore.SnapshotRow row) {
        InfrastructureUnifiedSearchDoc doc = new InfrastructureUnifiedSearchDoc();
        doc.setObjectType(CONFIG);
        doc.setObjectKey(row.getNamespaceId() + "|" + row.getGroupName()
                + "|" + row.getDataId());
        doc.setTitle(row.getDataId());
        doc.setSubtitle(row.getNamespaceId() + " / " + row.getGroupName());
        doc.setSearchText(joinNonBlank(" ", row.getDataId(), row.getGroupName(),
                row.getNamespaceId(), row.getEnvironment(), row.getReferencedHosts(),
                row.getSearchText()));
        doc.setEnvironment(row.getEnvironment());
        doc.setNamespaceId(row.getNamespaceId());
        return doc;
    }

    /** dataId 剥配置文件后缀的裸名（与前端 connectionPrimaryName 同口径；无后缀原样返回）。 */
    static String stripConfigSuffix(String dataId) {
        final String[] suffixes = {".properties", ".yaml", ".yml", ".json", ".xml", ".txt"};
        final String value = dataId == null ? "" : dataId.trim();
        final String lowered = value.toLowerCase();
        for (String suffix : suffixes) {
            if (lowered.length() > suffix.length() && lowered.endsWith(suffix)) {
                return value.substring(0, value.length() - suffix.length());
            }
        }
        return value;
    }

    private static String joinNonBlank(String separator, String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(separator);
                }
                sb.append(p);
            }
        }
        // subtitle 可空（V11 NULL 允许）；全空时返回 null 而非空串，
        // 免得渲染层拿到一个空的「· 」分隔壳。
        return sb.length() == 0 ? null : sb.toString();
    }
}
