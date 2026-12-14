package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearchResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigBatchResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigDeleteResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigListenersVO;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigPublishResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigRollbackResult;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigBatchDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigBatchPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigReferencingResourcesVO;
import io.github.dengmeiluan.infra.vo.InfrastructureErrorVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 服务配置中心端点。
 *
 * <p>读路径全部 {@code GET} + {@code infra:config:view}：配置中心读的是任意 Data ID 的原文，
 * 权限点与连接中心分开给——「能看连接」不等于「能看配置文件内容」。写路径
 * （{@code POST /publish}，2026-11-21）另需 {@code infra:config:write}——能看 ≠ 能改。
 *
 * <p><b>审计纪律</b>：审计串只记命名空间 / 分组 / Data ID（长 Data ID 走摘要），
 * <b>绝不带原文</b>。原文进审计等于把配置内容复制进日志表；对发布端点这条是双倍的——
 * 发布的内容可能就是新口令本身。
 */
@RestController
@RequestMapping("/api/infrastructure/config-center")
@ConditionalOnBean(InfrastructureConfigCenterService.class)
public class InfrastructureConfigCenterController {

    private static final String VIEW = "infra:config:view";
    /** 写权限点（2026-11-21 配置写路径）：与 VIEW 分权——能看配置 ≠ 能改配置。 */
    private static final String WRITE = "infra:config:write";
    /**
     * 资源侧读权限点（2026-11-22 配置→资源反查双判的资源侧）：与
     * InfrastructureResourceLocatorController 的 VIEW 同串——「能看配置」不等于
     * 「能看资源目录」，反查结果按资源读权限过滤，缺权时 accessible=false 诚实降级。
     */
    private static final String RESOURCE_VIEW = "infra:resource-locator:view";
    /** 批量写单次条目上限：每条是一次数据面往返 + 一次审计，20 条是 2s 体验预算内的上限。 */
    private static final int BATCH_MAX_ITEMS = 20;
    /** 稳定读 ETag 指纹用（2026-11-23 v3.2：namespaces / namespace-counts 30s 私有缓存）。 */
    private static final ObjectMapper CACHE_MAPPER = new ObjectMapper().findAndRegisterModules();

    private final InfrastructureConfigCenterService service;
    private final InfrastructureAuditEnrichment auditEnrichment;
    private final InfrastructureAuditDigestService auditDigestService;
    /**
     * 发布记录查询（2026-11-21 写侧闭环）：读 starter 内置审计表
     * {@code infra_config_publish_audit}。可为 null（宿主无 DataSource 时只写 SPI 账、
     * 无内置表）——此时端点如实回空列表，不伪造「没有发布过」以外的语义。
     */
    private final InfrastructureConfigPublishAuditService publishAuditService;

    public InfrastructureConfigCenterController(InfrastructureConfigCenterService service,
                                                InfrastructureAuditEnrichment auditEnrichment,
                                                InfrastructureAuditDigestService auditDigestService,
                                                InfrastructureConfigPublishAuditService publishAuditService) {
        this.service = service;
        this.auditEnrichment = auditEnrichment;
        this.auditDigestService = auditDigestService;
        this.publishAuditService = publishAuditService;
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

    /**
     * 可见命名空间的配置条数（2026-11-23 v3.2）：一次批量取 total，替代前端逐空间
     * 发 {@code /configs?pageSize=1} 的 N 次往返。不可得项为 -1（未知，不是 0）。
     */
    @GetMapping("/namespace-counts")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<Map<String, Integer>>> namespaceCounts(
            @RequestParam(name = "refresh", defaultValue = "false") boolean refresh,
            HttpServletRequest request) {
        // refresh=true 供页面「刷新」按钮穿透 60s 条数缓存（2026-11-24 实报修复）。
        InfrastructureRequestFieldGuard.requireOnly(request, "refresh");
        return noStore(Result.ok(service.configCounts(refresh)));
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
        // ETag = 本响应体内容的 MD5（hex 小写，RFC 7232 实体标签带引号）：编辑器乐观锁的
        // 取码通道——保存时原样回传为 POST /publish 的 baseMd5。注意它对「响应体里的
        // 内容」计算（生产脱敏/超长截断后与远端原文不一致），此时发布必然 PUBLISH_CONFLICT
        // （没看到全文就不该能覆盖写），fail-closed 是设计而非缺陷。响应体/no-store 均不变。
        String etag = md5Hex(result == null ? "" : result.getContent());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.ETAG, "\"" + etag + "\"")
                .body(Result.ok(result));
    }

