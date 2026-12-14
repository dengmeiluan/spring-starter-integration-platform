package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.dto.InfrastructureConsoleLinkRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceLiveSearchRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceNoteSaveRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceRefreshRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceVerifyRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureStaleRefreshRequest;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConsoleLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLiveSearchVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceNoteVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceOptionsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceRefreshVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceSuggestVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceVerifyVO;
import io.github.dengmeiluan.infra.vo.InfrastructureStaleRefreshVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.DigestUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/api/infrastructure/resource-locator")
public class InfrastructureResourceLocatorController {

    private static final String VIEW = "infra:resource-locator:view";
    /** ETag 指纹用；Vo 里有 Instant，findAndRegisterModules 兼容 JavaTime。 */
    private static final ObjectMapper CACHE_MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String CONFIG = "infra:resource-locator:config";

    private final InfrastructureResourceLocatorService service;
    private final InfrastructureAuditDigestService auditDigestService;
    private final InfrastructureResourceScanScheduler scanScheduler;
    private final InfrastructureAuditEnrichment auditEnrichment;
    /** 可空：仅用于在 /sources 暴露刷新策略（为什么数据不自动更新），不影响读写语义。 */
    private final io.github.dengmeiluan.infra.catalog.InfrastructureRefreshPolicyView refreshPolicyView;
    /** 2026-11-23：全量重扫单飞位——并发点击只允许一个扫描在跑。 */
    private final AtomicBoolean refreshAllInFlight = new AtomicBoolean(false);
    private final AtomicBoolean refreshStaleInFlight = new AtomicBoolean(false);
    /** 可选审计记录器与安全上下文（软注入保持既有构造器兼容）。 */
    private InfrastructureAuditLogger auditLogger;
    private InfrastructureSecurityContext securityContext;

    public InfrastructureResourceLocatorController(
            InfrastructureResourceLocatorService service,
            InfrastructureAuditDigestService auditDigestService,
            InfrastructureResourceScanScheduler scanScheduler,
            InfrastructureAuditEnrichment auditEnrichment) {
        this(service, auditDigestService, scanScheduler, auditEnrichment,
                (io.github.dengmeiluan.infra.catalog.InfrastructureRefreshPolicyView) null);
    }

    /** 4/5 参共用的赋值入口（refreshPolicyView 可空 → /sources 回 known=false）。 */
    public InfrastructureResourceLocatorController(
            InfrastructureResourceLocatorService service,
            InfrastructureAuditDigestService auditDigestService,
            InfrastructureResourceScanScheduler scanScheduler,
            InfrastructureAuditEnrichment auditEnrichment,
            io.github.dengmeiluan.infra.catalog.InfrastructureRefreshPolicyView refreshPolicyView) {
        this.service = service;
        this.auditDigestService = auditDigestService;
        this.scanScheduler = scanScheduler;
        this.auditEnrichment = auditEnrichment;
        this.refreshPolicyView = refreshPolicyView;
    }

