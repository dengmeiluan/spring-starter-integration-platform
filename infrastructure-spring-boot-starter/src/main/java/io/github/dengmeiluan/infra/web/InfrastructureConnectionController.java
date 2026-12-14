package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.audit.BridgingInfrastructureAuditLogger;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureExportRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureSecretCopyRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureSecretRevealRequest;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureDbxConfigExporter;
import io.github.dengmeiluan.infra.core.InfrastructureBatchExportService;
import io.github.dengmeiluan.infra.core.InfrastructureSuggestFacade;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionRelationService;
import io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService;
import io.github.dengmeiluan.infra.export.ProductionExportGuard;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;
import io.github.dengmeiluan.infra.vo.InfrastructureVerificationHistoryResultVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import io.github.dengmeiluan.infra.vo.RedisKeyProbeRequestVO;
import io.github.dengmeiluan.infra.vo.RedisKeyProbeResultVO;
import org.springframework.http.CacheControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/infrastructure/connections")
public class InfrastructureConnectionController {

    private final InfrastructureConnectionService service;
    private final ObjectMapper objectMapper;
    private final InfrastructureBatchExportService batchExportService;
    private final InfrastructureRedisKeyProbeService redisKeyProbeService;
    private final InfrastructureSecurityContext securityContext;
    private final InfrastructureSuggestFacade suggestService;
    /** 连接→资源/配置反查读侧（波14 P0-1/P0-2，同源坐标 join 判据）。 */
    private final InfrastructureConnectionRelationService relationService;
    /** 生产导出守卫与 OAuth 票据（2026-11-24）：软注入，核心未装配时按「未开启」处理。 */
    private ProductionExportGuard exportGuard;
    private ConnectionExportAuthorizationService exportAuthorizationService;
    /** 可选审计记录器（生产 dbx-config 导出留痕；软注入保持旧构造器兼容）。 */
    private InfrastructureAuditLogger auditLogger;
    /** 统一安全审计服务（DBX 导出 IP 白名单拒绝留痕；软注入保持旧构造器兼容）。 */
    private InfraSecurityAuditService securityAuditService;

    public InfrastructureConnectionController(
            InfrastructureConnectionService service,
            ObjectMapper objectMapper,
            InfrastructureBatchExportService batchExportService,
            InfrastructureRedisKeyProbeService redisKeyProbeService,
            InfrastructureSecurityContext securityContext,
            InfrastructureSuggestFacade suggestService,
            InfrastructureConnectionRelationService relationService) {
        this.service = service;
        this.objectMapper = objectMapper;
        this.batchExportService = batchExportService;
        this.redisKeyProbeService = redisKeyProbeService;
        this.securityContext = securityContext;
        this.suggestService = suggestService;
        this.relationService = relationService;
    }

