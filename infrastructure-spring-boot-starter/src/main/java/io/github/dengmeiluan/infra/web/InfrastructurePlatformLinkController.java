package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkBatchDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkServiceImpl;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkBatchDeleteVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/infrastructure/platform-links")
public class InfrastructurePlatformLinkController {

    private static final String AUDIT_MODULE = "infrastructure-platform-link";
    /** 批量删除单次上限：每条一次审计/逻辑删除，20 条按 2s 体验预算封顶。 */
    private static final int BATCH_MAX_ITEMS = 20;

    private final InfrastructurePlatformLinkService service;
    private final InfrastructureAuditEnrichment auditEnrichment;
    private InfrastructureAuditLogger auditLogger;
    private InfrastructureSecurityContext securityContext;

    public InfrastructurePlatformLinkController(
            InfrastructurePlatformLinkService service,
            InfrastructureAuditEnrichment auditEnrichment) {
        this.service = service;
        this.auditEnrichment = auditEnrichment;
    }

    @Autowired(required = false)
    public void setAuditLogger(InfrastructureAuditLogger auditLogger) {
        this.auditLogger = auditLogger;
    }

    @Autowired(required = false)
    public void setSecurityContext(InfrastructureSecurityContext securityContext) {
        this.securityContext = securityContext;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<List<InfrastructurePlatformLinkVO>>> list(
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        auditEnrichment.setResource("action=PLATFORM_LINK_LIST;status=STARTED");
        List<InfrastructurePlatformLinkVO> result = service.list();
        auditEnrichment.setResource("action=PLATFORM_LINK_LIST;status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructurePlatformLinkVO>> create(
            @Valid @RequestBody InfrastructurePlatformLinkSaveRequest request) {
        auditEnrichment.setResource("action=PLATFORM_LINK_CREATE;status=STARTED");
        boolean controllerAudits = auditLogger != null;
        if (controllerAudits) {
            InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(true);
        }
        try {
            InfrastructurePlatformLinkVO result = service.create(request);
            String resource = "id=" + result.getId()
                    + ";group=" + safeAuditValue(result.getPlatformGroup())
                    + ";env=" + safeAuditValue(result.getEnvironment())
                    + ";hasSecret=" + result.isHasSecret();
            auditEnrichment.setResource("action=PLATFORM_LINK_CREATE;id=" + result.getId()
                    + ";group=" + safeAuditValue(result.getPlatformGroup()) + ";status=SUCCESS");
            audit("PLATFORM_LINK_CREATE", "POST", "/api/infrastructure/platform-links", true, null, resource);
            return noStore(Result.ok(result));
        } catch (RuntimeException ex) {
            audit("PLATFORM_LINK_CREATE", "POST", "/api/infrastructure/platform-links", false, errorCodeOf(ex),
                    "group=" + safeAuditValue(request == null ? null : request.getPlatformGroup())
                            + ";env=" + safeAuditValue(request == null ? null : request.getEnvironment()));
            throw ex;
        } finally {
            if (controllerAudits) {
                InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(false);
            }
        }
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructurePlatformLinkVO>> update(
            @PathVariable Long id,
            @Valid @RequestBody InfrastructurePlatformLinkSaveRequest request) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_UPDATE;id=" + id + ";status=STARTED");
        boolean controllerAudits = auditLogger != null;
        if (controllerAudits) {
            InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(true);
        }
        try {
            InfrastructurePlatformLinkVO result = service.update(id, request);
            String resource = "id=" + id
                    + ";group=" + safeAuditValue(result.getPlatformGroup())
                    + ";env=" + safeAuditValue(result.getEnvironment())
                    + ";hasSecret=" + result.isHasSecret();
            auditEnrichment.setResource("action=PLATFORM_LINK_UPDATE;id=" + id
                    + ";group=" + safeAuditValue(result.getPlatformGroup()) + ";status=SUCCESS");
            audit("PLATFORM_LINK_UPDATE", "PUT", "/api/infrastructure/platform-links/" + id, true, null, resource);
            return noStore(Result.ok(result));
        } catch (RuntimeException ex) {
            audit("PLATFORM_LINK_UPDATE", "PUT", "/api/infrastructure/platform-links/" + id, false, errorCodeOf(ex),
                    "id=" + id + ";group=" + safeAuditValue(request == null ? null : request.getPlatformGroup())
                            + ";env=" + safeAuditValue(request == null ? null : request.getEnvironment()));
            throw ex;
        } finally {
            if (controllerAudits) {
                InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(false);
            }
        }
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<Void>> delete(@PathVariable Long id) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_DELETE;id=" + id + ";status=STARTED");
        boolean controllerAudits = auditLogger != null;
        if (controllerAudits) {
            InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(true);
        }
        try {
            service.delete(id);
            auditEnrichment.setResource(
                    "action=PLATFORM_LINK_DELETE;id=" + id + ";status=SUCCESS");
            audit("PLATFORM_LINK_DELETE", "DELETE", "/api/infrastructure/platform-links/" + id, true, null,
                    "id=" + id);
            return noStore(Result.ok(null));
        } catch (RuntimeException ex) {
            audit("PLATFORM_LINK_DELETE", "DELETE", "/api/infrastructure/platform-links/" + id, false,
                    errorCodeOf(ex), "id=" + id);
            throw ex;
        } finally {
            if (controllerAudits) {
                InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(false);
            }
        }
    }

    /**
     * 批量删除平台链接（2026-11-23）：逐条逻辑删除与留痕，部分成功逐条返回。
     * body 级错误（空 ids / 超上限）400；条目级失败落 results[i].code。
     */
    @PostMapping("/batch-delete")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructurePlatformLinkBatchDeleteVO>> batchDelete(
            @RequestBody(required = false) InfrastructurePlatformLinkBatchDeleteRequest body,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        List<Long> ids = body == null ? null : body.getIds();
        if (ids == null || ids.isEmpty()) {
            throw new BizException("batch-delete 请求缺少 ids（至少 1 个）");
        }
        if (ids.size() > BATCH_MAX_ITEMS) {
            throw new BizException("batch-delete 单次最多 " + BATCH_MAX_ITEMS + " 个");
        }
        auditEnrichment.setResource("action=PLATFORM_LINK_BATCH_DELETE;count=" + ids.size() + ";status=STARTED");
        boolean controllerAudits = auditLogger != null;
        if (controllerAudits) {
            InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(true);
        }
        List<InfrastructurePlatformLinkBatchDeleteVO.Item> results =
                new ArrayList<InfrastructurePlatformLinkBatchDeleteVO.Item>(ids.size());
        int succeeded = 0;
        try {
            for (Long id : ids) {
                if (id == null) {
                    results.add(InfrastructurePlatformLinkBatchDeleteVO.Item.failed(null, "INVALID_REQUEST"));
                    continue;
                }
                try {
                    service.delete(id);
                    results.add(InfrastructurePlatformLinkBatchDeleteVO.Item.ok(id));
                    succeeded++;
                } catch (BizException ex) {
                    results.add(InfrastructurePlatformLinkBatchDeleteVO.Item.failed(id, ex.getMessage()));
                } catch (RuntimeException ex) {
                    results.add(InfrastructurePlatformLinkBatchDeleteVO.Item.failed(id, "INTERNAL"));
                }
            }
        } finally {
            if (controllerAudits) {
                InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(false);
            }
        }
        int failed = ids.size() - succeeded;
        auditEnrichment.setOutcomeCounts(ids.size(), succeeded, failed, 0);
        auditEnrichment.setResource("action=PLATFORM_LINK_BATCH_DELETE;count=" + ids.size()
                + ";succeeded=" + succeeded + ";failed=" + failed + ";status=SUCCESS");
        audit("PLATFORM_LINK_BATCH_DELETE", "POST", "/api/infrastructure/platform-links/batch-delete",
                failed == 0, failed == 0 ? null : "PARTIAL_FAILED",
                "count=" + ids.size() + ";succeeded=" + succeeded + ";failed=" + failed);
        return noStore(Result.ok(
                InfrastructurePlatformLinkBatchDeleteVO.of(ids.size(), succeeded, results)));
    }

    @PostMapping("/{id}/secret/reveal")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructureSecretVO>> reveal(@PathVariable Long id) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_SECRET_REVEAL;id=" + id + ";status=STARTED");
        boolean controllerAudits = auditLogger != null;
        if (controllerAudits) {
            InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(true);
        }
        try {
            InfrastructureSecretVO result = service.reveal(id);
            auditEnrichment.setResource(
                    "action=PLATFORM_LINK_SECRET_REVEAL;id=" + id + ";status=SUCCESS");
            audit("PLATFORM_LINK_SECRET_REVEAL", "POST",
                    "/api/infrastructure/platform-links/" + id + "/secret/reveal", true, null,
                    "id=" + id);
            return noStore(Result.ok(result));
        } catch (RuntimeException ex) {
            audit("PLATFORM_LINK_SECRET_REVEAL", "POST",
                    "/api/infrastructure/platform-links/" + id + "/secret/reveal", false, errorCodeOf(ex),
                    "id=" + id);
            throw ex;
        } finally {
            if (controllerAudits) {
                InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(false);
            }
        }
    }

    @PostMapping("/{id}/secret/copy")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructureSecretVO>> copy(@PathVariable Long id) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_SECRET_COPY;id=" + id + ";status=STARTED");
        boolean controllerAudits = auditLogger != null;
        if (controllerAudits) {
            InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(true);
        }
        try {
            InfrastructureSecretVO result = service.reveal(id);
            auditEnrichment.setResource(
                    "action=PLATFORM_LINK_SECRET_COPY;id=" + id + ";status=SUCCESS");
            audit("PLATFORM_LINK_SECRET_COPY", "POST",
                    "/api/infrastructure/platform-links/" + id + "/secret/copy", true, null,
                    "id=" + id);
            return noStore(Result.ok(result));
        } catch (RuntimeException ex) {
            audit("PLATFORM_LINK_SECRET_COPY", "POST",
                    "/api/infrastructure/platform-links/" + id + "/secret/copy", false, errorCodeOf(ex),
                    "id=" + id);
            throw ex;
        } finally {
            if (controllerAudits) {
                InfrastructurePlatformLinkServiceImpl.setControllerAuditActive(false);
            }
        }
    }

