package io.github.dengmeiluan.infra.host.audit;

import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * starter 审计 SPI（{@code InfrastructureAuditLogger}）的独立宿主实现：写 QuoteHub 主库
 * {@code sys_audit_log}，与主站审计查询页面同一张表、同一套字段口径。
 *
 * <p><b>为什么不复用主站的 {@code AuditLogService}</b>：本服务是独立进程，不引 QuoteHub
 * 的代码（主站后续会移除 starter 依赖）。这里用 JdbcTemplate 直插，字段映射与截断规则
 * 逐项对齐主站适配器 {@code QuoteHubInfrastructureAuditLogger}：</p>
 * <ul>
 *   <li>{@code status}：成功 1 / 失败 0（与主站一致）；</li>
 *   <li>{@code action} 截断 64、{@code resource} 截断 128、{@code errorMsg} 截断 64——
 *       这三条来自主站产线事故（{@code sys_audit_log.resource} 实际 varchar(128)，
 *       超长会稳定触发 Data truncation，审计整条丢失）；</li>
 *   <li>另外按本机实时表结构（{@code sys_audit_log}：username/module 64、method 16、
 *       url 256、error_msg 512）做防御性截断，宁可截断也不让一行审计写不进去；</li>
 *   <li>{@code ip} 不写：WebSocket 与定时任务没有可信的 request 上下文，写一个假 IP
 *       比留空更糟；{@code create_time} 走库默认值。</li>
 * </ul>
 *
 * <p><b>异常只 WARN</b>：审计是旁路，不能让「审计表暂时不可写」把连接中心的操作一起打断。
 * 但也不能静默——每次失败打一行 WARN 带 SQL 错误摘要（不含业务数据、不含凭据）。</p>
 */
@Component
public class QuoteHubInfrastructureAuditLogger implements InfrastructureAuditLogger {

    private static final Logger log = LoggerFactory.getLogger(QuoteHubInfrastructureAuditLogger.class);

    /** 与 QuoteHub {@code SysAuditLogMapper.xml#insert} 同一列集合，create_time 交给库默认值。 */
    private static final String INSERT_SQL =
            "INSERT INTO sys_audit_log(user_id, username, module, action, resource, method, url, status, error_msg) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final int ACTION_MAX = 64;
    private static final int RESOURCE_MAX = 128;
    private static final int ERROR_MSG_MAX = 64;
    private static final int USERNAME_MAX = 64;
    private static final int MODULE_MAX = 64;
    private static final int METHOD_MAX = 16;
    private static final int URL_MAX = 256;

    private final JdbcTemplate jdbcTemplate;

    public QuoteHubInfrastructureAuditLogger(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void audit(InfraAuditEvent event) {
        if (event == null) {
            return;
        }
        try {
            jdbcTemplate.update(INSERT_SQL,
                    event.getUserId(),
                    clip(event.getUsername(), USERNAME_MAX),
                    clip(event.getModule(), MODULE_MAX),
                    clip(event.getAction(), ACTION_MAX),
                    clip(event.getResource(), RESOURCE_MAX),
                    clip(event.getMethod(), METHOD_MAX),
                    clip(event.getUrl(), URL_MAX),
                    event.isSuccess() ? 1 : 0,
                    clip(event.getErrorMsg(), ERROR_MSG_MAX));
        } catch (RuntimeException persistenceFailure) {
            log.warn("[QuoteHubInfraHost] 审计落库失败（不影响业务）: module={}, action={}, reason={}: {}",
                    event.getModule(), clip(event.getAction(), ACTION_MAX),
                    persistenceFailure.getClass().getSimpleName(), persistenceFailure.getMessage());
        }
    }

    /**
     * 防御性截断：null 原样返回（保留「未提供」语义，不要写成空串），
     * 超长按列宽裁剪（见类注释的产线事故）。
     */
    private static String clip(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}