    /** 软注入（判例同 MCP invoker）：单元测试手工构造控制器时不装配 → 生产行按未开启拒绝。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProductionExportGateway(ProductionExportGuard exportGuard,
                                           ConnectionExportAuthorizationService exportAuthorizationService) {
        this.exportGuard = exportGuard;
        this.exportAuthorizationService = exportAuthorizationService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAuditLogger(InfrastructureAuditLogger auditLogger) {
        this.auditLogger = auditLogger;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSecurityAuditService(InfraSecurityAuditService securityAuditService) {
        this.securityAuditService = securityAuditService;
    }

    /**
     * facet 值域 suggest：用中文值反查维度与原值，支撑命令面板「敲值不敲 key」。
     *
     * <p>与 resource-locator 的 {@code /suggest} 不同——那个补全资源名（搜对象），
     * 这个补全筛选条件（搜条件），且数据源是连接快照的 facet 物化表，
     * 故落在 connections 控制器下、走 {@code infra:connection:view}。
     */
    @GetMapping("/suggest-facets")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<List<InfrastructureSuggestVO>>> suggestFacets(
            @RequestParam("q") String keyword,
            @RequestParam(value = "limit", required = false, defaultValue = "8") int limit) {
        return noStore(Result.ok(suggestService.suggestFacets(keyword, limit)));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<InfrastructureConnectionListVO>> list(InfrastructureConnectionQuery query) {
        return noStore(Result.ok(service.list(query)));
    }

    /**
     * POST 双轨（2026-09-04 用户点名 URL 过长是设计问题）：筛选维度×值集合增长
     * 会逼近 URL 长度边界，POST body 无此限制。GET 保留兼容旧调用方，语义一致。
     */
    @PostMapping
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<InfrastructureConnectionListVO>> listByPost(
            @RequestBody InfrastructureConnectionQuery query) {
        return noStore(Result.ok(service.list(query)));
    }

    /**
     * 实例视图（2026-11-25）：按 (productType, instanceId) 去重后的物理实例列表，
     * 每个实例带其下全部连接配置条目（records）。
     *
     * <p>与 {@code GET /connections} 的关系：同一份快照、同一 view 权限，只换分组口径。
     * 未标注 instanceId 的行不合并——每行独立成组并标 {@code unassigned=true}，
     * 宁可见到多行「（未标注实例）」，也不把互不相干的条目折进一个假实例。</p>
     */
    @GetMapping("/instances")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<InfrastructureConnectionInstanceListVO>> instances(
            InfrastructureConnectionInstanceQuery query,
            @RequestParam Map<String, String> allParams) {
        // @JsonAnySetter 只作用于 JSON body；GET query 的未知参数根本不过 Jackson，
        // 会被 Spring 静默忽略（2026-11-25 生产实测：bogusField=1 仍返回 200 + 全量数据）。
        // 拼错/以为存在但未实现的筛选若被静默忽略，调用方会拿全量当「筛选后」——必须报错。
        rejectUnknownInstanceParams(allParams);
        return noStore(Result.ok(service.listInstances(query)));
    }

    private static final java.util.Set<String> INSTANCE_QUERY_PARAMS = new java.util.HashSet<String>(
            java.util.Arrays.asList("productTypes", "environments", "keyword", "pageNum", "pageSize"));

    /**
     * 数组参数的两种合法写法都要放行：axios 1.x 默认序列化成 {@code productTypes[]=A}，
     * 此时 Spring 的 {@code @RequestParam Map} 会把键名保留为 {@code "productTypes[]"}。
     * 只认裸名会把**前端自己的筛选请求**判成非法参数（2026-11-25 用 axios.getUri 实测）。
     */
    private static final java.util.Set<String> INSTANCE_ARRAY_PARAMS = new java.util.HashSet<String>(
            java.util.Arrays.asList("productTypes[]", "environments[]"));

    private static void rejectUnknownInstanceParams(Map<String, String> allParams) {
        if (allParams == null) {
            return;
        }
        for (String name : allParams.keySet()) {
            if (!INSTANCE_QUERY_PARAMS.contains(name) && !INSTANCE_ARRAY_PARAMS.contains(name)) {
                // 走既有 INVALID_REQUEST 域码（400 + errorCode），与绑定异常同一出口；
                // 不直接抛 IllegalArgumentException（无 handler → 500）。
                throw new io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException(
                        io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode.INVALID_REQUEST);
            }
        }
    }

    /**
     * 一键导出 DBX 可直导的连接配置（2026-11-24）。
     *
     * <p>产物是 DBX 原生 {@code {format:"dbx-config"}} 载荷：连接中心去重后的物理连接 +
     * 环境标签进了名称；显式生产环境打 read_only/is_production 三件套；未标环境按只读兜底
     * 但不冒充生产。<b>文件永不含密码</b>（password 恒空、save_password=false）。
     * 端点不可见/泛称产品（RDS/POLARDB）/RabbitMQ 缺管理端口等一律进 skipped 并说明理由。
     *
     * <h3>生产行授权（2026-11-24 用户点名）</h3>
     * 载荷含生产/未标环境行时，必须二选一：
     * <ul>
     *   <li>控制台 OAuth 票据（{@code X-Infra-Export-Token}，超管 + 允许网段换取的
     *       一次性 120s token）；</li>
     *   <li>机器 RSA 签名（{@code X-Infra-Export-*} 头，公钥由
     *       {@code POST /dbx-config/partners} 签发）。</li>
     * </ul>
     * 两者都没有 → 403 并列出缺哪一层；{@code ?scope=non-production} 始终可用，
     * 只导出测试域行，被省略的生产行数写在 {@code omittedProduction}。
     */
    /** 兼容既有 3 参直接调用方（测试/内部调用），委托到 4 参真端点。 */
    public ResponseEntity<?> dbxConfig(
            String scope,
            String exportToken,
            jakarta.servlet.http.HttpServletRequest request) throws Exception {
        return dbxConfig(scope, exportToken, null, request);
    }

    @GetMapping("/dbx-config")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<?> dbxConfig(
            @RequestParam(value = "scope", required = false, defaultValue = "all") String scope,
            @RequestHeader(value = "X-Infra-Export-Token", required = false) String exportToken,
            @RequestParam(value = "encryptForKeyId", required = false) String encryptForKeyId,
            jakarta.servlet.http.HttpServletRequest request) throws Exception {
        InfraUser currentUser = securityContext.currentUser();
        TrustedClientIpResolver.ResolvedClientIp resolvedIp = resolveExportClientIp(request);
        String clientIp = resolvedIp.getClientIp();
        boolean nonProductionOnly = "non-production".equalsIgnoreCase(scope);
        String payloadScope = nonProductionOnly ? "non-production" : "all";
        if (!nonProductionOnly
                && exportGuard != null
                && exportGuard.isIpAllowlistEnforced()
                && !exportGuard.isIpAllowed(clientIp)) {
            boolean spoof = exportGuard.isSpoofSuspected(resolvedIp);
            String resource = "scope=" + payloadScope + ",ip=" + safeAuditToken(clientIp);
            auditDbxIpDenial(currentUser, !nonProductionOnly, resource, request, resolvedIp, spoof);
            java.util.Set<String> permissions = currentUser == null
                    ? java.util.Collections.<String>emptySet() : currentUser.getPermissions();
            return dbxIpDeniedResponse(exportGuard.requirements(permissions, clientIp));
        }

        List<InfrastructureConnectionVO> all = new ArrayList<>();
        long total = 0;
        for (int pageNum = 1; pageNum <= 50; pageNum++) {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setPageNum(pageNum);
            query.setPageSize(200);
            InfrastructureConnectionListVO page = service.list(query);
            if (page == null || page.getRecords() == null || page.getRecords().isEmpty()) {
                break;
            }
            all.addAll(page.getRecords());
            total = Math.max(total, page.getTotal());
            if (all.size() >= total) {
                break;
            }
        }
        List<InfrastructureConnectionVO> exportRows = new ArrayList<>();
        int omittedProduction = 0;
        for (InfrastructureConnectionVO row : all) {
            if (io.github.dengmeiluan.infra.core.EnvironmentDomains.isTestEnvironment(row.getEnvironment())) {
                exportRows.add(row);
            } else {
                omittedProduction++;
            }
        }
        boolean productionIncluded = false;
        String normalizedEncryptKeyId = encryptForKeyId == null || encryptForKeyId.trim().isEmpty()
                ? null : encryptForKeyId.trim();

        if (!nonProductionOnly && omittedProduction > 0) {
            java.util.Set<String> permissions = currentUser == null
                    ? java.util.Collections.<String>emptySet() : currentUser.getPermissions();
            String reason = null;
            boolean allowed = false;
            if (exportAuthorizationService != null && exportGuard != null) {
                // 先重验「当下仍具备条件」：票据是 120s 的，配置翻转（关闭/移出网段/撤权）
                // 必须立刻生效，不能因为手里有旧票据就继续导出。
                ProductionExportGuard.Decision current = exportGuard.evaluate(permissions, clientIp);
                if (!current.allowed) {
                    auditDbxExport(currentUser, true, false, current.reason,
                            "scope=" + payloadScope + ",ip=" + safeAuditToken(clientIp));
                    return productionExportDenied(current.reason,
                            exportGuard.requirements(permissions, clientIp));
                }
                // P2-3：在消耗一次性 OAuth exportToken 之前先校验 encryptForKeyId 已登记，
                // 避免 keyId 拼错时白白烧掉一次性票据（前提是调用方已过权限+网段闸门，防未授权枚举）。
                if (normalizedEncryptKeyId != null && !exportGuard.hasTrustedPartnerKey(normalizedEncryptKeyId)) {
                    auditDbxExport(currentUser, true, false, "PARTNER_KEY_NOT_FOUND",
                            "scope=" + payloadScope + ",keyId=" + safeAuditToken(normalizedEncryptKeyId)
                                    + ",ip=" + safeAuditToken(clientIp));
                    return partnerKeyNotFoundResponse("未找到已登记的机器公钥：" + normalizedEncryptKeyId);
                }
                if (exportToken != null && !exportToken.trim().isEmpty()
                        && exportAuthorizationService.consumeRestTicket(exportToken, currentUser, clientIp)) {
                    allowed = true;
                } else if (hasSignatureHeaders(request)) {
                    ProductionExportGuard.Decision decision = exportGuard.evaluateSigned(
                            permissions, clientIp, headerMap(request), "GET",
                            pathAndQuery(request), new byte[0]);
                    allowed = decision.allowed;
                    reason = decision.reason;
                } else {
                    ProductionExportGuard.Decision decision = exportGuard.evaluate(permissions, clientIp);
                    reason = decision.allowed ? "EXPORT_TICKET_REQUIRED" : decision.reason;
                    if ("EXPORT_TICKET_REQUIRED".equals(reason)) {
                        Map<String, Object> requirements = exportGuard.requirements(permissions, clientIp);
                        requirements.put("ticketProvided", false);
                        auditDbxExport(currentUser, true, false, reason,
                                "scope=" + payloadScope + ",ip=" + safeAuditToken(clientIp));
                        return productionExportDenied(reason, requirements);
                    }
                }
            } else {
                reason = ProductionExportGuard.REASON_DISABLED;
            }
            if (!allowed) {
                auditDbxExport(currentUser, true, false, reason,
                        "scope=" + payloadScope + ",ip=" + safeAuditToken(clientIp));
                return productionExportDenied(reason,
                        exportGuard == null ? java.util.Collections.<String, Object>emptyMap()
                                : exportGuard.requirements(permissions, clientIp));
            }
            exportRows = all;
            omittedProduction = 0;
            productionIncluded = true;
        } else if (!nonProductionOnly) {
            exportRows = all;
        }
        String note = omittedProduction > 0
                ? "本次导出仅含测试域连接：另有 " + omittedProduction
                + " 条生产/未标环境连接未导出（需要时由超级管理员授权生产导出）"
                : null;
        InfrastructureDbxConfigExporter.ExportResult exported =
                InfrastructureDbxConfigExporter.export(exportRows, null);
        Map<String, Object> payload = io.github.dengmeiluan.infra.export.DbxExportPayloads.payload(
                exported, payloadScope, omittedProduction, note);
        byte[] body = objectMapper.writeValueAsBytes(payload);

        boolean encrypted = false;
        if (normalizedEncryptKeyId != null) {
            if (exportGuard == null) {
                auditDbxExport(currentUser, productionIncluded, false, ProductionExportGuard.REASON_DISABLED,
                        "scope=" + payloadScope + ",keyId=" + safeAuditToken(normalizedEncryptKeyId)
                                + ",ip=" + safeAuditToken(clientIp));
                return productionExportDenied(ProductionExportGuard.REASON_DISABLED,
                        java.util.Collections.<String, Object>emptyMap());
            }
            try {
                Map<String, Object> envelope = exportGuard.encryptForPartner(normalizedEncryptKeyId, body);
                body = objectMapper.writeValueAsBytes(envelope);
                encrypted = true;
            } catch (ProductionExportGuard.PartnerKeyNotFoundException ex) {
                auditDbxExport(currentUser, productionIncluded, false, "PARTNER_KEY_NOT_FOUND",
                        "scope=" + payloadScope + ",keyId=" + safeAuditToken(normalizedEncryptKeyId)
                                + ",ip=" + safeAuditToken(clientIp));
                return partnerKeyNotFoundResponse(ex.getMessage());
            }
        }

        auditDbxExport(currentUser, productionIncluded, true, null,
                "scope=" + payloadScope
                        + ",connections=" + exported.getConnections().size()
                        + ",omittedProduction=" + omittedProduction
                        + ",encrypted=" + encrypted
                        + (encrypted ? ",keyId=" + safeAuditToken(normalizedEncryptKeyId) : "")
                        + ",ip=" + safeAuditToken(clientIp));

        ResponseEntity.BodyBuilder responseBuilder = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        encrypted ? "attachment; filename=\"dbx-connections.enc.json\""
                                : "attachment; filename=\"dbx-connections.json\"")
                .header("X-Infra-Export-Scope", payloadScope)
                .header("X-Infra-Export-Omitted-Production", String.valueOf(omittedProduction));
        if (encrypted) {
            responseBuilder.header("X-Infra-Export-Encrypted", "true");
            responseBuilder.header("X-Infra-Export-Key-Id", normalizedEncryptKeyId);
        }
        return responseBuilder
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(body);
    }

