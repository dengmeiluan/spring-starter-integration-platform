package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.util.List;

/**
 * 服务配置中心只读端点。
 *
 * <p>三个端点全部 {@code GET} + {@code infra:config:view}：配置中心读的是任意 Data ID 的原文，
 * 权限点与连接中心分开给——「能看连接」不等于「能看配置文件内容」。
 *
 * <p><b>审计纪律</b>：审计串只记命名空间 / 分组 / Data ID（长 Data ID 走摘要），
 * <b>绝不带原文</b>。原文进审计等于把配置内容复制进日志表。
 */
@RestController
@RequestMapping("/api/infrastructure/config-center")
@ConditionalOnBean(InfrastructureConfigCenterService.class)
public class InfrastructureConfigCenterController {

    private static final String VIEW = "infra:config:view";

    private final InfrastructureConfigCenterService service;
    private final InfrastructureAuditEnrichment auditEnrichment;
    private final InfrastructureAuditDigestService auditDigestService;

    public InfrastructureConfigCenterController(InfrastructureConfigCenterService service,
                                                InfrastructureAuditEnrichment auditEnrichment,
                                                InfrastructureAuditDigestService auditDigestService) {
        this.service = service;
        this.auditEnrichment = auditEnrichment;
        this.auditDigestService = auditDigestService;
    }