    /** 导出平台链接 JSON（仅含脱敏元数据，永不含秘钥明文，供人工备份与跨 PG 迁移）。 */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<java.util.Map<String, Object>>> exportLinks() {
        java.util.List<InfrastructurePlatformLinkVO> all = service.list();
        java.util.List<java.util.Map<String, Object>> items = new java.util.ArrayList<java.util.Map<String, Object>>();
        if (all != null) {
            for (InfrastructurePlatformLinkVO vo : all) {
                java.util.Map<String, Object> row = new java.util.LinkedHashMap<String, Object>();
                row.put("linkName", vo.getLinkName());
                row.put("platformGroup", vo.getPlatformGroup());
                row.put("environment", vo.getEnvironment());
                row.put("url", vo.getUrl());
                row.put("account", vo.getAccount());
                row.put("remark", vo.getRemark());
                row.put("hasSecret", Boolean.valueOf(vo.isHasSecret()));
                items.add(row);
            }
        }
        java.util.Map<String, Object> payload = new java.util.LinkedHashMap<String, Object>();
        payload.put("version", Integer.valueOf(1));
        payload.put("exportedAt", Long.valueOf(System.currentTimeMillis()));
        payload.put("count", Integer.valueOf(items.size()));
        payload.put("items", items);
        return noStore(Result.ok(payload));
    }

