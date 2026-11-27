package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService;
import io.github.dengmeiluan.infra.cloud.InfrastructureResourceCloudDetailService;
import io.github.dengmeiluan.infra.common.Result;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 云元数据实时面板的 REST 面（2026-11-27，与 MCP {@code infra_connections.cloud-api} 同一条服务链）。
 *
 * <p>只读：availability / instances / topics / consumer-groups / topic-detail / consumer-detail /
 * consumer-lag / queues / virtual-hosts / consumers，以及 Ververica（Flink）的
 * deployments / jobs / deployment-detail / job-detail。权限沿用连接读（{@code infra:connection:view}）。
 * 生产/测试凭据域由 {@code environment} 选择；未配置域结构化返回 available:false，不发起云调用。</p>
 */
@RestController
@RequestMapping("/api/infrastructure/cloud")
public class InfrastructureCloudApiController {

    private static final String VIEW = "infra:resource-locator:view";
    private static final String CONFIG = "infra:resource-locator:config";

    private final InfrastructureCloudMetadataService cloudMetadataService;
    private final InfrastructureResourceCloudDetailService resourceCloudDetailService;

    public InfrastructureCloudApiController(InfrastructureCloudMetadataService cloudMetadataService,
                                            InfrastructureResourceCloudDetailService resourceCloudDetailService) {
        this.cloudMetadataService = cloudMetadataService;
        this.resourceCloudDetailService = resourceCloudDetailService;
    }

    /**
     * 资源级实时数据（资源抽屉「实时」卡）：由已入库资源坐标解析 regionId/instanceId/topic，
     * 厂商/产品未指定时按候选表逐个试（attempts 留证）；无云坐标不发起云调用。
     */
    @GetMapping("/resource-detail")
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<Map<String, Object>>> resourceDetail(
            @RequestParam("resourceKey") String resourceKey,
            @RequestParam(value = "operation", required = false) String operation,
            @RequestParam(value = "topic", required = false) String topic,
            @RequestParam(value = "groupId", required = false) String groupId,
            @RequestParam(value = "provider", required = false) String provider,
            @RequestParam(value = "product", required = false) String product,
            @RequestParam(value = "environment", required = false) String environment) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(Result.ok(resourceCloudDetailService.detail(
                            resourceKey, operation, topic, groupId, provider, product, environment, accessScope())));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    private static InfrastructureAccessScope accessScope() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Collection<? extends GrantedAuthority> authorities = authentication == null
                ? Collections.<GrantedAuthority>emptyList() : authentication.getAuthorities();
        return new InfrastructureAccessScope(contains(authorities, VIEW), contains(authorities, CONFIG));
    }

    private static boolean contains(Collection<? extends GrantedAuthority> authorities, String expected) {
        for (GrantedAuthority authority : authorities) {
            if (authority != null && expected.equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    @GetMapping("/availability")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<Map<String, Object>>> availability() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.ok(cloudMetadataService.availability()));
    }

    @GetMapping("/query")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<Map<String, Object>>> query(
            @RequestParam("operation") String operation,
            @RequestParam(value = "provider", required = false) String provider,
            @RequestParam(value = "product", required = false) String product,
            @RequestParam(value = "region", required = false) String region,
            @RequestParam(value = "instanceId", required = false) String instanceId,
            @RequestParam(value = "virtualHost", required = false) String virtualHost,
            @RequestParam(value = "topic", required = false) String topic,
            @RequestParam(value = "groupId", required = false) String groupId,
            @RequestParam(value = "workspace", required = false) String workspace,
            @RequestParam(value = "namespace", required = false) String namespace,
            @RequestParam(value = "deploymentId", required = false) String deploymentId,
            @RequestParam(value = "jobId", required = false) String jobId,
            @RequestParam(value = "limit", required = false, defaultValue = "20") int limit,
            @RequestParam(value = "offset", required = false, defaultValue = "0") int offset,
            @RequestParam(value = "environment", required = false) String environment) {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        put(args, "provider", provider);
        put(args, "product", product);
        put(args, "region", region);
        put(args, "instanceId", instanceId);
        put(args, "virtualHost", virtualHost);
        put(args, "topic", topic);
        put(args, "groupId", groupId);
        put(args, "workspace", workspace);
        put(args, "namespace", namespace);
        put(args, "deploymentId", deploymentId);
        put(args, "jobId", jobId);
        put(args, "environment", environment);
        args.put("limit", limit);
        args.put("offset", offset);
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(Result.ok(cloudMetadataService.query(provider, product, operation, args)));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    private static void put(Map<String, Object> args, String key, String value) {
        if (value != null && !value.isEmpty()) {
            args.put(key, value);
        }
    }
}
