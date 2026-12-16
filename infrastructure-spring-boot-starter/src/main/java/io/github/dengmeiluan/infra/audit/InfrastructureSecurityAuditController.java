package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.stereotype.Controller;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一基础设施安全审计查询与导出 REST 控制器（{@code /api/infrastructure/audit}）。
 *
 * <p>使用 {@code @Controller} stereotype 以兼容 Spring Framework 6.2 的 MVC 映射发现，
 * 同时从 starter 组件扫描中排除，由 {@link InfrastructureSecurityAuditAutoConfiguration}
 * 显式注册为 {@code @Bean}，避免测试切片扫描时越过自动配置门控。</p>
 *
 * <p><b>RBAC 收口（fail-closed）</b>：
 * <ul>
 *   <li>{@code /summary} 仅允许持有 {@code infra:mcp:overview} 的全量审计视图权限访问；</li>
 *   <li>{@code /events} 与 {@code /export.csv} 持有 {@code infra:mcp:overview} 可跨主体查询/导出；
 *       若仅持有 {@code infra:connection:view}（无 {@code infra:mcp:overview}），严格限定为
 *       {@code actorName == currentUser.getUsername()}，无当前用户或用户名为空时一律 403 拒绝。</li>
 * </ul>
 * </p>
 */
@RequestMapping("/api/infrastructure/audit")
@ResponseBody
@Controller("infrastructureSecurityAuditController")
public class InfrastructureSecurityAuditController {

    private static final String PERM_OVERVIEW = "infra:mcp:overview";
    private static final String PERM_CONNECTION_VIEW = "infra:connection:view";

    private static final DateTimeFormatter EXPORT_TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final InfraSecurityAuditService auditService;
    private final InfrastructureSecurityContext securityContext;

    public InfrastructureSecurityAuditController(InfraSecurityAuditService auditService,
                                                 InfrastructureSecurityContext securityContext) {
        this.auditService = auditService;
        this.securityContext = securityContext;
    }

