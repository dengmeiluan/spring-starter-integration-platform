package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkBatchDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkBatchDeleteVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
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

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/infrastructure/platform-links")
public class InfrastructurePlatformLinkController {

    /** 批量删除单次上限：每条一次审计/逻辑删除，20 条按 2s 体验预算封顶。 */
    private static final int BATCH_MAX_ITEMS = 20;

    private final InfrastructurePlatformLinkService service;
    private final InfrastructureAuditEnrichment auditEnrichment;

    public InfrastructurePlatformLinkController(
            InfrastructurePlatformLinkService service,
            InfrastructureAuditEnrichment auditEnrichment) {
        this.service = service;
        this.auditEnrichment = auditEnrichment;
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
        InfrastructurePlatformLinkVO result = service.create(request);
        auditEnrichment.setResource("action=PLATFORM_LINK_CREATE;id=" + result.getId()
                + ";group=" + safeAuditValue(result.getPlatformGroup()) + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructurePlatformLinkVO>> update(
            @PathVariable Long id,
            @Valid @RequestBody InfrastructurePlatformLinkSaveRequest request) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_UPDATE;id=" + id + ";status=STARTED");
        InfrastructurePlatformLinkVO result = service.update(id, request);
        auditEnrichment.setResource("action=PLATFORM_LINK_UPDATE;id=" + id
                + ";group=" + safeAuditValue(result.getPlatformGroup()) + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<Void>> delete(@PathVariable Long id) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_DELETE;id=" + id + ";status=STARTED");
        service.delete(id);
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_DELETE;id=" + id + ";status=SUCCESS");
        return noStore(Result.ok(null));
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
        List<InfrastructurePlatformLinkBatchDeleteVO.Item> results =
                new ArrayList<InfrastructurePlatformLinkBatchDeleteVO.Item>(ids.size());
        int succeeded = 0;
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
        int failed = ids.size() - succeeded;
        auditEnrichment.setOutcomeCounts(ids.size(), succeeded, failed, 0);
        auditEnrichment.setResource("action=PLATFORM_LINK_BATCH_DELETE;count=" + ids.size()
                + ";succeeded=" + succeeded + ";failed=" + failed + ";status=SUCCESS");
        return noStore(Result.ok(
                InfrastructurePlatformLinkBatchDeleteVO.of(ids.size(), succeeded, results)));
    }

    @PostMapping("/{id}/secret/reveal")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructureSecretVO>> reveal(@PathVariable Long id) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_SECRET_REVEAL;id=" + id + ";status=STARTED");
        InfrastructureSecretVO result = service.reveal(id);
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_SECRET_REVEAL;id=" + id + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @PostMapping("/{id}/secret/copy")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructureSecretVO>> copy(@PathVariable Long id) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_SECRET_COPY;id=" + id + ";status=STARTED");
        InfrastructureSecretVO result = service.reveal(id);
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_SECRET_COPY;id=" + id + ";status=SUCCESS");
        return noStore(Result.ok(result));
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
