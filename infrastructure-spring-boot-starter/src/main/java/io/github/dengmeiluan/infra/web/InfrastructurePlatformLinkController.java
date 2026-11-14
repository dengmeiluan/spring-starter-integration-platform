package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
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
import java.util.List;

@RestController
@RequestMapping("/api/infrastructure/platform-links")
public class InfrastructurePlatformLinkController {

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