    private void auditDbxExport(InfraUser user, boolean production, boolean success,
                                String errorMsg, String resource) {
        if (auditLogger == null) {
            return;
        }
        try {
            auditLogger.audit(InfraAuditEvent.builder()
                    .module("infrastructure")
                    .action(production ? "DBX_PRODUCTION_EXPORT" : "DBX_NON_PRODUCTION_EXPORT")
                    .userId(user == null ? null : user.getId())
                    .username(user == null ? null : user.getUsername())
                    .method("GET")
                    .url("/api/infrastructure/connections/dbx-config")
                    .success(success)
                    .errorMsg(errorMsg)
                    .resource(resource)
                    .build());
        } catch (RuntimeException ignored) {
            // 审计落盘异常不得破坏导出响应
        }
    }

    private ResponseEntity<Map<String, Object>> partnerKeyNotFoundResponse(String message) {
        Map<String, Object> err = new java.util.LinkedHashMap<>();
        err.put("code", "PARTNER_KEY_NOT_FOUND");
        err.put("message", message);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore())
                .body(err);
    }

    private static String safeAuditToken(String value) {
        if (value == null) {
            return "-";
        }
        String sanitized = value.replaceAll("[\\r\\n\\t,; ]+", "_").trim();
        if (sanitized.isEmpty()) {
            return "-";
        }
        return sanitized.length() > 64 ? sanitized.substring(0, 64) : sanitized;
    }

    private TrustedClientIpResolver.ResolvedClientIp resolveExportClientIp(
            jakarta.servlet.http.HttpServletRequest request) {
        if (exportGuard != null) {
            return exportGuard.resolveClientIp(request);
        }
        return TrustedClientIpResolver.directOnly().resolve(request);
    }

    /** 统一委托 {@link ProductionExportGuard#resolveClientIp} 抗伪造来源 IP 解析。 */
    private String exportClientIp(jakarta.servlet.http.HttpServletRequest request) {
        return resolveExportClientIp(request).getClientIp();
    }

    private void auditDbxIpDenial(InfraUser user,
                                  boolean production,
                                  String resource,
                                  jakarta.servlet.http.HttpServletRequest request,
                                  TrustedClientIpResolver.ResolvedClientIp resolvedIp,
                                  boolean spoof) {
        if (securityAuditService != null) {
            try {
                String userId = user == null || user.getId() == null ? null : String.valueOf(user.getId());
                String username = user == null ? null : user.getUsername();
                securityAuditService.recordGuardDenial(
                        InfraSecurityAuditRecord.CHANNEL_UI,
                        InfraSecurityAuditRecord.ACTOR_HUMAN,
                        userId,
                        username,
                        InfraSecurityAuditRecord.DOMAIN_DBX_EXPORT,
                        "infrastructure-export",
                        production ? "DBX_PRODUCTION_EXPORT" : "DBX_NON_PRODUCTION_EXPORT",
                        resource,
                        null,
                        InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED,
                        InfraSecurityAuditRecord.RISK_HIGH,
                        "DBX 导出来源 IP 未授权",
                        request,
                        resolvedIp,
                        spoof);
            } catch (RuntimeException ignored) {
                // 审计落盘异常不得阻断安全拒绝响应
            }
            auditDbxExportDelegateOnly(user, production, false,
                    InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED, resource);
        } else {
            auditDbxExport(user, production, false,
                    InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED, resource);
        }
    }

    private void auditDbxExportDelegateOnly(InfraUser user, boolean production, boolean success,
                                            String errorMsg, String resource) {
        InfrastructureAuditLogger target = auditLogger;
        if (target instanceof BridgingInfrastructureAuditLogger) {
            target = ((BridgingInfrastructureAuditLogger) target).getDelegate();
        } else if (target instanceof BridgingInfrastructureAuditLogger.BridgingNoOp) {
            target = ((BridgingInfrastructureAuditLogger.BridgingNoOp) target).getDelegate();
        }
        if (target == null) {
            return;
        }
        try {
            target.audit(InfraAuditEvent.builder()
                    .module("infrastructure")
                    .action(production ? "DBX_PRODUCTION_EXPORT" : "DBX_NON_PRODUCTION_EXPORT")
                    .userId(user == null ? null : user.getId())
                    .username(user == null ? null : user.getUsername())
                    .method("GET")
                    .url("/api/infrastructure/connections/dbx-config")
                    .success(success)
                    .errorMsg(errorMsg)
                    .resource(resource)
                    .build());
        } catch (RuntimeException ignored) {
            // 审计落盘异常不得破坏导出响应
        }
    }

    private ResponseEntity<Map<String, Object>> dbxIpDeniedResponse(Map<String, Object> requirements) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("code", InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED);
        body.put("errorCode", InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED);
        body.put("message", "含生产连接的 DBX 导出仅限已登记生产服务器 IP 调用，可改用 scope=non-production 仅导出测试环境连接");
        body.put("requirements", requirements);
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore())
                .body(body);
    }

    private boolean hasSignatureHeaders(jakarta.servlet.http.HttpServletRequest request) {
        return request != null && request.getHeader(ProductionExportGuard.HEADER_SIGNATURE) != null;
    }

    private Map<String, String> headerMap(jakarta.servlet.http.HttpServletRequest request) {
        Map<String, String> headers = new java.util.LinkedHashMap<>();
        if (request == null) {
            return headers;
        }
        for (String name : new String[]{ProductionExportGuard.HEADER_KEY,
                ProductionExportGuard.HEADER_TIMESTAMP, ProductionExportGuard.HEADER_NONCE,
                ProductionExportGuard.HEADER_SIGNATURE}) {
            String value = request.getHeader(name);
            if (value != null) {
                headers.put(name, value);
            }
        }
        return headers;
    }

    private String pathAndQuery(jakarta.servlet.http.HttpServletRequest request) {
        if (request == null) {
            return "/";
        }
        String query = request.getQueryString();
        return request.getRequestURI() + (query == null || query.isEmpty() ? "" : "?" + query);
    }

    private ResponseEntity<Map<String, Object>> productionExportDenied(
            String reason, Map<String, Object> requirements) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("code", reason == null ? ProductionExportGuard.REASON_DISABLED : reason);
        body.put("message", "生产导出需要授权：超级管理员权限 + 允许网段 + OAuth 票据或机器 RSA 签名；"
                + "也可用 scope=non-production 仅导出测试域连接");
        body.put("requirements", requirements);
        return ResponseEntity.status(403)
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(body);
    }

    @PostMapping("/refresh")
    // 2.0.51：refresh 触发全量发现+快照轮转+验证，属服务级重动作——从 view 收紧为
    // 专属 refresh 权限（宿主仅授超级管理员），普通查看者不可触发。
    @PreAuthorize("hasAuthority('infra:connection:view') and hasAuthority('infra:connection:refresh')")
    public ResponseEntity<Result<InfrastructureConnectionListVO>> refresh(
            @RequestBody InfrastructureConnectionQuery query) {
        return noStore(Result.ok(service.refresh(query)));
    }

    @GetMapping("/{connectionId}/verification-history")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<InfrastructureVerificationHistoryResultVO>>
            verificationHistory(@PathVariable String connectionId) {
        return noStore(Result.ok(service.verificationHistory(connectionId)));
    }

    /**
     * 2026-11-22 波14 P0-1 连接→资源反查：该连接同源坐标（source_key=dataId join，
     * relatedConnections:1841 的对称逆向）下的活跃资源精简行 + 位置计数。
     *
     * <p><b>契约</b>：null=反查不可得（无资源域权限/查询异常，前端不渲染）；
     * 空集=同源坐标下确实没有资源行；连接不存在→400「连接不存在或已过期」。
     * 非内容级引用分析——业务配置内容里引用连接坐标的深度分析不在本端点语义内
     * （判据与边界见 {@link InfrastructureConnectionRelationService}）。</p>
     */
    @GetMapping("/{connectionId}/related-resources")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<InfrastructureConnectionRelatedResourcesVO>>
            relatedResources(@PathVariable String connectionId,
                             @RequestParam(name = "limit", defaultValue = "200") int limit) {
        // 2026-12-01 用户实报「点关联资源非常卡顿」：SQL 端直接 LIMIT 下推（relatedResourcesPage），
        // 避免单条 4 万行连接把全量对象物化进内存再截取；默认 200、上限 500，截断时再精确 COUNT。
        int bounded = Math.min(Math.max(limit, 1), 500);
        InfrastructureConnectionRelatedResourcesVO page =
                relationService.relatedResourcesPage(connectionId, bounded);
        return noStore(Result.ok(page));
    }

    /**
     * 2026-11-22 波14 P0-2 连接→配置坐标反查：「这条连接的定义/同源配置文件」
     * （namespaceId/group/dataId，PUBLISHED 快照强类型列）。
     *
     * <p><b>契约</b>：null=反查不可得（查询异常）；空集=确实没有配置坐标来源
     * （dataId 全空的连接）；连接不存在→400「连接不存在或已过期」。</p>
     */
    @GetMapping("/{connectionId}/related-configs")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<List<InfrastructureConnectionRelatedConfigVO>>>
            relatedConfigs(@PathVariable String connectionId) {
        return noStore(Result.ok(relationService.relatedConfigs(connectionId)));
    }

    @PostMapping("/{connectionId}/secret/reveal")
    @PreAuthorize("hasAuthority('infra:connection:config')")
    public ResponseEntity<Result<InfrastructureSecretVO>> reveal(
            @PathVariable String connectionId,
            @Valid @RequestBody InfrastructureSecretRevealRequest request) {
        return noStore(Result.ok(service.reveal(connectionId, request.getField())));
    }

    @PostMapping("/{connectionId}/secret/copy")
    @PreAuthorize("hasAuthority('infra:connection:config')")
    public ResponseEntity<Result<InfrastructureSecretVO>> copy(
            @PathVariable String connectionId,
            @Valid @RequestBody InfrastructureSecretCopyRequest request) {
        return noStore(Result.ok(service.copy(connectionId, request.getFormat())));
    }

    @PostMapping("/{connectionId}/redis-key/probe")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<RedisKeyProbeResultVO>> probeRedisKey(
            @PathVariable String connectionId,
            @Valid @RequestBody RedisKeyProbeRequestVO request) {
        return noStore(Result.ok(redisKeyProbeService.probe(
                connectionId, request.getKey()).toVO()));
    }

    @PostMapping("/{connectionId}/template-preview")
    @PreAuthorize("hasAuthority('infra:connection:config')")
    public org.springframework.http.ResponseEntity<Result<
            io.github.dengmeiluan.infra.vo.InfrastructureExportTemplatePreviewVO>> previewTemplate(
            @PathVariable String connectionId,
            @Valid @RequestBody io.github.dengmeiluan.infra.dto.InfrastructureConnectionTemplatePreviewRequest request) {
        InfraUser user = securityContext.currentUser();
        return noStore(Result.ok(batchExportService.previewTemplate(
                connectionId, request.getSnapshotVersion(),
                request.getTemplateKey(), user)));
    }

    @PostMapping(value = "/export", produces = "application/zip")
    @PreAuthorize("hasAuthority('infra:connection:config')")
    public void export(
            @Valid @RequestBody InfrastructureExportRequest request,
            HttpServletResponse response) {
        InfraUser user = securityContext.currentUser();
        batchExportService.export(request, response, user);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Result<Void>> handleAccessDenied() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .body(Result.fail(403, "权限不足"));
    }

    private <T> ResponseEntity<Result<T>> noStore(Result<T> body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .body(body);
    }
}