    /**
     * 生产装配入口：单构造时 Spring 自选，多构造时**必须**显式标注，否则容器退回无参构造并启动失败
     * （2026-11-28 实测 19 个装配测试红）。策略视图用 ObjectProvider——部分装配测试只加载
     * controller 所在的 web 切片，catalog/config 包未必在扫描范围内，缺 bean 不该让整个 controller 起不来。
     */
    @org.springframework.beans.factory.annotation.Autowired
    public InfrastructureResourceLocatorController(
            InfrastructureResourceLocatorService service,
            InfrastructureAuditDigestService auditDigestService,
            InfrastructureResourceScanScheduler scanScheduler,
            InfrastructureAuditEnrichment auditEnrichment,
            org.springframework.beans.factory.ObjectProvider<
                    io.github.dengmeiluan.infra.catalog.InfrastructureRefreshPolicyView> refreshPolicyView) {
        this(service, auditDigestService, scanScheduler, auditEnrichment,
                refreshPolicyView == null ? null : refreshPolicyView.getIfAvailable());
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAuditLogger(InfrastructureAuditLogger auditLogger) {
        this.auditLogger = auditLogger;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSecurityContext(InfrastructureSecurityContext securityContext) {
        this.securityContext = securityContext;
    }

    @GetMapping("/options")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<InfrastructureResourceOptionsVO>> options(
            HttpServletRequest request,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        auditEnrichment.setResource("action=OPTIONS;status=STARTED");
        InfrastructureResourceOptionsVO result = service.options(accessScope());
        auditEnrichment.setResource("action=OPTIONS;status=SUCCESS");
        return cacheable(result, ifNoneMatch);
    }

    @GetMapping("/search")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<PageResult<InfrastructureResourceGroupVO>>> search(
            @Valid InfrastructureResourceQuery query,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "keyword", "matchMode", "environments", "productTypes", "resourceTypes",
                "structureStatuses", "parentPath", "pageNum", "pageSize", "cursor",
                "sourceIds", "locationHealth");
        return doSearch(query);
    }

    /**
     * POST 双轨（2026-09-04 用户点名 URL 过长是设计问题）：筛选值集合随维度增长
     * 会逼近 URL 长度边界（浏览器/中间件 8KB header 上限），POST body 无此限制。
     * GET 保留兼容历史链接与旧调用方；语义与 GET 完全一致。
     */
    @PostMapping("/search")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<PageResult<InfrastructureResourceGroupVO>>> searchByPost(
            @Valid @RequestBody InfrastructureResourceQuery query) {
        return doSearch(query);
    }

    private ResponseEntity<Result<PageResult<InfrastructureResourceGroupVO>>> doSearch(
            InfrastructureResourceQuery query) {
        String digest = auditDigestService.digestKeyword(query.getKeyword());
        String scope = ";environments=" + safeEnvironments(query.getEnvironments())
                + ";products=" + safeEnums(query.getProductTypes())
                + ";types=" + safeEnums(query.getResourceTypes());
        auditEnrichment.setResource("action=SEARCH;" + digest + scope + ";status=STARTED");
        PageResult<InfrastructureResourceGroupVO> result = service.search(query, accessScope());
        int count = result == null || result.getRecords() == null ? 0 : result.getRecords().size();
        auditEnrichment.setOutcomeCounts(count, count, 0, 0);
        auditEnrichment.setResource("action=SEARCH;" + digest + scope
                + ";candidateCount=" + count + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /**
     * 2026-11-22 suggest 结构化收窄：可选 environments/productTypes——建议与列表
     * 过滤态同构（前端把当前过滤传给建议请求）。校验语义与 /search 同款：非法环境
     * 值 400（服务层 requireEnvironments）、prod 门禁同语义、productTypes 绑定枚举
     * （非法值由 Spring 转换层 400，与 search GET 参数绑定一致）。两参全缺 = 行为
     * 零变化（向后兼容）。
     */
    @GetMapping("/suggest")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<List<InfrastructureResourceSuggestVO>>> suggest(
            @RequestParam String keyword,
            @RequestParam(defaultValue = "8") int limit,
            @RequestParam(required = false) List<String> environments,
            @RequestParam(required = false) List<InfrastructureProductType> productTypes,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "keyword", "limit", "environments", "productTypes");
        String digest = auditDigestService.digestKeyword(keyword);
        String scope = ";environments=" + safeEnvironments(environments)
                + ";products=" + safeEnums(productTypes);
        auditEnrichment.setResource("action=SUGGEST;" + digest + scope + ";status=STARTED");
        List<InfrastructureResourceSuggestVO> result = service.suggest(
                keyword, environments, productTypes, limit, accessScope());
        auditEnrichment.setResource("action=SUGGEST;" + digest + scope + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /**
     * 2026-11-22 V21：读资源 owner/备注标注。门禁与 detail 同族（view）；未标注资源
     * 返回全 null 字段 VO（不是 404）。/note 精确路径优先于 /{resourceKey} 的
     * path variable 匹配（Spring MVC 规则），两者共存无歧义。
     */
    @GetMapping("/note")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<InfrastructureResourceNoteVO>> getNote(
            @RequestParam String resourceKey,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request, "resourceKey");
        String digest = auditDigestService.digestKeyword(resourceKey);
        auditEnrichment.setResource("action=NOTE_GET;" + digest + ";status=STARTED");
        InfrastructureResourceNoteVO result = service.getNote(resourceKey, accessScope());
        auditEnrichment.setResource("action=NOTE_GET;" + digest + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /**
     * 2026-11-22 V21：写资源 owner/备注标注（upsert 整行覆盖；owner/note 均可空=
     * 清空）。权限与 verify/live-search 同族（view + config 双权）——备注编辑是
     * 对目录展示面的配置性写入。resourceKey 由 URL 指定（PUT 语义），内容走 body；
     * 操作人（updated_by）由服务层从安全上下文取，端点签名上没有口子让调用方自带。
     */
    @PutMapping("/note")
    @PreAuthorize("hasAuthority('infra:resource-locator:view') and hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructureResourceNoteVO>> putNote(
            @RequestParam String resourceKey,
            @Valid @RequestBody InfrastructureResourceNoteSaveRequest body,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request, "resourceKey");
        String digest = auditDigestService.digestKeyword(resourceKey);
        auditEnrichment.setResource("action=NOTE_PUT;" + digest + ";status=STARTED");
        try {
            InfrastructureResourceNoteVO result = service.upsertNote(
                    resourceKey, body.getOwnerName(), body.getNote(), accessScope());
            auditEnrichment.setResource("action=NOTE_PUT;" + digest + ";status=SUCCESS");
            recordAudit("RESOURCE_NOTE_UPSERT", "PUT", "/api/infrastructure/resource-locator/note",
                    true, null, digest);
            return noStore(Result.ok(result));
        } catch (RuntimeException ex) {
            recordAudit("RESOURCE_NOTE_UPSERT", "PUT", "/api/infrastructure/resource-locator/note",
                    false, errorCodeOf(ex), digest);
            throw ex;
        }
    }

    @GetMapping("/catalog-stats")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<InfrastructureCatalogStatsVO>> catalogStats(
            HttpServletRequest request,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        auditEnrichment.setResource("action=CATALOG_STATS;status=STARTED");
        InfrastructureCatalogStatsVO result = service.catalogStats(accessScope());
        auditEnrichment.setResource("action=CATALOG_STATS;status=SUCCESS");
        return cacheable(result, ifNoneMatch);
    }

    /**
     * 2026-11-21 波7 K4（资源聚合识别）：实例×资源类型交叉计数（热力矩阵）。
     * cells 是稀疏三元组，前端 pivot 成矩阵；只挂 view + authzSourceKeys 下推。
     */
    @GetMapping("/instance-type-matrix")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<io.github.dengmeiluan.infra.vo.InfrastructureInstanceTypeMatrixVO>> instanceTypeMatrix(
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        auditEnrichment.setResource("action=INSTANCE_TYPE_MATRIX;status=STARTED");
        io.github.dengmeiluan.infra.vo.InfrastructureInstanceTypeMatrixVO result =
                service.instanceTypeMatrix(accessScope());
        int cellCount = result == null || result.getCells() == null
                ? 0 : result.getCells().size();
        auditEnrichment.setOutcomeCounts(cellCount, cellCount, 0, 0);
        auditEnrichment.setResource("action=INSTANCE_TYPE_MATRIX;cellCount=" + cellCount
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /**
     * 2026-11-21 波7 K4（跨源收养审计）：跨源组（同逻辑键多来源，上限 200+truncated）
     * + 孤儿嫌疑（扫描态异常且仍有活跃资源）。只挂 view + authzSourceKeys 下推。
     * 2026-11-22 翻页补缺：offset 可选参数（默认 0）与 200 上限配合的真翻页——
     * 截断时响应 nextOffset，前端「加载更多」原样回传取下一页。
     */
    @GetMapping("/adoption-audit")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<io.github.dengmeiluan.infra.vo.InfrastructureAdoptionAuditVO>> adoptionAudit(
            @RequestParam(required = false, defaultValue = "0") int offset,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request, "offset");
        auditEnrichment.setResource("action=ADOPTION_AUDIT;offset=" + offset
                + ";status=STARTED");
        io.github.dengmeiluan.infra.vo.InfrastructureAdoptionAuditVO result =
                service.adoptionAudit(offset, accessScope());
        int groupCount = result == null || result.getAdoptedGroups() == null
                ? 0 : result.getAdoptedGroups().size();
        auditEnrichment.setResource("action=ADOPTION_AUDIT;offset=" + offset
                + ";adoptedGroups=" + groupCount + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /**
     * 来源声明（控制台「接入与规则」页）：`{ "sources": [ … ] }`。
     * 只读；单源部署没有该端点时前端按契约降级为接入指引。
     */
    @GetMapping("/sources")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<java.util.Map<String, Object>>> sources(
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        auditEnrichment.setResource("action=SOURCES;status=STARTED");
        java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO> result =
                service.sources(accessScope());
        auditEnrichment.setResource("action=SOURCES;status=SUCCESS");
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<String, Object>();
        body.put("sources", result);
        // 2026-11-28：暴露刷新策略——用户问「为什么 QUEUE/连接 不自动更新」时，答案常在配置里：
        // stale-refresh 默认关、生产深扫按白名单。此前 /sources 只回列表，无一处能回答这个。
        body.put("refreshPolicy", refreshPolicy());
        return noStore(Result.ok(body));
    }

    /**
     * 运行期「下线打标」（2026-11-28）：{@code POST /sources/{sourceId}/match-enabled}，
     * body {@code {"enabled": false}} → 该来源立即退出检索，{@code /sources} 的
     * {@code matchEnabled} 同步变 false。只改内存（重启回 yml），响应里如实说明。
     */
    @PostMapping("/sources/{sourceId}/match-enabled")
    @PreAuthorize("hasAuthority('infra:resource-locator:view') and hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<java.util.Map<String, Object>>> setSourceMatchEnabled(
            @PathVariable String sourceId,
            @RequestBody java.util.Map<String, Object> body,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        Object raw = body == null ? null : body.get("enabled");
        if (!(raw instanceof Boolean)) {
            recordAudit("SOURCE_MATCH_ENABLED", "POST",
                    "/api/infrastructure/resource-locator/sources/" + safeAuditToken(sourceId) + "/match-enabled",
                    false, "INVALID_REQUEST", "sourceId=" + safeAuditToken(sourceId));
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        boolean enabled = (Boolean) raw;
        auditEnrichment.setResource("action=SOURCE_MATCH_ENABLED;" + sourceId
                + ";enabled=" + enabled + ";status=STARTED");
        try {
            java.util.Map<String, Object> result =
                    service.setSourceMatchEnabled(sourceId, enabled, accessScope());
            auditEnrichment.setResource("action=SOURCE_MATCH_ENABLED;" + sourceId
                    + ";enabled=" + enabled + ";status=SUCCESS");
            recordAudit("SOURCE_MATCH_ENABLED", "POST",
                    "/api/infrastructure/resource-locator/sources/" + safeAuditToken(sourceId) + "/match-enabled",
                    true, null, "sourceId=" + safeAuditToken(sourceId) + ";enabled=" + enabled);
            return noStore(Result.ok(result));
        } catch (RuntimeException ex) {
            recordAudit("SOURCE_MATCH_ENABLED", "POST",
                    "/api/infrastructure/resource-locator/sources/" + safeAuditToken(sourceId) + "/match-enabled",
                    false, errorCodeOf(ex), "sourceId=" + safeAuditToken(sourceId) + ";enabled=" + enabled);
            throw ex;
        }
    }

    /** 策略由 {@link io.github.dengmeiluan.infra.catalog.InfrastructureRefreshPolicyView} 统一定义，
     *  REST 与 MCP 共用同一判据；此处仅做本 controller 的取用（含 4 参构造的 known=false 兜底）。 */
    private java.util.Map<String, Object> refreshPolicy() {
        if (refreshPolicyView != null) {
            return refreshPolicyView.snapshot();
        }
        java.util.Map<String, Object> policy = new java.util.LinkedHashMap<String, Object>();
        policy.put("known", Boolean.FALSE);
        return policy;
    }

    @GetMapping("/{resourceKey}")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<InfrastructureResourceDetailVO>> detail(
            @PathVariable String resourceKey,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        String digest = auditDigestService.digestKeyword(resourceKey);
        auditEnrichment.setResource("action=DETAIL;" + digest + ";status=STARTED");
        InfrastructureResourceDetailVO result = service.detail(resourceKey, accessScope());
        auditEnrichment.setResource("action=DETAIL;" + digest + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @GetMapping("/{resourceKey}/table-metadata")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<InfrastructureTableMetadataVO>> tableMetadata(
            @PathVariable String resourceKey,
            @RequestParam(required = false) String structureVariantId,
            @RequestParam(required = false) String environment,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request, "structureVariantId", "environment");
        String digest = auditDigestService.digestKeyword(resourceKey);
        auditEnrichment.setResource("action=TABLE_METADATA;" + digest + ";status=STARTED");
        InfrastructureTableMetadataVO result = service.tableMetadata(
                resourceKey, structureVariantId, environment, accessScope());
        auditEnrichment.setResource("action=TABLE_METADATA;" + digest + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /** 1.0.5：TOPIC 配置定义（懒加载；白名单 KV 文本）。 */
    @GetMapping("/{resourceKey}/topic-config")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO>> topicConfig(
            @PathVariable String resourceKey,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        String digest = auditDigestService.digestKeyword(resourceKey);
        auditEnrichment.setResource("action=TOPIC_CONFIG;" + digest + ";status=STARTED");
        io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO result =
                service.topicConfigs(resourceKey, accessScope());
        auditEnrichment.setResource("action=TOPIC_CONFIG;" + digest + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /** 1.0.5：ES INDEX mapping 定义（懒加载；JSON 原文）。 */
    /** 2026-09-01 单资源刷新：定向重扫该资源所属来源，只 reconcile 该资源一行。 */
    @PostMapping("/{resourceKey}/refresh-single")
    @PreAuthorize("hasAuthority('infra:resource-locator:view') and hasAuthority('infra:resource-locator:refresh')")
    public ResponseEntity<Result<String>> refreshSingle(
            @PathVariable String resourceKey,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        String digest = auditDigestService.digestKeyword(resourceKey);
        auditEnrichment.setResource("action=REFRESH_SINGLE;" + digest + ";status=STARTED");
        try {
            String status = service.refreshSingleResource(resourceKey, accessScope());
            auditEnrichment.setResource("action=REFRESH_SINGLE;" + digest
                    + ";result=" + safeAuditToken(status) + ";status=SUCCESS");
            recordAudit("RESOURCE_REFRESH_SINGLE", "POST",
                    "/api/infrastructure/resource-locator/refresh-single", true, null,
                    digest + ";result=" + safeAuditToken(status));
            return noStore(Result.ok(status));
        } catch (RuntimeException ex) {
            recordAudit("RESOURCE_REFRESH_SINGLE", "POST",
                    "/api/infrastructure/resource-locator/refresh-single", false, errorCodeOf(ex), digest);
            throw ex;
        }
    }

    @GetMapping("/{resourceKey}/consumer-group-detail")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO>> consumerGroupDetail(
            @PathVariable String resourceKey,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        String digest = auditDigestService.digestKeyword(resourceKey);
        auditEnrichment.setResource("action=CONSUMER_GROUP_DETAIL;" + digest + ";status=STARTED");
        io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO result =
                service.consumerGroupDetails(resourceKey, accessScope());
        auditEnrichment.setResource("action=CONSUMER_GROUP_DETAIL;" + digest + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /**
     * 2026-09-04：资源元信息实时面板（每产品 ResourceDetailPanelProvider 结构化 sections，
     * 前端通用渲染器驱动抽屉「元信息」tab）。实时取数，响应 no-store 由 noStore 统一保证。
     */
    @GetMapping("/{resourceKey}/detail-panels")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO>> detailPanels(
            @PathVariable String resourceKey,
            @RequestParam(required = false) String environment,
            @RequestParam(required = false, defaultValue = "false") boolean refresh,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request, "environment", "refresh");
        String digest = auditDigestService.digestKeyword(resourceKey);
        auditEnrichment.setResource("action=DETAIL_PANELS;" + digest + ";status=STARTED");
        io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO result = refresh
                ? service.detailPanels(resourceKey, environment, true, accessScope())
                : service.detailPanels(resourceKey, environment, accessScope());
        int sectionCount = result == null || result.getSections() == null
                ? 0 : result.getSections().size();
        auditEnrichment.setOutcomeCounts(sectionCount, sectionCount, 0, 0);
        auditEnrichment.setResource("action=DETAIL_PANELS;" + digest
                + ";sectionCount=" + sectionCount + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @GetMapping("/{resourceKey}/index-mapping")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO>> indexMapping(
            @PathVariable String resourceKey,
            @RequestParam(required = false) String environment,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request, "environment");
        String digest = auditDigestService.digestKeyword(resourceKey);
        auditEnrichment.setResource("action=INDEX_MAPPING;" + digest + ";status=STARTED");
        io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO result =
                (environment != null && !environment.trim().isEmpty())
                        ? service.indexMapping(resourceKey, environment.trim(), accessScope())
                        : service.indexMapping(resourceKey, accessScope());
        auditEnrichment.setResource("action=INDEX_MAPPING;" + digest + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @PostMapping("/verify")
    @PreAuthorize("hasAuthority('infra:resource-locator:view') and hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructureResourceVerifyVO>> verify(
            @Valid @RequestBody InfrastructureResourceVerifyRequest request) {
        String digest = auditDigestService.digestKeyword(request.getResourceKey());
        auditEnrichment.setResource("action=VERIFY;" + digest
                + ";scope=" + request.getScope().name() + ";status=STARTED");
        InfrastructureResourceVerifyVO result = service.verify(request, accessScope());
        int success = result == null ? 0 : result.getSuccessCount();
        int failed = result == null ? 0 : result.getFailedCount();
        int timeout = result == null ? 0 : result.getTimeoutCount();
        auditEnrichment.setOutcomeCounts(success + failed + timeout, success, failed, timeout);
        auditEnrichment.setResource("action=VERIFY;" + digest
                + ";scope=" + request.getScope().name()
                + ";successCount=" + success + ";failureCount=" + failed
                + ";timeoutCount=" + timeout + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @PostMapping("/live-search")
    @PreAuthorize("hasAuthority('infra:resource-locator:view') and hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructureResourceLiveSearchVO>> liveSearch(
            @Valid @RequestBody InfrastructureResourceLiveSearchRequest request) {
        String digest = auditDigestService.digestKeyword(request.getKeyword());
        String scope = ";environment=" + safeEnvironment(request.getEnvironment())
                + ";product=" + request.getProductType().name()
                + ";type=" + request.getResourceType().name();
        auditEnrichment.setResource("action=LIVE_SEARCH;" + digest + scope + ";status=STARTED");
        InfrastructureResourceLiveSearchVO result = service.liveSearch(request, accessScope());
        int candidates = result == null ? 0 : result.getCandidateCount();
        int success = result == null || result.getRecords() == null ? 0 : result.getRecords().size();
        auditEnrichment.setOutcomeCounts(candidates, success, Math.max(0, candidates - success), 0);
        auditEnrichment.setResource("action=LIVE_SEARCH;" + digest + scope
                + ";candidateCount=" + candidates + ";successCount=" + success
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @PostMapping("/refresh")
    // 2.0.51：刷新动作从 config 收紧为专属 refresh 权限（宿主仅授超级管理员）——
    // config 是配置类读写的面，刷新是服务级重动作（59k 目录全量重扫），分开裁决。
    @PreAuthorize("hasAuthority('infra:resource-locator:view') and hasAuthority('infra:resource-locator:refresh')")
    public ResponseEntity<Result<InfrastructureResourceRefreshVO>> refresh(
            @Valid @RequestBody InfrastructureResourceRefreshRequest request) {
        String scope = "environment=" + safeEnvironment(request.getEnvironment())
                + ";provider=" + request.getProviderType().name()
                + ";product=" + request.getProductType().name()
                + ";types=" + safeEnums(request.getRequestedResourceTypes());
        auditEnrichment.setResource("action=REFRESH;" + scope + ";status=STARTED");
        try {
            InfrastructureResourceRefreshVO result = service.refresh(request, accessScope());
            int sources = result == null ? 0 : result.getSourceCount();
            int success = result == null ? 0 : result.getSuccessCount();
            int failed = result == null ? 0 : result.getFailedCount();
            auditEnrichment.setOutcomeCounts(sources, success, failed, 0);
            auditEnrichment.setResource("action=REFRESH;" + scope
                    + ";candidateCount=" + sources + ";successCount=" + success
                    + ";failureCount=" + failed + ";status=SUCCESS");
            recordAudit("RESOURCE_REFRESH", "POST", "/api/infrastructure/resource-locator/refresh",
                    true, null, scope + ";sources=" + sources + ";success=" + success + ";failed=" + failed);
            return noStore(Result.ok(result));
        } catch (RuntimeException ex) {
            recordAudit("RESOURCE_REFRESH", "POST", "/api/infrastructure/resource-locator/refresh",
                    false, errorCodeOf(ex), scope);
            throw ex;
        }
    }

    /**
     * 全量重新装载所有已注册来源的资源目录信息，自动覆盖所有环境/Provider/产品组合。
     * 异步执行，立即返回确认信息；扫描进度通过 WebSocket / 页面轮询获取。
     */
    @PostMapping("/refresh-all")
    // 2.0.51：同 refresh——专属 refresh 权限（宿主仅授超级管理员）。
    @PreAuthorize("hasAuthority('infra:resource-locator:view') and hasAuthority('infra:resource-locator:refresh')")
    public ResponseEntity<Result<Void>> refreshAll() {
        auditEnrichment.setResource("action=REFRESH_ALL;status=STARTED");
        // 2026-11-23 全栈审计：原实现每次 POST 裸 new Thread，并发点击会叠跑全量重扫
        // （59k 行级），线程膨胀且把数据面打窒息。改为单飞：运行中返回 409，
        // 线程设 daemon（进程退出不被重扫拖住），finally 释放位。
        if (!refreshAllInFlight.compareAndSet(false, true)) {
            auditEnrichment.setResource("action=REFRESH_ALL;status=ALREADY_RUNNING");
            recordAudit("RESOURCE_REFRESH_ALL", "POST", "/api/infrastructure/resource-locator/refresh-all",
                    false, "REFRESH_ALL_ALREADY_RUNNING", "status=ALREADY_RUNNING");
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Result.<Void>fail(HttpStatus.CONFLICT.value(), "REFRESH_ALL_ALREADY_RUNNING"));
        }
        Thread worker = new Thread(() -> {
            // 2026-11-24：刷新全部来源必须真重扫 + 真失效。此前走的是调度器普通扫描，
            // 30 分钟批次复用会直接返回上轮 SUCCESS 批次、聚合还吃满 60s 缓存——
            // 用户按「刷新」等于什么都没发生，这就是「一直无法刷新最新同步结果」的主根因。
            service.invalidateAggregates();
            try {
                scanScheduler.scanConfiguredSourcesForced();
            } catch (RuntimeException e) {
                // 调度器内部已记录日志
            } finally {
                service.invalidateAggregates();
                if (service instanceof io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl) {
                    ((io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl) service)
                            .refreshDefaultCatalogStatsAsync();
                }
                refreshAllInFlight.set(false);
            }
        }, "infrastructure-refresh-all");
        worker.setDaemon(true);
        worker.start();
        auditEnrichment.setOutcomeCounts(1, 1, 0, 0);
        auditEnrichment.setResource("action=REFRESH_ALL;status=SUBMITTED");
        recordAudit("RESOURCE_REFRESH_ALL", "POST", "/api/infrastructure/resource-locator/refresh-all",
                true, null, "status=SUBMITTED");
        return noStore(Result.ok(null));
    }

    /**
     * 陈旧来源定向刷新（2026-11-25，2.0.159）：只刷元数据过窗口/从未成功的来源，
     * 最旧优先限量，退避中的失败源跳过——不打全量重扫，也不逐条盲刷。
     * 生产写禁令：environments 只允许 dev/qa/uat（scheduler 侧拒绝 prod/未知）。
     * 单飞：重叠调用返回 409，避免同一批来源被重复打到中间件上。
     */
    @PostMapping("/refresh-stale")
    @PreAuthorize("hasAuthority('infra:resource-locator:view') and hasAuthority('infra:resource-locator:refresh')")
    public ResponseEntity<Result<InfrastructureStaleRefreshVO>> refreshStale(
            @Valid @RequestBody InfrastructureStaleRefreshRequest request) {
        String envScope = "environments=" + safeEnvironments(request.getEnvironments())
                + ";dryRun=" + request.isDryRun();
        if (!refreshStaleInFlight.compareAndSet(false, true)) {
            auditEnrichment.setResource("action=REFRESH_STALE;status=ALREADY_RUNNING");
            recordAudit("RESOURCE_REFRESH_STALE", "POST", "/api/infrastructure/resource-locator/refresh-stale",
                    false, "REFRESH_STALE_ALREADY_RUNNING", envScope);
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Result.<InfrastructureStaleRefreshVO>fail(
                            HttpStatus.CONFLICT.value(), "REFRESH_STALE_ALREADY_RUNNING"));
        }
        auditEnrichment.setResource("action=REFRESH_STALE;status=STARTED");
        service.invalidateAggregates();
        try {
            InfrastructureStaleRefreshVO result = scanScheduler.refreshStaleSources(
                    request.getEnvironments(), request.getOlderThanSeconds(),
                    request.getMaxSources(), request.getSourceIds(), request.isDryRun());
            auditEnrichment.setOutcomeCounts(result.getSelected(), result.getRefreshed(),
                    result.getFailed(), 0);
            auditEnrichment.setResource("action=REFRESH_STALE;dryRun=" + result.isDryRun()
                    + ";status=COMPLETED");
            recordAudit("RESOURCE_REFRESH_STALE", "POST", "/api/infrastructure/resource-locator/refresh-stale",
                    true, null, envScope + ";selected=" + result.getSelected()
                            + ";refreshed=" + result.getRefreshed() + ";failed=" + result.getFailed());
            return noStore(Result.ok(result));
        } catch (RuntimeException ex) {
            recordAudit("RESOURCE_REFRESH_STALE", "POST", "/api/infrastructure/resource-locator/refresh-stale",
                    false, errorCodeOf(ex), envScope);
            throw ex;
        } finally {
            service.invalidateAggregates();
            refreshStaleInFlight.set(false);
        }
    }

    @PostMapping("/console-link")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<InfrastructureConsoleLinkVO>> consoleLink(
            @Valid @RequestBody InfrastructureConsoleLinkRequest request) {
        String digest = auditDigestService.digestKeyword(request.getResourceKey());
        auditEnrichment.setResource("action=CONSOLE_LINK;" + digest
                + ";pageType=" + request.getPageType().name() + ";status=STARTED");
        InfrastructureConsoleLinkVO result = service.consoleLink(request, accessScope());
        auditEnrichment.setResource("action=CONSOLE_LINK;" + digest
                + ";pageType=" + request.getPageType().name() + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    private InfrastructureAccessScope accessScope() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Collection<? extends GrantedAuthority> authorities = authentication == null
                ? Collections.emptyList() : authentication.getAuthorities();
        return new InfrastructureAccessScope(
                containsAuthority(authorities, VIEW), containsAuthority(authorities, CONFIG));
    }

    private boolean containsAuthority(
            Collection<? extends GrantedAuthority> authorities, String expected) {
        for (GrantedAuthority authority : authorities) {
            if (authority != null && expected.equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    private String safeEnvironments(Collection<String> environments) {
        if (environments == null || environments.isEmpty()) {
            return "ALL";
        }
        List<String> safe = new ArrayList<>();
        for (String environment : environments) {
            safe.add(safeEnvironment(environment));
        }
        return String.join(",", safe);
    }

    private String safeEnvironment(String environment) {
        return "dev".equals(environment) || "qa".equals(environment)
                || "uat".equals(environment) || "prod".equals(environment)
                ? environment : "INVALID";
    }

    private String safeEnums(Collection<? extends Enum<?>> values) {
        if (values == null || values.isEmpty()) {
            return "ALL";
        }
        List<String> names = new ArrayList<>();
        for (Enum<?> value : values) {
            names.add(value == null ? "INVALID" : value.name());
        }
        return String.join(",", names);
    }

    /**
     * 2026-11-23 全栈审计：稳定读（options / catalog-stats）下发 ETag + 30s 私有缓存。
     * 服务端已有 60s 聚合缓存，客户端再缓存 30s 能让二次进入直接 304/命中，不再重拉
     * 整个目录统计。序列化失败保守回退 noStore——绝不让 ETag 生成失败影响主功能。
     */
    private <T> ResponseEntity<Result<T>> cacheable(T data, String ifNoneMatch) {
        String etag;
        try {
            etag = "\"" + DigestUtils.md5DigestAsHex(CACHE_MAPPER.writeValueAsBytes(data)) + "\"";
        } catch (RuntimeException | java.io.IOException ex) {
            return noStore(Result.ok(data));
        }
        CacheControl cache = CacheControl.maxAge(30, TimeUnit.SECONDS).cachePrivate();
        if (etag.equals(ifNoneMatch)) {
            return ResponseEntity.status(304).cacheControl(cache).eTag(etag).build();
        }
        return ResponseEntity.ok().cacheControl(cache).eTag(etag).body(Result.ok(data));
    }

    private void recordAudit(String action, String method, String url, boolean success,
                             String errorMsg, String resource) {
        if (auditLogger == null) {
            return;
        }
        try {
            InfraUser user = securityContext == null ? null : securityContext.currentUser();
            String username = user == null ? null : user.getUsername();
            if (username == null) {
                Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth != null) {
                    username = auth.getName();
                }
            }
            auditLogger.audit(InfraAuditEvent.builder()
                    .module("infrastructure-resource-locator")
                    .action(action)
                    .userId(user == null ? null : user.getId())
                    .username(username)
                    .method(method)
                    .url(url)
                    .success(success)
                    .errorMsg(errorMsg)
                    .resource(resource)
                    .build());
        } catch (RuntimeException ignored) {
            // 审计落盘异常不得阻断业务流程
        }
    }

    private static String errorCodeOf(RuntimeException ex) {
        if (ex instanceof InfrastructureCatalogException) {
            InfrastructureCatalogErrorCode code = ((InfrastructureCatalogException) ex).getErrorCode();
            return code == null ? ex.getClass().getSimpleName() : code.name();
        }
        return ex.getClass().getSimpleName();
    }

    private static String safeAuditToken(String raw) {
        if (raw == null) {
            return "-";
        }
        String sanitized = raw.replaceAll("[\\r\\n\\t;, ]+", "_").trim();
        if (sanitized.isEmpty()) {
            return "-";
        }
        return sanitized.length() > 64 ? sanitized.substring(0, 64) : sanitized;
    }

    private <T> ResponseEntity<Result<T>> noStore(Result<T> body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .body(body);
    }
}
