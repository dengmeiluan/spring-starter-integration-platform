package io.github.dengmeiluan.infra.web.sse;

import io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.stereotype.Controller;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 基础设施实时状态 SSE 端点（{@code GET /api/infrastructure/events/stream}）。
 *
 * <p>使用 {@code @Controller} stereotype 以兼容 Spring Framework 6.2 的 MVC 映射发现，
 * 同时从 starter 组件扫描中排除，由 {@code InfrastructureAutoConfiguration} 显式注册为
 * {@code @Bean @ConditionalOnMissingBean}。首帧 {@code snapshot} 仅读取进程内热缓存（零 DB 查询，稳定 &lt; 20ms），并显式下发
 * {@code Cache-Control: no-store, no-cache} 与 {@code X-Accel-Buffering: no} 防止代理缓冲。</p>
 */
@RequestMapping("/api/infrastructure/events")
@ResponseBody
@Controller("infrastructureStatusSseController")
public class InfrastructureStatusSseController {

    private final InfrastructureStatusSseHub sseHub;
    private final InfrastructureConnectionSnapshotCache snapshotCache;
    private final InfrastructureResourceLocatorServiceImpl locatorService;
    private final InfrastructureResourceScanScheduler scanScheduler;

    public InfrastructureStatusSseController(
            InfrastructureStatusSseHub sseHub,
            InfrastructureConnectionSnapshotCache snapshotCache,
            InfrastructureResourceLocatorServiceImpl locatorService,
            InfrastructureResourceScanScheduler scanScheduler) {
        if (sseHub == null) {
            throw new IllegalArgumentException("InfrastructureStatusSseHub is required");
        }
        this.sseHub = sseHub;
        this.snapshotCache = snapshotCache;
        this.locatorService = locatorService;
        this.scanScheduler = scanScheduler;
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAuthority('infra:connection:view') or hasAuthority('infra:resource-locator:view')")
    public SseEmitter stream(HttpServletResponse response) {
        if (response != null) {
            response.setHeader("Cache-Control", "no-store, no-cache");
            response.setHeader("Pragma", "no-cache");
            response.setHeader("X-Accel-Buffering", "no");
        }
        return sseHub.subscribe(buildInitialSnapshot());
    }

    Map<String, Object> buildInitialSnapshot() {
        Map<String, Object> snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("timestampEpochMs", Long.valueOf(System.currentTimeMillis()));
        snapshot.put("activeSubscribers", Integer.valueOf(sseHub.activeSubscriberCount() + 1));

        Map<String, Object> connections = snapshotCache == null
                ? emptySection()
                : snapshotCache.cachedSummary();
        snapshot.put("connections", connections);

        Map<String, Object> resources = new LinkedHashMap<String, Object>();
        if (scanScheduler != null) {
            resources.put("scanRunning", Boolean.valueOf(scanScheduler.isRoundRunning()));
            long lastCompleted = scanScheduler.getLastRoundCompletedAtEpochMs();
            if (lastCompleted > 0L) {
                resources.put("lastScanCompletedAtEpochMs", Long.valueOf(lastCompleted));
            }
            resources.put("lastScanSubmittedSources",
                    Integer.valueOf(scanScheduler.getLastRoundSubmittedSources()));
        } else {
            resources.put("scanRunning", Boolean.FALSE);
        }
        if (locatorService != null) {
            resources.putAll(locatorService.cachedCatalogStatsSummary());
        } else {
            resources.put("catalogStatsCached", Boolean.FALSE);
        }
        snapshot.put("resources", resources);
        return snapshot;
    }

    private static Map<String, Object> emptySection() {
        Map<String, Object> section = new LinkedHashMap<String, Object>();
        section.put("available", Boolean.FALSE);
        return section;
    }
}