    @GetMapping("/namespaces")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<List<InfrastructureConfigNamespaceVO>>> namespaces(
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        auditEnrichment.setResource("action=CONFIG_NAMESPACES;status=STARTED");
        List<InfrastructureConfigNamespaceVO> result = service.listNamespaces();
        int count = result == null ? 0 : result.size();
        auditEnrichment.setOutcomeCounts(count, count, 0, 0);
        auditEnrichment.setResource("action=CONFIG_NAMESPACES;namespaceCount=" + count
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @GetMapping("/configs")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<PageResult<InfrastructureConfigEntryVO>>> configs(
            @RequestParam String namespaceId,
            @RequestParam(required = false) String group,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "50") int pageSize,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "namespaceId", "group", "keyword", "pageNum", "pageSize");
        String scope = ";namespace=" + namespaceId
                + ";group=" + safe(group)
                + ";" + auditDigestService.digestKeyword(keyword);
        auditEnrichment.setResource("action=CONFIG_LIST" + scope + ";status=STARTED");
        PageResult<InfrastructureConfigEntryVO> result =
                service.listConfigs(namespaceId, group, keyword, pageNum, pageSize);
        int count = result == null || result.getRecords() == null ? 0 : result.getRecords().size();
        auditEnrichment.setOutcomeCounts(count, count, 0, 0);
        auditEnrichment.setResource("action=CONFIG_LIST" + scope
                + ";configCount=" + count + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @GetMapping("/config")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<InfrastructureConfigContentVO>> config(
            @RequestParam String namespaceId,
            @RequestParam(required = false) String group,
            @RequestParam String dataId,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request, "namespaceId", "group", "dataId");
        // Data ID 可能很长且带敏感字面（如库名），一律走摘要；原文绝不进审计串
        String scope = ";namespace=" + namespaceId
                + ";group=" + safe(group)
                + ";dataIdDigest=" + auditDigestService.digestKeyword(dataId);
        auditEnrichment.setResource("action=CONFIG" + scope + ";status=STARTED");
        InfrastructureConfigContentVO result = service.getConfig(namespaceId, group, dataId);
        auditEnrichment.setResource("action=CONFIG" + scope
                + ";truncated=" + (result != null && result.isTruncated())
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @GetMapping("/diff")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<InfrastructureConfigDiffVO>> diff(
            @RequestParam String leftNamespaceId,
            @RequestParam(required = false) String leftGroup,
            @RequestParam String leftDataId,
            @RequestParam String rightNamespaceId,
            @RequestParam(required = false) String rightGroup,
            @RequestParam(required = false) String rightDataId,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "leftNamespaceId", "leftGroup", "leftDataId",
                "rightNamespaceId", "rightGroup", "rightDataId");
        String scope = ";left=" + leftNamespaceId + "/" + safe(leftGroup)
                + "/" + auditDigestService.digestKeyword(leftDataId)
                + ";right=" + rightNamespaceId + "/" + safe(rightGroup)
                + "/" + auditDigestService.digestKeyword(rightDataId);
        auditEnrichment.setResource("action=CONFIG_DIFF" + scope + ";status=STARTED");
        InfrastructureConfigDiffVO result = service.diffConfig(
                leftNamespaceId, leftGroup, leftDataId,
                rightNamespaceId, rightGroup, rightDataId);
        auditEnrichment.setResource("action=CONFIG_DIFF" + scope
                + ";paired=" + (result != null && result.isPaired())
                + ";identical=" + (result != null && result.isIdentical())
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private <T> ResponseEntity<Result<T>> noStore(Result<T> body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(body);
    }

    /**
     * 跨命名空间的分组索引（服务端缓存 60s）。
     *
     * <p>前端据此做「跨命名空间按 group 检索」，不必再把各命名空间的配置全量拉到浏览器里过滤。
     * 索引非实时：VO 里带 {@code staleAfterMillis}，调用方应如实告知「结果有多新」。
     */
    @GetMapping("/groups")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<List<InfrastructureConfigGroupVO>>> groups(
            @RequestParam(required = false) String keyword,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request, "keyword");
        return noStore(Result.ok(service.listGroups(keyword)));
    }

    /**
     * 某份配置的变更历史（版本记录列表）。
     *
     * <p>数据面不支持历史查询时抛 {@code HISTORY_NOT_AVAILABLE}，Advice 映射 409——
     * 「该数据面不支持历史查询」与「没有历史」必须可区分，前端不得把前者渲染成空列表。
     */
    @GetMapping("/history")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<InfrastructureConfigHistoryVO>> history(
            @RequestParam String namespaceId,
            @RequestParam(required = false) String group,
            @RequestParam String dataId,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "namespaceId", "group", "dataId", "pageNum", "pageSize");
        String scope = ";namespace=" + namespaceId
                + ";group=" + safe(group)
                + ";dataIdDigest=" + auditDigestService.digestKeyword(dataId);
        auditEnrichment.setResource("action=CONFIG_HISTORY" + scope + ";status=STARTED");
        InfrastructureConfigHistoryVO result = service.listHistory(
                namespaceId, group, dataId, pageNum, pageSize);
        int count = result == null || result.getRecords() == null ? 0 : result.getRecords().size();
        auditEnrichment.setOutcomeCounts(count, count, 0, 0);
        auditEnrichment.setResource("action=CONFIG_HISTORY" + scope
                + ";historyCount=" + count + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /**
     * 某个历史版本的配置原文（{@code nid} 来自 /history 的记录）。
     *
     * <p>审计纪律与 /config 相同：坐标走摘要、**原文绝不进审计串**——历史原文里
     * 躺着旧口令，同样不能复制进日志表。
     */
    @GetMapping("/history-content")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<InfrastructureConfigHistoryContentVO>> historyContent(
            @RequestParam String namespaceId,
            @RequestParam(required = false) String group,
            @RequestParam String dataId,
            @RequestParam long nid,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "namespaceId", "group", "dataId", "nid");
        String scope = ";namespace=" + namespaceId
                + ";group=" + safe(group)
                + ";dataIdDigest=" + auditDigestService.digestKeyword(dataId)
                + ";nid=" + nid;
        auditEnrichment.setResource("action=CONFIG_HISTORY_CONTENT" + scope + ";status=STARTED");
        InfrastructureConfigHistoryContentVO result =
                service.getHistoryContent(namespaceId, group, dataId, nid);
        auditEnrichment.setResource("action=CONFIG_HISTORY_CONTENT" + scope
                + ";masked=" + (result != null && result.isMasked())
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }
}