    @GetMapping("/events")
    @PreAuthorize("hasAuthority('infra:mcp:overview') or hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<Map<String, Object>>> events(
            @RequestParam(value = "pageNum", required = false, defaultValue = "1") int pageNum,
            @RequestParam(value = "pageSize", required = false, defaultValue = "50") int pageSize,
            @RequestParam(value = "channel", required = false) String channel,
            @RequestParam(value = "actorType", required = false) String actorType,
            @RequestParam(value = "domain", required = false) String domain,
            @RequestParam(value = "outcome", required = false) String outcome,
            @RequestParam(value = "riskLevel", required = false) String riskLevel,
            @RequestParam(value = "environment", required = false) String environment,
            @RequestParam(value = "actor", required = false) String actor,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "guardOnly", required = false, defaultValue = "false") boolean guardOnly,
            @RequestParam(value = "guardTriggered", required = false) String guardTriggered,
            @RequestParam(value = "xffSpoofOnly", required = false, defaultValue = "false") boolean xffSpoofOnly,
            @RequestParam(value = "from", required = false) Long from,
            @RequestParam(value = "to", required = false) Long to) {
        String selfActor = resolveSelfActorOrNullForOverview();
        InfraSecurityAuditFilter filter = buildFilter(pageNum, pageSize, channel, actorType, domain, outcome,
                riskLevel, environment, selfActor == null ? actor : null, keyword, guardOnly,
                guardTriggered, xffSpoofOnly, from, to);
        if (selfActor != null) {
            filter.setExactActorName(selfActor);
        }
        List<InfraSecurityAuditRecord> records = filterSelfDefenseInDepth(auditService.query(filter), selfActor);
        long total = auditService.count(filter);
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>(records.size());
        for (InfraSecurityAuditRecord record : records) {
            rows.add(record.toMap());
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("records", rows);
        body.put("total", Long.valueOf(total));
        body.put("pageNum", Integer.valueOf(filter.normalizedPageNum()));
        body.put("pageSize", Integer.valueOf(filter.normalizedPageSize()));
        body.put("scope", selfActor == null ? "all" : "self");
        body.put("source", auditService.source());
        body.put("durable", Boolean.valueOf(auditService.isDurable()));
        body.put("retentionDays", Integer.valueOf(auditService.retentionDays()));
        body.put("hmacEnabled", Boolean.valueOf(auditService.isHmacEnabled()));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.ok(body));
    }

    /** 兼容既有 13 参直接 Java 调用方。 */
    public ResponseEntity<Result<Map<String, Object>>> events(
            int pageNum, int pageSize, String channel, String actorType, String domain,
            String outcome, String riskLevel, String environment, String actor, String keyword,
            boolean guardOnly, Long from, Long to) {
        return events(pageNum, pageSize, channel, actorType, domain, outcome, riskLevel,
                environment, actor, keyword, guardOnly, null, false, from, to);
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAuthority('infra:mcp:overview')")
    public ResponseEntity<Result<Map<String, Object>>> summary(
            @RequestParam(value = "from", required = false) Long from,
            @RequestParam(value = "to", required = false) Long to) {
        InfraUser user = currentUserOrThrow();
        if (!user.hasPermission(PERM_OVERVIEW)) {
            throw new AccessDeniedException("需要 infra:mcp:overview 权限才能查看全局安全审计汇总");
        }
        InfraSecurityAuditSummary s = auditService.summary(from, to);
        Map<String, Object> body = s.toMap(
                auditService.isHmacEnabled(),
                auditService.isDurable(),
                auditService.source(),
                auditService.retentionDays());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.ok(body));
    }

    @GetMapping(value = "/export.csv", produces = "text/csv;charset=UTF-8")
    @PreAuthorize("hasAuthority('infra:mcp:overview') or hasAuthority('infra:connection:view')")
    public ResponseEntity<byte[]> exportCsv(
            @RequestParam(value = "channel", required = false) String channel,
            @RequestParam(value = "actorType", required = false) String actorType,
            @RequestParam(value = "domain", required = false) String domain,
            @RequestParam(value = "outcome", required = false) String outcome,
            @RequestParam(value = "riskLevel", required = false) String riskLevel,
            @RequestParam(value = "environment", required = false) String environment,
            @RequestParam(value = "actor", required = false) String actor,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "guardOnly", required = false, defaultValue = "false") boolean guardOnly,
            @RequestParam(value = "guardTriggered", required = false) String guardTriggered,
            @RequestParam(value = "xffSpoofOnly", required = false, defaultValue = "false") boolean xffSpoofOnly,
            @RequestParam(value = "from", required = false) Long from,
            @RequestParam(value = "to", required = false) Long to,
            @RequestParam(value = "limit", required = false, defaultValue = "2000") int limit) {
        String selfActor = resolveSelfActorOrNullForOverview();
        InfraSecurityAuditFilter filter = buildFilter(1, InfraSecurityAuditFilter.MAX_PAGE_SIZE,
                channel, actorType, domain, outcome, riskLevel, environment, selfActor == null ? actor : null,
                keyword, guardOnly, guardTriggered, xffSpoofOnly, from, to);
        if (selfActor != null) {
            filter.setExactActorName(selfActor);
        }
        int boundedLimit = Math.max(1, Math.min(5000, limit));
        long total = auditService.count(filter);
        List<InfraSecurityAuditRecord> rows = filterSelfDefenseInDepth(
                auditService.queryForExport(filter, boundedLimit), selfActor);
        byte[] csv = InfraSecurityAuditCsv.render(rows).getBytes(StandardCharsets.UTF_8);
        String fileName = "infra-security-audit-" + EXPORT_TS.format(Instant.now()) + ".csv";

        recordExportEvent(rows.size(), total, channel, actorType, domain, outcome, riskLevel, guardOnly,
                guardTriggered, xffSpoofOnly, selfActor == null ? "all" : "self");

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Content-Disposition", "attachment; filename=\"" + fileName + "\"")
                .header("X-Infra-Audit-Export-Schema", InfraSecurityAuditCsv.SCHEMA_VERSION)
                .header("X-Infra-Audit-Export-Rows", String.valueOf(rows.size()))
                .header("X-Infra-Audit-Export-Total", String.valueOf(total))
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(csv);
    }

    /** 兼容既有 12 参直接 Java 调用方。 */
    public ResponseEntity<byte[]> exportCsv(
            String channel, String actorType, String domain, String outcome,
            String riskLevel, String environment, String actor, String keyword,
            boolean guardOnly, Long from, Long to, int limit) {
        return exportCsv(channel, actorType, domain, outcome, riskLevel, environment,
                actor, keyword, guardOnly, null, false, from, to, limit);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Result<Void>> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .cacheControl(CacheControl.noStore())
                .body(Result.fail(403, ex.getMessage() == null ? "无权访问安全审计接口" : ex.getMessage()));
    }

    /**
     * 校验调用者权限：
     * - 无用户或无安全上下文：fail-closed 抛 AccessDeniedException；
     * - 持有 infra:mcp:overview：返回 null，表示放行跨主体查询/导出；
     * - 仅持有 infra:connection:view：返回当前用户名（非空），强制锁定 actorName == currentUser.getUsername()；
     * - 其余一律抛 AccessDeniedException。
     */
    private String resolveSelfActorOrNullForOverview() {
        InfraUser user = currentUserOrThrow();
        if (user.hasPermission(PERM_OVERVIEW)) {
            return null;
        }
        if (user.hasPermission(PERM_CONNECTION_VIEW)) {
            String username = user.getUsername() == null ? null : user.getUsername().trim();
            if (username == null || username.isEmpty()) {
                throw new AccessDeniedException("当前登录态缺少用户名，拒绝访问安全审计记录");
            }
            return username;
        }
        throw new AccessDeniedException("无权查看或导出安全审计记录");
    }

    private InfraUser currentUserOrThrow() {
        InfraUser user = securityContext == null ? null : securityContext.currentUser();
        if (user == null) {
            throw new AccessDeniedException("未认证或缺少安全上下文，拒绝访问安全审计接口");
        }
        return user;
    }

    private static List<InfraSecurityAuditRecord> filterSelfDefenseInDepth(List<InfraSecurityAuditRecord> rows,
                                                                           String selfActor) {
        if (selfActor == null || rows == null || rows.isEmpty()) {
            return rows;
        }
        List<InfraSecurityAuditRecord> filtered = new ArrayList<InfraSecurityAuditRecord>(rows.size());
        for (InfraSecurityAuditRecord r : rows) {
            if (r != null && (selfActor.equals(r.getActorName()) || selfActor.equals(r.getActorOwner()))) {
                filtered.add(r);
            }
        }
        return filtered;
    }

    private void recordExportEvent(int exportedRows, long totalMatched, String channel, String actorType,
                                   String domain, String outcome, String riskLevel, boolean guardOnly,
                                   String guardTriggered, boolean xffSpoofOnly, String scope) {
        try {
            InfraUser user = securityContext == null ? null : securityContext.currentUser();
            String resource = "rows=" + exportedRows + ";total=" + totalMatched + ";scope=" + scope
                    + (channel != null && !channel.isEmpty() ? ";channel=" + channel : "")
                    + (actorType != null && !actorType.isEmpty() ? ";actorType=" + actorType : "")
                    + (domain != null && !domain.isEmpty() ? ";domain=" + domain : "")
                    + (outcome != null && !outcome.isEmpty() ? ";outcome=" + outcome : "")
                    + (riskLevel != null && !riskLevel.isEmpty() ? ";risk=" + riskLevel : "")
                    + (guardOnly ? ";guardOnly=true" : "")
                    + (guardTriggered != null && !guardTriggered.isEmpty() ? ";guardTriggered=" + guardTriggered : "")
                    + (xffSpoofOnly ? ";xffSpoofOnly=true" : "");
            auditService.recordFromInfraEvent(InfraAuditEvent.builder()
                    .module("基础设施安全审计")
                    .action("SECURITY_AUDIT_EXPORT")
                    .userId(user == null ? null : user.getId())
                    .username(user == null ? "anonymous" : user.getUsername())
                    .method("GET")
                    .url("/api/infrastructure/audit/export.csv")
                    .success(true)
                    .resource(resource)
                    .build());
        } catch (RuntimeException ignored) {
            // 审计导出本身的留痕失败不影响 CSV 下载
        }
    }

    private static InfraSecurityAuditFilter buildFilter(int pageNum, int pageSize, String channel,
                                                        String actorType, String domain, String outcome,
                                                        String riskLevel, String environment, String actor,
                                                        String keyword, boolean guardOnly, String guardTriggered,
                                                        boolean xffSpoofOnly, Long from, Long to) {
        InfraSecurityAuditFilter filter = new InfraSecurityAuditFilter();
        filter.setPageNum(pageNum);
        filter.setPageSize(pageSize);
        filter.setChannel(channel);
        filter.setActorType(actorType);
        filter.setDomain(domain);
        filter.setOutcome(outcome);
        filter.setRiskLevel(riskLevel);
        filter.setEnvironment(environment);
        filter.setActor(actor);
        filter.setKeyword(keyword);
        filter.setGuardOnly(guardOnly);
        filter.setGuardTriggered(guardTriggered);
        filter.setXffSpoofOnly(xffSpoofOnly);
        filter.setFrom(from);
        filter.setTo(to);
        return filter;
    }
}