    /**
     * 发布一份配置（2026-11-21 配置写路径，乐观锁 md5 + casMd5）。
     *
     * <p><b>双权</b>：view AND write——写的人必须先能看（取不到原文与 ETag 就构造不出
     * 合法的 baseMd5），只有 view 的人绝不能改。
     *
     * <p><b>body 守卫</b>：沿仓内 POST 先例（McpKeyAdminController 签发端点）——
     * {@code @RequestBody(required=false)} + 缺字段即 400，不引 @Valid 双轨。
     * {@code betaIps} <b>可空</b>（2026-11-22 灰度发布）：空 = 正式发布；非空 = 灰度到
     * 指定 IP 列表（逗号分隔 IPv4、上限 20，形态校验在 service 层 400——守卫链 public
     * 红线/组白名单/生产开关对灰度同样生效，审计成功行 reason_code=PUBLISH_BETA）。
     *
     * <p><b>审计纪律</b>：坐标走摘要（digestKeyword(dataId)）；content 绝不进任何
     * 日志/审计串（含失败路径——错误文案由错误码映射给出，不回显请求）。
     */
    @PostMapping("/publish")
    @PreAuthorize("hasAuthority('infra:config:view') and hasAuthority('" + WRITE + "')")
    public ResponseEntity<Result<InfrastructureConfigPublishResult>> publish(
            @RequestBody(required = false) InfrastructureConfigPublishRequest body,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        if (body == null
                || isBlank(body.getNamespaceId())
                || isBlank(body.getDataId())
                || body.getContent() == null
                || isBlank(body.getBaseMd5())) {
            throw new BizException("publish 请求缺少必填字段（namespaceId/dataId/content/baseMd5）");
        }
        String scope = ";namespace=" + body.getNamespaceId()
                + ";group=" + safe(body.getGroup())
                + ";dataIdDigest=" + auditDigestService.digestKeyword(body.getDataId());
        auditEnrichment.setResource("action=CONFIG_PUBLISH" + scope + ";status=STARTED");
        InfrastructureConfigPublishResult result = service.publish(body);
        if (snapshotSyncService != null) {
            snapshotSyncService.syncSingleAfterMutation(body.getNamespaceId(), body.getGroup(), body.getDataId());
        }
        auditEnrichment.setResource("action=CONFIG_PUBLISH" + scope
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /**
     * 删除一份配置（2026-11-21 波10 DELETE 链，与 POST /publish 完全对称的写端点）。
     *
     * <p><b>双权</b>：view AND write——删的人必须先能看（取不到原文与 ETag 就构造不出
     * 合法的 expectedMd5），只有 view 的人绝不能删。
     *
     * <p><b>body 守卫</b>：沿仓内 POST 先例——{@code @RequestBody(required=false)} +
     * 缺字段即 400。{@code expectedMd5} <b>可空</b>=无锁删除（REST 面给 UI 流程灵活性；
     * MCP 面刻意必填防误删，见 McpToolInvoker delete-config 分支注释）。
     *
     * <p><b>审计纪律</b>：坐标走摘要（digestKeyword(dataId)）；expectedMd5 不进审计串
     * （可被用于内容指纹比对）。响应与 /publish 同信封风格（Result&lt;DeleteResult&gt;）。
     */
    @PostMapping("/delete")
    @PreAuthorize("hasAuthority('infra:config:view') and hasAuthority('" + WRITE + "')")
    public ResponseEntity<Result<InfrastructureConfigDeleteResult>> delete(
            @RequestBody(required = false) InfrastructureConfigDeleteRequest body,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        if (body == null
                || isBlank(body.getNamespaceId())
                || isBlank(body.getDataId())) {
            throw new BizException("delete 请求缺少必填字段（namespaceId/dataId）");
        }
        String scope = ";namespace=" + body.getNamespaceId()
                + ";group=" + safe(body.getGroup())
                + ";dataIdDigest=" + auditDigestService.digestKeyword(body.getDataId());
        auditEnrichment.setResource("action=CONFIG_DELETE" + scope + ";status=STARTED");
        InfrastructureConfigDeleteResult result = service.deleteConfig(body);
        if (snapshotSyncService != null) {
            snapshotSyncService.deleteSingleAfterMutation(body.getNamespaceId(), body.getGroup(), body.getDataId());
        }
        auditEnrichment.setResource("action=CONFIG_DELETE" + scope
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /**
     * 批量删除（2026-11-23）：逐条复用单条 DELETE 的 CAS 与守卫链，部分成功逐条对账。
     *
     * <p>与单条端点同一双权（view AND write）。body 级错误（空 items / 超上限）400；
     * 条目级错误（缺字段 / 命名空间不可见 / 冲突）落 {@code results[i].code}，
     * 不连坐其余条目。单次上限 {@value #BATCH_MAX_ITEMS} 条，按 2s 体验预算反推。</p>
     */
    @PostMapping("/batch-delete")
    @PreAuthorize("hasAuthority('infra:config:view') and hasAuthority('" + WRITE + "')")
    public ResponseEntity<Result<InfrastructureConfigBatchResult>> batchDelete(
            @RequestBody(required = false) InfrastructureConfigBatchDeleteRequest body,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        List<InfrastructureConfigDeleteRequest> items = body == null ? null : body.getItems();
        if (items == null || items.isEmpty()) {
            throw new BizException("batch-delete 请求缺少 items（至少 1 条）");
        }
        if (items.size() > BATCH_MAX_ITEMS) {
            throw new BizException("batch-delete 单次最多 " + BATCH_MAX_ITEMS + " 条");
        }
        auditEnrichment.setResource("action=CONFIG_BATCH_DELETE;count=" + items.size() + ";status=STARTED");
        List<InfrastructureConfigBatchResult.Item> results =
                new ArrayList<InfrastructureConfigBatchResult.Item>(items.size());
        int succeeded = 0;
        for (InfrastructureConfigDeleteRequest item : items) {
            String namespaceId = item == null ? null : item.getNamespaceId();
            String group = item == null ? null : item.getGroup();
            String dataId = item == null ? null : item.getDataId();
            if (item == null || isBlank(namespaceId) || isBlank(dataId)) {
                results.add(InfrastructureConfigBatchResult.Item.failed(
                        namespaceId, group, dataId, "INVALID_REQUEST", "INVALID_REQUEST"));
                continue;
            }
            try {
                service.deleteConfig(item);
                if (snapshotSyncService != null) {
                    snapshotSyncService.deleteSingleAfterMutation(namespaceId, group, dataId);
                }
                results.add(InfrastructureConfigBatchResult.Item.ok(namespaceId, group, dataId));
                succeeded++;
            } catch (InfrastructureConfigCenterException ex) {
                results.add(InfrastructureConfigBatchResult.Item.failed(
                        namespaceId, group, dataId, ex.getCode(), ex.getSafeMessage()));
            } catch (RuntimeException ex) {
                results.add(InfrastructureConfigBatchResult.Item.failed(
                        namespaceId, group, dataId, "INTERNAL", "INTERNAL"));
            }
        }
        int failed = items.size() - succeeded;
        auditEnrichment.setOutcomeCounts(items.size(), succeeded, failed, 0);
        auditEnrichment.setResource("action=CONFIG_BATCH_DELETE;count=" + items.size()
                + ";succeeded=" + succeeded + ";failed=" + failed + ";status=SUCCESS");
        return noStore(Result.ok(InfrastructureConfigBatchResult.of(items.size(), succeeded, results)));
    }

    /**
     * 批量发布（2026-11-23）：逐条复用单条 PUBLISH 的 baseMd5 CAS、betaIps 与守卫链。
     * 部分成功逐条对账；body 级错误 400，条目级错误落 results[i].code。
     */
    @PostMapping("/batch-publish")
    @PreAuthorize("hasAuthority('infra:config:view') and hasAuthority('" + WRITE + "')")
    public ResponseEntity<Result<InfrastructureConfigBatchResult>> batchPublish(
            @RequestBody(required = false) InfrastructureConfigBatchPublishRequest body,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        List<InfrastructureConfigPublishRequest> items = body == null ? null : body.getItems();
        if (items == null || items.isEmpty()) {
            throw new BizException("batch-publish 请求缺少 items（至少 1 条）");
        }
        if (items.size() > BATCH_MAX_ITEMS) {
            throw new BizException("batch-publish 单次最多 " + BATCH_MAX_ITEMS + " 条");
        }
        auditEnrichment.setResource("action=CONFIG_BATCH_PUBLISH;count=" + items.size() + ";status=STARTED");
        List<InfrastructureConfigBatchResult.Item> results =
                new ArrayList<InfrastructureConfigBatchResult.Item>(items.size());
        int succeeded = 0;
        for (InfrastructureConfigPublishRequest item : items) {
            String namespaceId = item == null ? null : item.getNamespaceId();
            String group = item == null ? null : item.getGroup();
            String dataId = item == null ? null : item.getDataId();
            if (item == null || isBlank(namespaceId) || isBlank(dataId)
                    || item.getContent() == null || isBlank(item.getBaseMd5())) {
                results.add(InfrastructureConfigBatchResult.Item.failed(
                        namespaceId, group, dataId, "INVALID_REQUEST", "INVALID_REQUEST"));
                continue;
            }
            try {
                service.publish(item);
                if (snapshotSyncService != null) {
                    snapshotSyncService.syncSingleAfterMutation(namespaceId, group, dataId);
                }
                results.add(InfrastructureConfigBatchResult.Item.ok(namespaceId, group, dataId));
                succeeded++;
            } catch (InfrastructureConfigCenterException ex) {
                results.add(InfrastructureConfigBatchResult.Item.failed(
                        namespaceId, group, dataId, ex.getCode(), ex.getSafeMessage()));
            } catch (RuntimeException ex) {
                results.add(InfrastructureConfigBatchResult.Item.failed(
                        namespaceId, group, dataId, "INTERNAL", "INTERNAL"));
            }
        }
        int failed = items.size() - succeeded;
        auditEnrichment.setOutcomeCounts(items.size(), succeeded, failed, 0);
        auditEnrichment.setResource("action=CONFIG_BATCH_PUBLISH;count=" + items.size()
                + ";succeeded=" + succeeded + ";failed=" + failed + ";status=SUCCESS");
        return noStore(Result.ok(InfrastructureConfigBatchResult.of(items.size(), succeeded, results)));
    }

    /**
     * 一键回滚（2026-11-22）：把历史版本 {@code nid} 的原文以 CAS 发布为当前内容——
     * 替代前端「拉 history-content 再走 publish」的三跳（原稿经手浏览器往返既是外泄面
     * 也是打码损坏面）。守卫链/审计/op_type=ROLLBACK 见 service 实现的 javadoc。
     *
     * <p><b>双权</b>：view AND write——与 /publish、/delete 同判例（滚的人必须先能看，
     * 取不到原文与 ETag 就构造不出合法的 expectedMd5）。
     *
     * <p><b>body 守卫</b>：沿仓内 POST 先例——{@code @RequestBody(required=false)} +
     * 缺字段即 400。expectedMd5 <b>必填</b>（回滚是覆盖写，不提供无锁形态——与 delete
     * 的可空契约位刻意不同）。
     *
     * <p><b>审计纪律</b>：坐标走摘要（digestKeyword(dataId)）；nid 是版本号可进审计串；
     * expectedMd5 不进审计串；历史原文绝不经手本层（内容源在服务端内部直达数据面）。
     */
    @PostMapping("/rollback")
    @PreAuthorize("hasAuthority('infra:config:view') and hasAuthority('" + WRITE + "')")
    public ResponseEntity<Result<InfrastructureConfigRollbackResult>> rollback(
            @RequestBody(required = false) InfrastructureConfigRollbackRequest body,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        if (body == null
                || isBlank(body.getNamespaceId())
                || isBlank(body.getDataId())
                || body.getNid() == null
                || body.getNid() <= 0
                || isBlank(body.getExpectedMd5())) {
            throw new BizException("rollback 请求缺少必填字段（namespaceId/dataId/nid/expectedMd5）");
        }
        String scope = ";namespace=" + body.getNamespaceId()
                + ";group=" + safe(body.getGroup())
                + ";dataIdDigest=" + auditDigestService.digestKeyword(body.getDataId())
                + ";nid=" + body.getNid();
        auditEnrichment.setResource("action=CONFIG_ROLLBACK" + scope + ";status=STARTED");
        InfrastructureConfigRollbackResult result = service.rollback(body);
        if (snapshotSyncService != null) {
            snapshotSyncService.syncSingleAfterMutation(body.getNamespaceId(), body.getGroup(), body.getDataId());
        }
        auditEnrichment.setResource("action=CONFIG_ROLLBACK" + scope
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /**
     * 发布记录查询（2026-11-21 写侧闭环）：读 starter 内置审计表，按 ns/group/dataId
     * 过滤 + 分页（时间倒序）。
     *
     * <p><b>响应契约（前端已按此实现）</b>：{@code {records:[{atEpochMs, namespaceId,
     * group, dataId, contentMd5, operator, success, reasonCode, opType}], available}}。
     * available=false 表示该宿主没配 DataSource（只有 SPI 账、无内置表）——与「没有
     * 发布过」（200 空列表）必须可区分，前端不得把前者渲染成空列表。
     * {@code opType}（2026-11-21 波10 DELETE 链）：PUBLISH/DELETE 二值，旧行兜底 PUBLISH。
     *
     * <p><b>凭据纪律</b>：contentMd5 是内容 MD5 摘要（32 hex），**绝不是原文**——
     * 审计表里就没有原文这一列，这里也不可能回出来。
     */
    @GetMapping("/publish-audit")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<Map<String, Object>>> publishAudit(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String group,
            @RequestParam(required = false) String dataId,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "namespaceId", "group", "dataId", "pageNum", "pageSize");
        int page = pageNum <= 0 ? 1 : pageNum;
        int size = pageSize <= 0 ? AUDIT_DEFAULT_PAGE_SIZE
                : Math.min(pageSize, AUDIT_MAX_PAGE_SIZE);
        String scope = ";namespace=" + safe(namespaceId)
                + ";group=" + safe(group)
                + ";dataIdDigest=" + auditDigestService.digestKeyword(safe(dataId));
        auditEnrichment.setResource("action=CONFIG_PUBLISH_AUDIT" + scope + ";status=STARTED");
        boolean available = publishAuditService != null && publishAuditService.hasInternalStore();
        List<io.github.dengmeiluan.infra.core.JdbcConfigPublishAuditStore.PublishAuditRecord> rows =
                available && publishAuditService != null
                        ? publishAuditService.listPublishAudit(
                                namespaceId, group, dataId, size, (page - 1) * size)
                        : Collections.emptyList();
        List<Map<String, Object>> records = new ArrayList<>();
        for (io.github.dengmeiluan.infra.core.JdbcConfigPublishAuditStore.PublishAuditRecord row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("atEpochMs", Long.valueOf(row.getAtEpochMs()));
            item.put("namespaceId", row.getNamespaceId());
            item.put("group", row.getGroup());
            item.put("dataId", row.getDataId());
            item.put("contentMd5", row.getContentMd5());
            item.put("operator", row.getOperator());
            item.put("success", Boolean.valueOf(row.isSuccess()));
            item.put("reasonCode", row.getReasonCode());
            item.put("opType", row.getOpType());
            records.add(item);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("records", records);
        // false（无内置表）与空列表（没发布过）必须可区分
        body.put("available", available);
        auditEnrichment.setResource("action=CONFIG_PUBLISH_AUDIT" + scope
                + ";recordCount=" + records.size() + ";status=SUCCESS");
        return noStore(Result.ok(body));
    }

    /** 发布记录分页护栏（与 history 同档：默认 10、上限 100）。 */
    private static final int AUDIT_DEFAULT_PAGE_SIZE = 10;
    private static final int AUDIT_MAX_PAGE_SIZE = 100;

    @GetMapping("/diff")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<InfrastructureConfigDiffVO>> diff(
            @RequestParam String leftNamespaceId,
            @RequestParam(required = false) String leftGroup,
            @RequestParam String leftDataId,
            @RequestParam String rightNamespaceId,
            @RequestParam(required = false) String rightGroup,
            @RequestParam(required = false) String rightDataId,
            // 2026-11-21 R149：两开关缺省 false——不传参数的既有调用方默认行为零变化。
            // 参数名逐字 ignoreWhitespace/ignoreComments，前端按此契约接线。
            @RequestParam(defaultValue = "false") boolean ignoreWhitespace,
            @RequestParam(defaultValue = "false") boolean ignoreComments,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "leftNamespaceId", "leftGroup", "leftDataId",
                "rightNamespaceId", "rightGroup", "rightDataId",
                "ignoreWhitespace", "ignoreComments");
        String scope = ";left=" + leftNamespaceId + "/" + safe(leftGroup)
                + "/" + auditDigestService.digestKeyword(leftDataId)
                + ";right=" + rightNamespaceId + "/" + safe(rightGroup)
                + "/" + auditDigestService.digestKeyword(rightDataId);
        auditEnrichment.setResource("action=CONFIG_DIFF" + scope + ";status=STARTED");
        InfrastructureConfigDiffVO result = service.diffConfig(
                leftNamespaceId, leftGroup, leftDataId,
                rightNamespaceId, rightGroup, rightDataId,
                ignoreWhitespace, ignoreComments);
        auditEnrichment.setResource("action=CONFIG_DIFF" + scope
                + ";paired=" + (result != null && result.isPaired())
                + ";identical=" + (result != null && result.isIdentical())
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /** UTF-8 字节的 MD5 十六进制小写——与发布链的 baseMd5/casMd5 同算法（见 service 的 md5Hex）。 */
    private static String md5Hex(String value) {
        try {
            byte[] bytes = java.security.MessageDigest.getInstance("MD5")
                    .digest((value == null ? "" : value)
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte item : bytes) {
                result.append(Character.forDigit((item >>> 4) & 0x0f, 16));
                result.append(Character.forDigit(item & 0x0f, 16));
            }
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("MD5 is unavailable", ex);
        }
    }

    private <T> ResponseEntity<Result<T>> noStore(Result<T> body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(body);
    }

    /**
     * 稳定读（namespaces / namespace-counts）下发 ETag + 30s 私有缓存（2026-11-23 v3.2）。
     * 配置中心页每次进入都要读这两个端点；服务端条数缓存已有 60s，客户端再缓存 30s
     * 能让重进直接 304，不必重拉命名空间全表。序列化失败保守回退 noStore。
     */
    private <T> ResponseEntity<Result<T>> cacheable(T data, String ifNoneMatch) {
        String etag;
        try {
            etag = "\"" + md5Hex(CACHE_MAPPER.writeValueAsString(data)) + "\"";
        } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException ex) {
            return noStore(Result.ok(data));
        }
        CacheControl cache = CacheControl.maxAge(30, TimeUnit.SECONDS).cachePrivate();
        if (etag.equals(ifNoneMatch)) {
            return ResponseEntity.status(304).cacheControl(cache).eTag(etag).build();
        }
        return ResponseEntity.ok().cacheControl(cache).eTag(etag).body(Result.ok(data));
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
            @RequestParam(name = "refresh", defaultValue = "false") boolean refresh,
            HttpServletRequest request) {
        // refresh=true 供页面「刷新」按钮强制重建索引（2026-11-24 实报修复）。
        InfrastructureRequestFieldGuard.requireOnly(request, "keyword", "refresh");
        return noStore(Result.ok(service.listGroups(keyword, refresh)));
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

    /**
     * 任意两个历史版本互 diff（2026-11-22 回滚安全链最后一块）：回滚前先看清
     * 「滚回去会改什么」。from/to 都是 /history 记录里的 nid；任一侧可传
     * {@code current} 表示当前版（diff(current, 目标 nid) = 回滚会改掉的内容）。
     * 只读端点，权限点与其余读路径一致（{@code infra:config:view}）。
     *
     * <p>两侧取数走 getHistoryContent / getConfig 同一条读链（生产脱敏/超长截断），
     * 脱敏对 diff 的污染由 VO 的 honestNote 如实说明（不伪造「没有差异」），
     * 完整契约见 {@link InfrastructureConfigCenterService#diffHistory}。
     *
     * <p><b>审计纪律</b>：坐标走摘要（digestKeyword(dataId)）；fromNid/toNid 是
     * 版本号（与 /history-content 的 nid 同判例，可进审计串）；diff 行文本与两侧
     * 原文绝不进审计串。
     */
    @GetMapping("/diff-history")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<InfrastructureConfigHistoryDiffVO>> diffHistory(
            @RequestParam String namespaceId,
            @RequestParam(required = false) String group,
            @RequestParam String dataId,
            @RequestParam String fromNid,
            @RequestParam String toNid,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "namespaceId", "group", "dataId", "fromNid", "toNid");
        if (isBlank(fromNid) || isBlank(toNid)) {
            // 与 @RequestParam 缺参同级的 400：空白 nid 没有版本语义
            throw new BizException("fromNid/toNid 必填（历史版本 nid 或 current=当前版）");
        }
        String scope = ";namespace=" + namespaceId
                + ";group=" + safe(group)
                + ";dataIdDigest=" + auditDigestService.digestKeyword(dataId)
                + ";fromNid=" + safe(fromNid)
                + ";toNid=" + safe(toNid);
        auditEnrichment.setResource("action=CONFIG_DIFF_HISTORY" + scope + ";status=STARTED");
        InfrastructureConfigHistoryDiffVO result =
                service.diffHistory(namespaceId, group, dataId, fromNid, toNid);
        auditEnrichment.setResource("action=CONFIG_DIFF_HISTORY" + scope
                + ";identical=" + (result != null && result.isIdentical())
                + ";masked=" + (result != null && result.isMasked())
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /**
     * 配置内容全文搜索（2026-11-20 REST 化；编排下沉在服务层，与 MCP search-content
     * 同一份实现）：「按内容找配置」——改了密码/域名，想知道哪些文件里有。
     *
     * <p><b>响应契约（前端已按此实现，字段名不可变）</b>：
     * {@code { keyword, scannedConfigs, matches:[{ namespaceId, group, dataId,
     * lineNumber, preview, secretLine }], truncated, errors:[{ dataId, error }], durationMs }}。
     * 密钥行只回坐标（secretLine=true、preview=null）；命中超 pageSize 或候选超扫描上限
     * 500 份时 truncated=true。
     *
     * <p><b>审计纪律</b>：keyword 很可能**就是被搜的那个密码/口令本身**——只进摘要
     * （digestKeyword），绝不原文入审计串；matches 片段同理不进审计。
     */
    @GetMapping("/search-content")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<Map<String, Object>>> searchContent(
            @RequestParam String keyword,
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String group,
            @RequestParam(defaultValue = "20") int pageSize,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "keyword", "namespaceId", "group", "pageSize");
        if (keyword.trim().isEmpty()) {
            // 与 @RequestParam 缺参同级的 400：空白关键词没有搜索语义
            throw new BizException("keyword 必填（配置原文的子串匹配关键词）");
        }
        // REST 侧页护栏：默认 20、上限 50（与 MCP search-content 同一副常量语义；
        // MCP 超限直接 -32602，REST 收敛到上限——两面的既有约定不同，各自保留）
        int size = pageSize <= 0 ? SEARCH_DEFAULT_PAGE_SIZE
                : Math.min(pageSize, SEARCH_MAX_PAGE_SIZE);
        String scope = ";namespace=" + safe(namespaceId)
                + ";group=" + safe(group)
                + ";" + auditDigestService.digestKeyword(keyword);
        auditEnrichment.setResource("action=CONFIG_SEARCH_CONTENT" + scope + ";status=STARTED");
        boolean usedPgSnapshot = false;
        ConfigContentSearchResult result;
        if (snapshotStore != null && snapshotStore.countAll() > 0L) {
            List<String> nsFilter = isBlank(namespaceId) ? null : Collections.singletonList(namespaceId.trim());
            result = snapshotStore.searchContent(
                    keyword, null, nsFilter, group, true,
                    io.github.dengmeiluan.infra.mcp.key.McpCredentialScope.FULL, size + 1);
            usedPgSnapshot = true;
        } else {
            result = service.searchContent(keyword, namespaceId, group);
        }

        List<Map<String, Object>> matches = new ArrayList<>();
        List<ConfigContentSearchResult.Match> all = result.getMatches();
        for (ConfigContentSearchResult.Match match
                : all.subList(0, Math.min(size, all.size()))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("namespaceId", match.getNamespaceId());
            row.put("group", match.getGroup());
            row.put("dataId", match.getDataId());
            row.put("lineNumber", match.getLineNumber());
            // 密钥行 preview=null（坐标-only）：契约要求字段恒在、值可空
            row.put("preview", match.getPreview());
            row.put("secretLine", match.isSecretLine());
            matches.add(row);
        }
        List<Map<String, Object>> errors = new ArrayList<>();
        for (ConfigContentSearchResult.SearchError error : result.getErrors()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("dataId", error.getDataId());
            row.put("error", error.getError());
            errors.add(row);
        }
        boolean truncated = all.size() > size || result.isScanLimited();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("keyword", keyword.trim());
        body.put("scannedConfigs", result.getScannedConfigs());
        body.put("matches", matches);
        body.put("truncated", truncated);
        body.put("errors", errors);
        body.put("durationMs", result.getDurationMs());
        body.put("source", usedPgSnapshot ? "pg-snapshot" : "nacos-live");
        if (snapshotSyncService != null) {
            body.put("snapshotStatus", snapshotSyncService.getSyncStatus());
        }

        int matchCount = matches.size();
        auditEnrichment.setOutcomeCounts(matchCount, matchCount, 0, 0);
        auditEnrichment.setResource("action=CONFIG_SEARCH_CONTENT" + scope
                + ";scanned=" + result.getScannedConfigs()
                + ";matchCount=" + all.size()
                + ";truncated=" + truncated
                + ";status=SUCCESS");
        return noStore(Result.ok(body));
    }

    private io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore snapshotStore;
    private io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotSyncService snapshotSyncService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSnapshotComponents(
            io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore snapshotStore,
            io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotSyncService snapshotSyncService) {
        this.snapshotStore = snapshotStore;
        this.snapshotSyncService = snapshotSyncService;
    }

    @GetMapping("/snapshot/status")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<Map<String, Object>>> snapshotStatus() {
        if (snapshotSyncService == null) {
            Map<String, Object> fallback = new LinkedHashMap<String, Object>();
            fallback.put("available", Boolean.FALSE);
            return noStore(Result.ok(fallback));
        }
        Map<String, Object> status = new LinkedHashMap<String, Object>(snapshotSyncService.getSyncStatus());
        status.put("available", Boolean.TRUE);
        return noStore(Result.ok(status));
    }

    @PostMapping("/snapshot/sync")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<Map<String, Object>>> syncSnapshotNow() {
        if (snapshotSyncService == null) {
            Map<String, Object> fallback = new LinkedHashMap<String, Object>();
            fallback.put("triggered", Boolean.FALSE);
            fallback.put("reason", "SNAPSHOT_NOT_ENABLED");
            return noStore(Result.ok(fallback));
        }
        return noStore(Result.ok(snapshotSyncService.triggerManualSync()));
    }

    /** search-content 默认页大小（与 MCP 面同一副护栏）。 */
    private static final int SEARCH_DEFAULT_PAGE_SIZE = 20;
    private static final int SEARCH_MAX_PAGE_SIZE = 50;

    /**
     * 某份配置的当前监听者列表（2026-11-20）：「改了配置，哪些实例还没收到」。
     *
     * <p><b>能力探测 + 诚实降级</b>（判例同 /history）：数据面不支持监听者查询时抛
     * {@code LISTENER_NOT_AVAILABLE}——这里映射 409（请求没错、资源也在，是**当前数据面
     * 不具备**该能力），与「没有实例在监听」（200 空列表）严格区分，前端不得把前者
     * 渲染成空列表。映射落在本方法而非共享 Advice：Advice 归全体 infra controller 所有，
     * 本次的改动面约定不外扩；响应体形状（Result + InfrastructureErrorVO）与 Advice
     * 逐字段一致，调用方无感。返回类型因此放宽为 {@code ResponseEntity<?>}
     * （成功体 Result&lt;ListenersVO&gt;、409 体 Result&lt;ErrorVO&gt;，两形并存）。
     */
    @GetMapping("/listeners")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<?> listeners(
            @RequestParam String namespaceId,
            @RequestParam(required = false) String group,
            @RequestParam String dataId,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "namespaceId", "group", "dataId");
        String scope = ";namespace=" + namespaceId
                + ";group=" + safe(group)
                + ";dataIdDigest=" + auditDigestService.digestKeyword(dataId);
        auditEnrichment.setResource("action=CONFIG_LISTENERS" + scope + ";status=STARTED");
        try {
            InfrastructureConfigListenersVO result =
                    service.listConfigListeners(namespaceId, group, dataId);
            int count = result == null || result.getListeners() == null
                    ? 0 : result.getListeners().size();
            auditEnrichment.setOutcomeCounts(count, count, 0, 0);
            auditEnrichment.setResource("action=CONFIG_LISTENERS" + scope
                    + ";listenerCount=" + count + ";status=SUCCESS");
            return noStore(Result.ok(result));
        } catch (InfrastructureConfigCenterException ex) {
            if (ex.getErrorCode() != InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE) {
                // 其余错误码（命名空间不可见/超时/不存在）语义与既有端点一致，走 Advice
                throw ex;
            }
            // 409 判例：与「没有监听者」（200 空列表）和「数据面超时」（504）都必须可区分
            auditEnrichment.setErrorCode(ex.getCode());
            InfrastructureErrorVO data = new InfrastructureErrorVO(
                    ex.getCode(), "Config listeners are not available on this data plane");
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .cacheControl(CacheControl.noStore())
                    .body(new Result<>(HttpStatus.CONFLICT.value(), data.getMessage(), data));
        }
    }

    /**
     * 配置→资源位置反查（2026-11-22）：「这份配置被哪些资源位置引用」——资源位置 VO 的
     * →配置跳转早已有，本端点补反向关联（事实源 infra_resource_catalog 位置行，
     * dataId 精确匹配），替代前端此前唯一的 dataId 子串检索近似路。
     *
     * <p><b>双权</b>：端点钉 {@code infra:config:view}（本控制器读路径一致权限点）；
     * 资源侧读权限经 {@link InfrastructureAccessScope} 交服务层裁决（复用既有判据链，
     * 不自造）——缺资源读权限不 403，回 {@code accessible:false} 空列表诚实降级
     * （「看不了资源目录」与「没有引用」必须可区分，前端两态分开渲染）。
     *
     * <p><b>坐标契约</b>：dataId 必填（缺/空白 400）；group 可空=任意分组；
     * namespaceId 可空=任意命名空间。limit 默认 20、上限 50（超限收敛到上限，
     * search-content 的 REST 侧同档判例）。
     *
     * <p><b>fail-closed</b>：查询异常不 500——空列表 + errorCode（VO 三态契约见
     * {@link InfrastructureConfigReferencingResourcesVO}）。
     *
     * <p><b>审计纪律</b>：与 /config 同链——dataId 走摘要（digestKeyword），原文绝不进审计串。
     */
    @GetMapping("/referencing-resources")
    @PreAuthorize("hasAuthority('infra:config:view')")
    public ResponseEntity<Result<InfrastructureConfigReferencingResourcesVO>> referencingResources(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String group,
            @RequestParam String dataId,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request,
                "namespaceId", "group", "dataId", "limit");
        if (isBlank(dataId)) {
            // 与 @RequestParam 缺参同级的 400：空白 dataId 没有反查语义（不精确匹配任何坐标）
            throw new BizException("dataId 必填（引用资源反查的精确匹配坐标）");
        }
        int size = limit <= 0 ? REFERENCING_DEFAULT_PAGE_SIZE
                : Math.min(limit, REFERENCING_MAX_PAGE_SIZE);
        String scope = ";namespace=" + safe(namespaceId)
                + ";group=" + safe(group)
                + ";dataIdDigest=" + auditDigestService.digestKeyword(dataId);
        auditEnrichment.setResource("action=CONFIG_REFERENCING_RESOURCES" + scope
                + ";status=STARTED");
        InfrastructureConfigReferencingResourcesVO result =
                service.listReferencingResources(namespaceId, group, dataId, size,
                        accessScope());
        int count = result == null || result.getResources() == null
                ? 0 : result.getResources().size();
        auditEnrichment.setOutcomeCounts(count, count, 0, 0);
        auditEnrichment.setResource("action=CONFIG_REFERENCING_RESOURCES" + scope
                + ";resourceCount=" + count
                + ";accessible=" + (result == null || result.isAccessible())
                + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    /** 反查 limit 护栏（默认 20、上限 50——与 search-content REST 侧同档）。 */
    private static final int REFERENCING_DEFAULT_PAGE_SIZE = 20;
    private static final int REFERENCING_MAX_PAGE_SIZE = 50;

    /**
     * 资源侧权限判据（InfrastructureResourceLocatorController.accessScope 同构）：
     * 从安全上下文取权限串装 {@link InfrastructureAccessScope}——configAllowed 位
     * 本端点用不到（反查是只读），一并装配保持判据对象与资源域同形。
     */
    private InfrastructureAccessScope accessScope() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Collection<? extends GrantedAuthority> authorities = authentication == null
                ? Collections.emptyList() : authentication.getAuthorities();
        return new InfrastructureAccessScope(
                containsAuthority(authorities, RESOURCE_VIEW),
                containsAuthority(authorities, RESOURCE_CONFIG));
    }

    /** 资源侧写权限点（AccessScope 第二位装配用；反查只读，本端点不消费该位）。 */
    private static final String RESOURCE_CONFIG = "infra:resource-locator:config";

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
