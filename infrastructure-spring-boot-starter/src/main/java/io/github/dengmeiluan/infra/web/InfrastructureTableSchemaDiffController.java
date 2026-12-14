package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureTableSchemaDiffVO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collection;
import java.util.Collections;

/**
 * 跨环境 / 跨变体表结构 Diff 独立控制器（只读，与 {@link InfrastructureResourceLocatorController}
 * 共享路由前缀 {@code /api/infrastructure/resource-locator}）。
 */
@RestController
@RequestMapping("/api/infrastructure/resource-locator")
public class InfrastructureTableSchemaDiffController {

    private static final String VIEW = "infra:resource-locator:view";
    private static final String CONFIG = "infra:resource-locator:config";

    private final InfrastructureResourceLocatorService service;
    private final InfrastructureAuditDigestService auditDigestService;
    private final InfrastructureAuditEnrichment auditEnrichment;

    public InfrastructureTableSchemaDiffController(
            InfrastructureResourceLocatorService service,
            InfrastructureAuditDigestService auditDigestService,
            InfrastructureAuditEnrichment auditEnrichment) {
        this.service = service;
        this.auditDigestService = auditDigestService;
        this.auditEnrichment = auditEnrichment;
    }

    @Autowired
    public InfrastructureTableSchemaDiffController(
            InfrastructureResourceLocatorService service,
            ObjectProvider<InfrastructureAuditDigestService> auditDigestService,
            ObjectProvider<InfrastructureAuditEnrichment> auditEnrichment) {
        this(service,
                auditDigestService == null ? null : auditDigestService.getIfAvailable(),
                auditEnrichment == null ? null : auditEnrichment.getIfAvailable());
    }

    @GetMapping("/{resourceKey}/table-schema-diff")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<InfrastructureTableSchemaDiffVO>> tableSchemaDiff(
            @PathVariable String resourceKey,
            @RequestParam(required = false) String leftEnvironment,
            @RequestParam(required = false) String rightEnvironment,
            @RequestParam(required = false) String leftVariantId,
            @RequestParam(required = false) String rightVariantId,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "leftEnvironment", "rightEnvironment", "leftVariantId", "rightVariantId");
        String digest = auditDigestService == null ? "key" : auditDigestService.digestKeyword(resourceKey);
        if (auditEnrichment != null) {
            auditEnrichment.setResource("action=TABLE_SCHEMA_DIFF;" + digest + ";status=STARTED");
        }
        InfrastructureTableSchemaDiffVO result = service.tableSchemaDiff(
                resourceKey, leftEnvironment, rightEnvironment,
                leftVariantId, rightVariantId, accessScope());
        if (auditEnrichment != null) {
            auditEnrichment.setResource("action=TABLE_SCHEMA_DIFF;" + digest
                    + ";identical=" + (result != null && result.isIdentical()) + ";status=SUCCESS");
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .body(Result.ok(result));
    }

    private InfrastructureAccessScope accessScope() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Collection<? extends GrantedAuthority> authorities = authentication == null
                ? Collections.<GrantedAuthority>emptyList() : authentication.getAuthorities();
        return new InfrastructureAccessScope(
                containsAuthority(authorities, VIEW),
                containsAuthority(authorities, CONFIG));
    }

    private static boolean containsAuthority(
            Collection<? extends GrantedAuthority> authorities, String expected) {
        for (GrantedAuthority authority : authorities) {
            if (authority != null && expected.equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }
}
