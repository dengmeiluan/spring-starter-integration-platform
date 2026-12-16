package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceResolver;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 配置发布的 starter 内部审计（2026-11-21 配置写路径；同日写侧闭环扩为**双写**）。
 *
 * <p>两本账并存，各司其职：
 * <ul>
 *   <li><b>既有 INTERNAL SPI 账</b>（{@link InfrastructureAuditLogger}，形态照
 *       {@link InfrastructureConnectionAuditService#recordHandoff}）：独立 INTERNAL 事件、
 *       resource 摘要式——兼容宿主审计链，继续写、一行不动；</li>
 *   <li><b>starter 内置 JDBC 账</b>（{@link JdbcConfigPublishAuditStore}，表
 *       {@code infra_config_publish_audit}，2026-11-21 新增）：控制台「发布记录」面板的
 *       可查询数据源——数据面 /history 的 srcUser 回填的是**服务账号**，看不到「console 上
 *       是谁点的发布」；内置账从 {@link InfrastructureSecurityContext} 取 console 操作人，
 *       把这笔账留在 starter 自己手里。</li>
 * </ul>
 *
 * <p>两条铁令不变：审计失败被吞（**发布决策**必须留下，但审计持久化故障不得影响业务
 * 结果回传）；配置原文绝不能进任何审计串/审计表（发布的内容可能就是新口令本身，复制
 * 一份等于把配置内容外泄一份——内置表只落 MD5 摘要）。
 */
@Service
public class InfrastructureConfigPublishAuditService {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureConfigPublishAuditService.class);

    /**
     * 审计操作类型（2026-11-21 波10 DELETE 链）：{@value OP_TYPE_PUBLISH}=发布、
     * {@value OP_TYPE_DELETE}=删除、{@value OP_TYPE_ROLLBACK}=回滚（2026-11-22 一键回滚）。
     *
     * <p><b>为什么没有 CREATE/UPDATE 细分</b>：发布链虽有 CREATE 哨兵
     * （{@code baseMd5=CREATE}），但那是**调用方声明**而非远端事实，且守卫失败路径
     * （public 红线 / 生产拒 / 参数缺失）发生在哨兵解析**之前**——强行三值会让
     * 「失败的 CREATE」「失败的 UPDATE」在这些节点不可判定，只能再引入第四个值。
     * 「首次 or 更新」要看数据面事实时，Nacos /history 的 opType（I/U/D）比 starter
     * 审计的调用方声明更可信。二值先落，列已就位，未来需要细分时 ALTER 补值即可。
     *
     * <p><b>ROLLBACK 扩值是安全扩枚举</b>（2026-11-22）：op_type 列 VARCHAR(16)、无
     * CHECK 约束，读取面全部**透传/兜底**而没有枚举拒绝链——ROW_MAPPER 只对 NULL/空
     * 兜底 PUBLISH，其余原样透传；REST 出参按行透传。回滚是「覆盖写」性质独立的第三种
     * 写动作（内容源=数据面 history 而非调用方），混进 PUBLISH 聚合会让「谁把配置改回
     * 旧版了」在流水里不可见，扩第三值。
     */
    public static final String OP_TYPE_PUBLISH = "PUBLISH";
    public static final String OP_TYPE_DELETE = "DELETE";
    public static final String OP_TYPE_ROLLBACK = "ROLLBACK";

    private final InfrastructureAuditLogger auditLogger;
    /** console 操作人来源；缺失（宿主未提供且非独立模式）时 operator 记 null（诚实保留）。 */
    private final InfrastructureSecurityContext securityContext;
    /** 内置 JDBC 账；无宿主 DataSource（纯读宿主/独立演示）时只写 SPI 账。 */
    private final JdbcConfigPublishAuditStore jdbcStore;
    /** 保证同一毫秒内连续写入的两条审计记录时间戳严格单调递增，避免 ORDER BY at_ms DESC 顺序漂移。 */
    private final AtomicLong lastAuditEpochMs = new AtomicLong(0L);

    @Autowired
    public InfrastructureConfigPublishAuditService(
            InfrastructureAuditLogger auditLogger,
            Optional<InfrastructureSecurityContext> securityContext,
            BeanFactory beanFactory,
            ObjectProvider<DataSource> dataSources) {
        this.auditLogger = auditLogger;
        this.securityContext = securityContext.orElse(null);
        DataSource target = InfrastructureDataSourceResolver.resolveInfraDataSource(beanFactory, dataSources);
        this.jdbcStore = target != null ? createStoreQuietly(target) : null;
    }

    /** 兼容纯单测直传 Optional<DataSource> 的构造入口。 */
    public InfrastructureConfigPublishAuditService(
            InfrastructureAuditLogger auditLogger,
            Optional<InfrastructureSecurityContext> securityContext,
            Optional<DataSource> dataSource) {
        this.auditLogger = auditLogger;
        this.securityContext = securityContext.orElse(null);
        this.jdbcStore = dataSource.isPresent() ? createStoreQuietly(dataSource.get()) : null;
    }

    /** 建表失败不阻断启动：内置账是增强，SPI 账仍在（JdbcMcpCallAuditStore 降级判例同款）。 */
    private static JdbcConfigPublishAuditStore createStoreQuietly(DataSource dataSource) {
        try {
            return new JdbcConfigPublishAuditStore(dataSource);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 配置发布内置审计表不可用（只写 SPI 账；可参照"
                    + " JdbcConfigPublishAuditStore.CREATE_TABLE_SQL 自行建表）。原因：{}", ex.getMessage());
            return null;
        }
    }

    /**
     * 记一次发布决策（成功与失败都记；双写）。兼容形态：操作类型恒
     * {@link #OP_TYPE_PUBLISH}——新调用方（含删除链）应走带 opType 的重载。
     *
     * @param namespaceId 命名空间（坐标短值，直接进审计串）
     * @param group       分组（同上）
     * @param dataId      Data ID——可能很长且带敏感字面（如库名），SPI 账走 SHA-256 摘要、
     *                    内置账存原文（面板按 dataId 过滤需要，列宽 256）
     * @param contentMd5  发布**成功**时新内容的 MD5 摘要（32 hex）；失败时 null。
     *                    只有摘要——原文绝不进任何账
     * @param success     发布是否成功
     * @param errorMsg    失败原因短码（如 PUBLISH_CONFLICT）；成功时传 null
     */
    public void recordPublish(String namespaceId,
                              String group,
                              String dataId,
                              String contentMd5,
                              boolean success,
                              String errorMsg) {
        recordPublish(namespaceId, group, dataId, contentMd5, success, errorMsg, OP_TYPE_PUBLISH);
    }

    /**
     * 记一次配置写决策（发布或删除，2026-11-21 波10 DELETE 链起支持 opType；双写）。
     *
     * @param opType 操作类型：{@link #OP_TYPE_PUBLISH} / {@link #OP_TYPE_DELETE}——
     *               SPI 账的 action/url 与内置账的 op_type 列都按它区分
     *               （删配置是高危操作，混进「发布」聚合里会被稀释看不见）
     */
    public void recordPublish(String namespaceId,
                              String group,
                              String dataId,
                              String contentMd5,
                              boolean success,
                              String errorMsg,
                              String opType) {
        writeSpiAudit(namespaceId, group, dataId, success, errorMsg, opType);
        writeInternalStore(namespaceId, group, dataId, contentMd5, success, errorMsg, opType);
    }

    private void writeSpiAudit(String namespaceId, String group, String dataId,
                               boolean success, String errorMsg, String opType) {
        boolean delete = OP_TYPE_DELETE.equals(opType);
        boolean rollback = OP_TYPE_ROLLBACK.equals(opType);
        String resource = (rollback ? "config-rollback" : delete ? "config-delete" : "config-publish")
                + " ns=" + clip(namespaceId, 64)
                + " group=" + clip(group, 64)
                + " dataId=" + digest(dataId);
        InfraAuditEvent.Builder event = InfraAuditEvent.builder()
                .module("基础设施")
                .action(rollback ? "CONFIG_ROLLBACK" : delete ? "CONFIG_DELETE" : "CONFIG_PUBLISH")
                .method("INTERNAL")
                .url("/api/infrastructure/config-center/"
                        + (rollback ? "rollback" : delete ? "delete" : "publish"))
                .success(success)
                .resource(resource);
        if (!success) {
            event.errorMsg(clip(errorMsg, 64));
        }
        try {
            auditLogger.audit(event.build());
        } catch (RuntimeException ignored) {
            // 审计持久化失败不得把发布内容带进异常路径，也不得影响业务结果回传
        }
    }

    private void writeInternalStore(String namespaceId, String group, String dataId,
                                    String contentMd5, boolean success, String errorMsg, String opType) {
        if (jdbcStore == null) {
            return;
        }
        try {
            long nowMs = lastAuditEpochMs.updateAndGet(prev -> Math.max(System.currentTimeMillis(), prev + 1L));
            jdbcStore.append(new JdbcConfigPublishAuditStore.PublishAuditRecord(
                    nowMs, namespaceId, group, dataId,
                    contentMd5, currentOperator(), success, errorMsg,
                    opType == null ? OP_TYPE_PUBLISH : opType));
        } catch (RuntimeException ex) {
            // 内置账写失败只留 debug 线索：SPI 账已记，发布结果不受影响
            log.debug("[Infrastructure] 配置发布内置审计写入失败：{}", ex.getMessage());
        }
    }

    /** 是否有内置 JDBC 账（无 DataSource 的宿主为 false——查询面据此如实报「不可用」）。 */
    public boolean hasInternalStore() {
        return jdbcStore != null;
    }

    /**
     * 发布记录查询（内置账；控制台「发布记录」面板）。无内置账（无 DataSource）时返回
     * 空列表——调用方据空列表如实呈现「无记录」，不伪造。
     */
    public List<JdbcConfigPublishAuditStore.PublishAuditRecord> listPublishAudit(
            String namespaceId, String group, String dataId, int limit, int offset) {
        if (jdbcStore == null) {
            return Collections.emptyList();
        }
        try {
            return jdbcStore.list(namespaceId, group, dataId, limit, offset);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 配置发布审计查询失败：{}", ex.getMessage());
            return Collections.emptyList();
        }
    }

    /** console 操作人（MCP 面调用时可能无 HTTP 用户上下文——null 诚实保留）。 */
    private String currentOperator() {
        try {
            InfraUser user = securityContext == null ? null : securityContext.currentUser();
            return user == null ? null : user.getUsername();
        } catch (RuntimeException ex) {
            // 安全上下文异常不进发布链路
            return null;
        }
    }

    private String clip(String value, int length) {
        if (value == null) {
            return "";
        }
        String safe = value.replaceAll("[^A-Za-z0-9._-]", "_");
        return safe.length() <= length ? safe : safe.substring(0, length);
    }

    private String digest(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(
                    (value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(12);
            for (int index = 0; index < 6; index++) {
                result.append(String.format("%02x", bytes[index] & 0xff));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    /*
     * 摘要口径说明（2026-11-21 兵蚁 P3-2）：本 INTERNAL 账用 SHA-256 前 6 字节（48bit，
     * 审计定位用途足够，十万级条目碰撞 ~1e-5 且不构成安全边界——只用于人工对账）。
     * 它与 HTTP 切面的 digestKeyword（HMAC + 长度标注）是**两种口径**：跨账对账时
     * 同一 dataId 会呈现两种摘要形态，「对不上」≠「被篡改」。统一两者的成本大于
     * 收益（两条账的消费方与检索键不同），此处点明防后人误判。
     */
}