    /** 幂等导入平台链接（按 linkName + environment 匹配 upsert，不覆盖已有未传密文）。 */
    @PostMapping("/import")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<java.util.Map<String, Object>>> importLinks(
            @RequestBody java.util.List<InfrastructurePlatformLinkSaveRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            throw new BizException("导入列表不能为空");
        }
        java.util.List<InfrastructurePlatformLinkVO> existing = service.list();
        java.util.Map<String, Long> keyToId = new java.util.HashMap<String, Long>();
        if (existing != null) {
            for (InfrastructurePlatformLinkVO vo : existing) {
                String k = linkNaturalKey(vo.getLinkName(), vo.getEnvironment());
                if (vo.getId() != null) {
                    keyToId.put(k, vo.getId());
                }
            }
        }
        int created = 0;
        int updated = 0;
        int skipped = 0;
        for (InfrastructurePlatformLinkSaveRequest req : requests) {
            if (req == null || req.getLinkName() == null || req.getLinkName().trim().isEmpty()
                    || req.getUrl() == null || req.getUrl().trim().isEmpty()) {
                skipped++;
                continue;
            }
            String k = linkNaturalKey(req.getLinkName(), req.getEnvironment());
            Long existingId = keyToId.get(k);
            if (existingId != null) {
                service.update(existingId, req);
                updated++;
            } else {
                InfrastructurePlatformLinkVO saved = service.create(req);
                if (saved != null && saved.getId() != null) {
                    keyToId.put(k, saved.getId());
                }
                created++;
            }
        }
        java.util.Map<String, Object> summary = new java.util.LinkedHashMap<String, Object>();
        summary.put("created", Integer.valueOf(created));
        summary.put("updated", Integer.valueOf(updated));
        summary.put("skipped", Integer.valueOf(skipped));
        return noStore(Result.ok(summary));
    }

    private static String linkNaturalKey(String name, String env) {
        return (name == null ? "" : name.trim().toLowerCase(java.util.Locale.ROOT))
                + "|" + (env == null ? "" : env.trim().toLowerCase(java.util.Locale.ROOT));
    }

    private void audit(String action, String method, String url, boolean success,
                       String errorMsg, String resource) {
        if (auditLogger == null) {
            return;
        }
        try {
            InfraUser user = securityContext == null ? null : securityContext.currentUser();
            auditLogger.audit(InfraAuditEvent.builder()
                    .module(AUDIT_MODULE)
                    .action(action)
                    .userId(user == null ? null : user.getId())
                    .username(user == null ? null : user.getUsername())
                    .method(method)
                    .url(url)
                    .success(success)
                    .errorMsg(errorMsg)
                    .resource(resource)
                    .build());
        } catch (RuntimeException ignored) {
            // 审计落盘异常不得阻断业务响应
        }
    }

    private static String errorCodeOf(RuntimeException ex) {
        if (ex instanceof InfrastructureCatalogException) {
            InfrastructureCatalogErrorCode code = ((InfrastructureCatalogException) ex).getErrorCode();
            return code == null ? ex.getClass().getSimpleName() : code.name();
        }
        return ex.getClass().getSimpleName();
    }

    /** 审计串为 `;` 分隔 key=value 格式：自由文本入库前替换分隔/控制字符，防审计字段注入。 */
    static String safeAuditValue(String value) {
        if (value == null) {
            return "";
        }
        return value.replace(';', '_').replace('=', '_')
                .replace('\r', '_').replace('\n', '_');
    }

    private <T> ResponseEntity<Result<T>> noStore(Result<T> body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .body(body);
    }
}
