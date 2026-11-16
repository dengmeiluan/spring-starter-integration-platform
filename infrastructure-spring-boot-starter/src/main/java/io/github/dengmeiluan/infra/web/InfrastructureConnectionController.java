package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureExportRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureSecretCopyRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureSecretRevealRequest;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureBatchExportService;
import io.github.dengmeiluan.infra.core.InfrastructureSuggestFacade;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;
import io.github.dengmeiluan.infra.vo.InfrastructureVerificationHistoryResultVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import io.github.dengmeiluan.infra.vo.RedisKeyProbeRequestVO;
import io.github.dengmeiluan.infra.vo.RedisKeyProbeResultVO;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import javax.servlet.http.HttpServletResponse;
import java.util.List;

@RestController
@RequestMapping("/api/infrastructure/connections")
public class InfrastructureConnectionController {

    private final InfrastructureConnectionService service;
    private final InfrastructureBatchExportService batchExportService;
    private final InfrastructureRedisKeyProbeService redisKeyProbeService;
    private final InfrastructureSecurityContext securityContext;
    private final InfrastructureSuggestFacade suggestService;

    public InfrastructureConnectionController(
            InfrastructureConnectionService service,
            InfrastructureBatchExportService batchExportService,
            InfrastructureRedisKeyProbeService redisKeyProbeService,
            InfrastructureSecurityContext securityContext,
            InfrastructureSuggestFacade suggestService) {
        this.service = service;
        this.batchExportService = batchExportService;
        this.redisKeyProbeService = redisKeyProbeService;
        this.securityContext = securityContext;
        this.suggestService = suggestService;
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
