package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceConfig;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 事实表→检索投影同事务维护（规格 D2）：reconcile 落 infra_resource_logical_group
 * 的同一事务内整行重写 infra_resource_search_doc。调用方必须已在写事实表的同一事务内
 * （REQUIRED 加入外务），禁止 REQUIRES_NEW——投影漂移的根源就是脱离事实事务；
 * 未覆盖的漂移由启动对账（InfrastructureLogicalGroupBootstrapChecker 行数判异→删后全量重灌）兜底。
 *
 * <p>拼接口径（search_text/display_name/environments）与 V5 存量初始化
 * （infra-schema-pg/V5__search_doc_projection.sql 的 concat_ws/coalesce/string_to_array）
 * 逐字一致——V5 首装一次性，此后以此为准；改动必须双写。口径锁：InfraSearchDocMaintainerTest。</p>
 *
 * <p>2.0.0：memory-search-enabled 开关移除——投影是唯一检索路径，维护链无条件装配。
 * 事务注解均显式指定 infrastructureTransactionManager（starter 历史上未配套事务
 * 管理器，注解静默落宿主 @Primary 的 MySQL 管理器致 PG 语句全部 autocommit，
 * 详见 rebuildProjection javadoc 的事故记录）。</p>
 */
@Component
public class InfraSearchDocMaintainer {

    /** 单批 upsert 行数（对齐 InfrastructureLogicalGroupMaintenanceService.IDENTITY_BATCH 的 IN 上限保护）。 */
    static final int UPSERT_BATCH = 500;

    private final InfrastructureResourceSearchDocMapper docMapper;

    public InfraSearchDocMaintainer(InfrastructureResourceSearchDocMapper docMapper) {
        if (docMapper == null) {
            throw new IllegalArgumentException("Search doc mapper is required");
        }
        this.docMapper = docMapper;
    }

    /** 同事务批量 upsert 投影（REQUIRED：reconcile 事务内加入；对账重灌直调时自起事务）。
     *  每批新分配列表（不 clear 复用）：upsertBatch 收到的列表不随后续批变更。 */
    @Transactional(transactionManager = InfrastructureDataSourceConfig.TRANSACTION_MANAGER_BEAN,
            propagation = Propagation.REQUIRED)
    public void upsertResourceDocs(InfrastructureCatalogOrigin origin,
            Iterable<InfrastructureResourceLogicalGroup> groups) {
        if (origin == null || groups == null) {
            return;
        }
        List<InfrastructureResourceSearchDoc> batch = new ArrayList<>();
        for (InfrastructureResourceLogicalGroup g : groups) {
            batch.add(toDoc(origin, g));
            if (batch.size() >= UPSERT_BATCH) {
                docMapper.upsertBatch(batch);
                batch = new ArrayList<>();
            }
        }
        if (!batch.isEmpty()) {
            docMapper.upsertBatch(batch);
        }
    }

    /** 同事务按 identity 清投影：组在事实表被删除时投影必须同步消失（孤儿 doc 会漂移计数触发对账）。
     *  null/空串脏值在分批前过滤（deleteByIdentities 非空契约 + in () 非法 SQL 防御）。 */
    @Transactional(transactionManager = InfrastructureDataSourceConfig.TRANSACTION_MANAGER_BEAN,
            propagation = Propagation.REQUIRED)
    public void deleteResourceDocs(InfrastructureCatalogOrigin origin, Iterable<String> identities) {
        if (origin == null || identities == null) {
            return;
        }
        List<String> batch = new ArrayList<>();
        for (String identity : identities) {
            if (identity != null && !identity.isEmpty()) {
                batch.add(identity);
            }
            if (batch.size() >= UPSERT_BATCH) {
                docMapper.deleteByIdentities(origin, batch);
                batch = new ArrayList<>();
            }
        }
        if (!batch.isEmpty()) {
            docMapper.deleteByIdentities(origin, batch);
        }
    }

    /**
     * 全量重灌投影（启动对账专用，规格 D2）：单事务内 deleteByOrigin + set-based
     * rebuildFromGroups（INSERT…SELECT 口径与 V5 逐字一致），两条 SQL 原子提交消除
     * 读侧中间空窗；83 万行级组表不再拉全量行到 Java 逐行 toDoc（无界载入）。
     * 增量 reconcile 仍走 upsertResourceDocs（组数量小，逐行口径与 SQL 口径已由
     * InfraSearchDocMaintainerTest 锁定一致）。
     *
     * <p>2.0.0 修正（事务落地）：注解显式指定 infrastructureTransactionManager——
     * starter 历史上未配套事务管理器，本注解曾静默落到宿主 @Primary（MySQL）
     * 管理器，PG mapper 实际全部 autocommit：DELETE 先提交、INSERT 被连接级 5s
     * statement_timeout 掐断后无法回滚，投影表被清空（2026-08-19 本地实测
     * docRows 58328→0）。首句 SET LOCAL 120s 豁免维护语句（仅本事务生效，
     * 检索语句仍受连接级 5s 保护——最小特权）。</p>
     */
    @Transactional(transactionManager = InfrastructureDataSourceConfig.TRANSACTION_MANAGER_BEAN,
            propagation = Propagation.REQUIRED)
    public void rebuildProjection(InfrastructureCatalogOrigin origin) {
        if (origin == null) {
            return;
        }
        docMapper.setMaintenanceStatementTimeout();
        docMapper.deleteByOrigin(origin);
        docMapper.rebuildFromGroups(origin);
    }

    @Transactional(transactionManager = InfrastructureDataSourceConfig.TRANSACTION_MANAGER_BEAN,
            propagation = Propagation.REQUIRED)
    public void refreshSourceCounts(InfrastructureCatalogOrigin origin) {
        if (origin != null) {
            docMapper.refreshSourceCountsFromGroups(origin);
        }
    }

    static InfrastructureResourceSearchDoc toDoc(InfrastructureCatalogOrigin origin,
            InfrastructureResourceLogicalGroup g) {
        InfrastructureResourceSearchDoc doc = new InfrastructureResourceSearchDoc();
        doc.setCatalogOrigin(origin);
        doc.setLogicalIdentity(g.getLogicalIdentity());
        doc.setSearchText(buildResourceSearchText(g));
        doc.setNameExact(displayOf(g));
        doc.setProductType(g.getProductType());
        doc.setResourceType(g.getResourceType());
        doc.setEnvironments(splitEnvironments(g.getEnvironments()));
        doc.setStructureStatus(g.getStructureStatus());
        doc.setParentPath(g.getParentPathSample());
        doc.setActive(Boolean.TRUE);
        doc.setDisplayName(displayOf(g));
        doc.setMemberCount(g.getMemberCount());
        if (g.getSourceCount() != null) {
            doc.setSourceCount(g.getSourceCount());
        }
        doc.setInstanceCount(g.getInstanceCount());
        doc.setPhysicalShardCount(g.getPhysicalShardCount());
        doc.setShardPattern(g.getShardPattern());
        doc.setLastSeenAt(g.getLastSeenAt());
        return doc;
    }

    /** 拼接口径与 V5 存量初始化逐字一致——改动必须双写（V5 首装一次性，此后以此为准）。 */
    static String buildResourceSearchText(InfrastructureResourceLogicalGroup g) {
        return joinNonBlank(g.getResourceName(), g.getLogicalResourceName(), g.getParentPathSample());
    }

    static String displayOf(InfrastructureResourceLogicalGroup g) {
        return g.getLogicalResourceName() != null && !g.getLogicalResourceName().isEmpty()
                ? g.getLogicalResourceName() : g.getResourceName();
    }

    static String[] splitEnvironments(String csv) {
        if (csv == null || csv.isEmpty()) {
            return new String[0];
        }
        return Arrays.stream(csv.replace(" ", "").split(","))
                .filter(s -> !s.isEmpty()).toArray(String[]::new);
    }

    private static String joinNonBlank(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(p);
            }
        }
        return sb.toString();
    }
}
