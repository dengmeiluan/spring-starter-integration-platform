package io.github.dengmeiluan.infra.mcp.action;


import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearchResult;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearcher;
import io.github.dengmeiluan.infra.configcenter.ConfigSecretMasker;
import io.github.dengmeiluan.infra.core.JdbcConfigPublishAuditStore;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;

import static io.github.dengmeiluan.infra.mcp.action.McpActionArguments.*;
import static io.github.dengmeiluan.infra.mcp.action.McpActionCache.scopeFingerprint;
import static io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard.*;
import static io.github.dengmeiluan.infra.mcp.action.McpResponseEnvelopeFactory.*;
import static io.github.dengmeiluan.infra.mcp.action.McpConfigFailures.*;

/** Read-only configuration content, metadata, history and reference queries. */
public final class McpConfigReadActions {

    private final McpActionServices services;

    public McpConfigReadActions(McpActionServices services) {
        this.services = services;
    }

    private static final int CONFIG_BATCH_MAX = 10;
    private static final int CONTENT_SEARCH_DEFAULT_PAGE_SIZE = 20;
    private static final int CONTENT_SEARCH_MAX_PAGE_SIZE = 50;
    private static final int AUDIT_DEFAULT_PAGE_SIZE = 10;
    private static final int AUDIT_MAX_PAGE_SIZE = 100;
    private static final int REFERENCING_DEFAULT_LIMIT = 20;
    private static final int REFERENCING_MAX_LIMIT = 50;

    public Object invoke(McpPrincipal principal, String action, Map<String, Object> args) {
        if ("list-namespaces".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            /*
             * per-key ns 作用域边界（2026-11-21）：list-namespaces/list-groups 是
             * 跨命名空间的全局索引，不按 policy.namespaces 过滤（索引行只有目录事实，
             * 无内容）；作用域的执行点在**带 namespaceId 参数的具体 action**（分派前
             * requireConfigNamespaceAllowed fail-closed）。这里不滤也不受限于索引面
             * ——但受限于命名空间内的每一步下钻。
             */
            // 2026-11-21 判例：清单类返回包 {items,count}（结构化返回一律对象，
            // zcode 严格校验 structuredContent 必须对得上 outputSchema）。
            return listEnvelope(services.configCenterService.listNamespaces());
        }
        if ("list-groups".equals(action)) {
            /*
             * 2026-11-19：跨命名空间的分组索引（服务端 60s TTL 缓存）。
             * 为什么单独给这个 action：外部调用方最常问「有哪些分组 / 某关键字下有哪些分组」，
             * 而 list-configs 需要先知道 namespaceId 且只返回 Data ID——两者不能互相替代。
             * 2026-11-21：返回包 {items,count} 信封（同 list-namespaces 判例）。
             * ns 作用域边界同 list-namespaces：全局索引不滤（见上一分支注释）。
             */
            requirePermission(principal, CONFIG_CENTER_VIEW);
            return listEnvelope(services.configCenterService.listGroups(str(args, "keyword")));
        }
        if ("list-configs".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            String namespaceId = str(args, "namespaceId");
            if (namespaceId == null || namespaceId.isEmpty()) {
                throw McpException.invalidParams("namespaceId 必填");
            }
            requireConfigNamespaceAllowed(principal, namespaceId);
            try {
                return services.configCenterService.listConfigs(namespaceId, str(args, "group"),
                        str(args, "keyword"), integer(args, "pageNum", 1),
                        integer(args, "pageSize", 50));
            } catch (InfrastructureConfigCenterException ex) {
                // 2026-11-21 波10 P1-1：读动作域异常收口（同 history/listeners 判例）——
                // 裸抛落 handler 的 INTERNAL_ERROR 固定文案后，调用方连
                // NAMESPACE_NOT_VISIBLE / DATA_PLANE_TIMEOUT 都分辨不出
                throw configCenterFailureToRpc(ex);
            }
        }
        if ("get-config".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            String namespaceId = str(args, "namespaceId");
            String dataId = str(args, "dataId");
            if (namespaceId == null || namespaceId.isEmpty()) {
                throw McpException.invalidParams("namespaceId 必填");
            }
            if (dataId == null || dataId.isEmpty()) {
                throw McpException.invalidParams("dataId 必填");
            }
            requireConfigNamespaceAllowed(principal, namespaceId);
            // 2026-11-20 G1：受限凭据档（非 full）一律过生产纪律脱敏——服务层只对
            // 生产命名空间打码，非生产 *_conn.properties 的 passwd= 明文会原样出参，
            // 受限档 key 只要带 infra:config:view 就能读到，这是「密码永不透出 MCP 面」
            // 铁令的旁路。full 档零变化（联调看真值是既定取舍）。
            // 2026-11-21：回执补 md5（publish-config 乐观锁的取码通道）——对**本 key
            // 实际拿到的 content**（脱敏/截断后）计算，与 REST GET /config 的 ETag 头
            // 同算法同值；受限档 md5 与远端原文必不等 → 发布恒冲突（fail-closed 是设计）。
            try {
                return withContentMd5(maskedConfigContent(principal,
                        services.configCenterService.getConfig(namespaceId, str(args, "group"), dataId)));
            } catch (InfrastructureConfigCenterException ex) {
                // 2026-11-21 波10 P1-1：CONFIG_NOT_FOUND 是取码通道的语义成员
                //（取不到 md5 就没有后续 publish/delete），裸抛会把它淹进
                // INTERNAL_ERROR 固定文案——收口保稳定码
                throw configCenterFailureToRpc(ex);
            }
        }
        if ("get-configs".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            return configCenterBatchGet(principal, args);
        }
        if ("diff".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            String leftNamespaceId = str(args, "leftNamespaceId");
            String leftDataId = str(args, "leftDataId");
            String rightNamespaceId = str(args, "rightNamespaceId");
            if (leftNamespaceId == null || leftNamespaceId.isEmpty()) {
                throw McpException.invalidParams("leftNamespaceId 必填");
            }
            if (leftDataId == null || leftDataId.isEmpty()) {
                throw McpException.invalidParams("leftDataId 必填");
            }
            if (rightNamespaceId == null || rightNamespaceId.isEmpty()) {
                throw McpException.invalidParams("rightNamespaceId 必填");
            }
            requireConfigNamespaceAllowed(principal, leftNamespaceId);
            requireConfigNamespaceAllowed(principal, rightNamespaceId);
            // rightDataId 可空＝自动配对；配不上时返回 paired=false，调用方必须读这个字段，
            // 不能把空 diff 当成「两边一样」。
            // 2026-11-20 G1：diff 的行文本（left/right）是内容出参，与 get-config 同一条封堵线。
            // 2026-11-21 R149：ignoreWhitespace/ignoreComments 可选 boolean（缺省 false）——
            // 排障时过滤注释/缩进漂移；语义边界见 ConfigDiffEngine#diff 的 javadoc。
            try {
                return maskedDiff(principal, services.configCenterService.diffConfig(leftNamespaceId,
                        str(args, "leftGroup"), leftDataId, rightNamespaceId,
                        str(args, "rightGroup"), str(args, "rightDataId"),
                        bool(args, "ignoreWhitespace", false),
                        bool(args, "ignoreComments", false)));
            } catch (InfrastructureConfigCenterException ex) {
                // 2026-11-21 波10 P1-1：同 list-configs/get-config 判例——读动作
                // 域异常收口保稳定码（NAMESPACE_NOT_VISIBLE / DATA_PLANE_TIMEOUT 等）
                throw configCenterFailureToRpc(ex);
            }
        }
        if ("search-content".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            /*
             * 2026-11-27：内容全量扫描每次真打数据面（巡检实测 1790–1940ms，贴 2s 预算）。
             * 15s 复用把「同一关键词的重复问询」降到毫秒；键覆盖全部区分维
             * （关键词/命名空间/分组/页大小），错误不缓存（无效关键词每次都如实报）。
             */
            final Map<String, Object> searchArgs = args;
            final String searchKey = scopeFingerprint(principal) + "|cs|kw=" + str(args, "keyword")
                    + "|ns=" + str(args, "namespaceId") + "|g=" + str(args, "group")
                    + "|ps=" + str(args, "pageSize");
            return services.cache.read(searchKey, new java.util.function.Supplier<Object>() {
                @Override
                public Object get() {
                    return configCenterSearchContent(principal, searchArgs);
                }
            });
        }
        if ("list-history".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            return configCenterHistory(principal, args, false);
        }
        if ("get-history".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            return configCenterHistory(principal, args, true);
        }
        if ("list-listeners".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            return configCenterListeners(principal, args);
        }
        if ("publish-audit".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            return configCenterPublishAudit(principal, args);
        }
        if ("referencing-resources".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            return configCenterReferencingResources(principal, args);
        }
        throw McpException.actionUnsupported("infra_configs", action);
    }
    private Object configCenterBatchGet(McpPrincipal principal, Map<String, Object> args) {
        String namespaceId = str(args, "namespaceId");
        if (namespaceId == null || namespaceId.isEmpty()) {
            throw McpException.invalidParams("namespaceId 必填");
        }
        requireConfigNamespaceAllowed(principal, namespaceId);
        List<String> dataIds = requireDataIds(args);
        String group = str(args, "group");
        List<Map<String, Object>> records = new ArrayList<Map<String, Object>>(dataIds.size());
        int errors = 0;
        for (String dataId : dataIds) {
            Map<String, Object> record = new LinkedHashMap<String, Object>();
            record.put("dataId", dataId);
            try {
                // 2026-11-20 G1：批量逐项与 get-config 同一条封堵线（守卫同链，脱敏也同链）。
                // 2026-11-21：逐项回 md5（与 get-config 同一条取码通道，publish-config 的 baseMd5）。
                InfrastructureConfigContentVO vo = maskedConfigContent(principal,
                        services.configCenterService.getConfig(namespaceId, group, dataId));
                record.put("content", vo.getContent());
                record.put("format", vo.getFormat());
                record.put("sizeBytes", Long.valueOf(vo.getSizeBytes()));
                record.put("truncated", Boolean.valueOf(vo.isTruncated()));
                record.put("masked", Boolean.valueOf(vo.isMasked()));
                record.put("md5", md5Hex(vo.getContent()));
            } catch (InfrastructureConfigCenterException ex) {
                // 领域失败（命名空间不可见/数据面超时/不存在——分组白名单拒也按不存在
                // 报，与服务侧「列表与原文同口径」的刻意混淆一致）：落短码继续下一条
                record.put("error", ex.getCode());
                errors++;
            } catch (RuntimeException ex) {
                // 兜底：意外的运行时异常也不能让整批连坐（隔离是本动作的承诺），
                // 但短码如实标 INTERNAL 提示这是服务端问题而非配置不存在
                record.put("error", "INTERNAL");
                errors++;
            }
            records.add(record);
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("records", records);
        result.put("errors", Integer.valueOf(errors));
        return result;
    }

    private static List<String> requireDataIds(Map<String, Object> args) {
        Object raw = args.get("dataIds");
        if (!(raw instanceof List)) {
            throw McpException.invalidParams("dataIds 必填且必须是字符串数组（1~" + CONFIG_BATCH_MAX
                    + " 条），实际收到: " + (raw == null ? "null" : raw.getClass().getSimpleName()));
        }
        List<?> list = (List<?>) raw;
        if (list.isEmpty()) {
            throw McpException.invalidParams("dataIds 至少 1 条（空数组没有语义，批量取空集=白打一次调用）");
        }
        if (list.size() > CONFIG_BATCH_MAX) {
            throw McpException.invalidParams("dataIds 一次最多 " + CONFIG_BATCH_MAX
                    + " 条（本工具面向排障对比，不是配置导出），实际收到 " + list.size() + " 条");
        }
        List<String> dataIds = new ArrayList<String>(list.size());
        for (Object item : list) {
            if (item == null || String.valueOf(item).trim().isEmpty()) {
                throw McpException.invalidParams("dataIds 含空项（null/空白）：逐项检查后再提交");
            }
            dataIds.add(String.valueOf(item));
        }
        return dataIds;
    }

    private Object configCenterSearchContent(McpPrincipal principal, Map<String, Object> args) {
        String keyword = str(args, "keyword");
        if (keyword == null || keyword.trim().isEmpty()) {
            throw McpException.invalidParams("keyword 必填（配置原文的子串匹配关键词）");
        }
        // 2026-11-21 兵蚁审查补洞（G1 片段出口）：受限口径的 snippet 过生产脱敏器——
        // 密钥行判定只认 marker 词汇，passwd=/pwd=/access_key= 这类行两头都不认时，
        // 40 字符片段会把明文带进模型上下文；与 get-config 的 maskedConfigContent 同一条
        // 「受限口径视一切命名空间按生产纪律」铁律，mask 幂等（已打码片段再过一遍不变）。
        // 2026-11-21 P0 随迁：这里原来自拼 `scope != FULL`，与 restrictedConfigScope 判据
        // 漂移——full+allowlist 的旁路在片段出口同样成立（allowlist 排了 username 的 key
        // 能从片段读到 username 明文）。收敛到同一谓词，不再养第二套判定。
        boolean scopeMasked = restrictedConfigScope(principal);
        String namespaceId = str(args, "namespaceId");
        String group = str(args, "group");
        if (namespaceId != null && !namespaceId.isEmpty()) {
            // per-key ns 作用域：显式收窄到某命名空间时判定（缺省=全部可见命名空间，
            // 全局扫描的坐标命中不受 ns 作用域限制——与 list-namespaces 的索引面边界同口径，
            // 内容面仍受 scopeMasked 的打码总闸约束）。
            requireConfigNamespaceAllowed(principal, namespaceId);
        }
        int pageSize = integer(args, "pageSize", CONTENT_SEARCH_DEFAULT_PAGE_SIZE);
        if (pageSize < 1 || pageSize > CONTENT_SEARCH_MAX_PAGE_SIZE) {
            throw McpException.invalidParams("pageSize 取值 1~" + CONTENT_SEARCH_MAX_PAGE_SIZE
                    + "，实际收到 " + pageSize);
        }

        ConfigContentSearchResult searched;
        try {
            searched = ConfigContentSearcher.search(
                    services.configCenterService, keyword, namespaceId, group);
        } catch (InfrastructureConfigCenterException ex) {
            // 2026-11-21 波10 P1-1：searcher 只吞单份 getConfig 的失败（落 errors 短码），
            // listNamespaces/listConfigs 的域异常在 try 外裸抛——同样收口保稳定码
            throw configCenterFailureToRpc(ex);
        }
        List<ConfigContentSearchResult.Match> all = searched.getMatches();
        List<Map<String, Object>> hits = new ArrayList<Map<String, Object>>(
                Math.min(pageSize, all.size()));
        for (ConfigContentSearchResult.Match match
                : all.subList(0, Math.min(pageSize, all.size()))) {
            Map<String, Object> hit = new LinkedHashMap<String, Object>();
            hit.put("namespaceId", match.getNamespaceId());
            hit.put("group", match.getGroup());
            hit.put("dataId", match.getDataId());
            hit.put("line", Integer.valueOf(match.getLineNumber()));
            if (match.isSecretLine()) {
                hit.put("redacted", Boolean.TRUE);
            } else {
                hit.put("redacted", Boolean.FALSE);
                // 2026-11-21 策略化：allowlist 随 policy 下传三参 mask（片段里的
                // host/username 等键受字段白名单收窄，与 get-config 原文同一条判定）。
                hit.put("snippet", scopeMasked
                        ? ConfigSecretMasker.mask(match.getPreview(), principal.getCredentialScope(),
                                principal.getCredentialPolicy().getFieldAllowlist())
                        : match.getPreview());
            }
            hit.put("masked", Boolean.valueOf(match.isMasked()));
            hits.add(hit);
        }

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("records", hits);
        result.put("total", Integer.valueOf(all.size()));
        StringBuilder hint = new StringBuilder();
        if (all.size() > pageSize) {
            hint.append("命中 ").append(all.size()).append(" 条超出 pageSize，records 只保留前 ")
                    .append(pageSize).append(" 条——加 namespaceId/group 或换更精确的 keyword 收窄。");
        }
        if (searched.isScanLimited()) {
            hint.append("候选配置超过单次扫描上限 ").append(ConfigContentSearcher.SCAN_LIMIT)
                    .append(" 份，只扫了前 ").append(ConfigContentSearcher.SCAN_LIMIT)
                    .append(" 份（total 不是全集口径）——请加 namespaceId/group 收窄后再搜。");
        }
        boolean truncated = hint.length() > 0;
        result.put("truncated", Boolean.valueOf(truncated));
        result.put("errors", Integer.valueOf(searched.getErrors().size()));
        if (truncated) {
            result.put("hint", hint.toString().trim());
        }
        return result;
    }

    private Object configCenterHistory(McpPrincipal principal, Map<String, Object> args, boolean byNid) {
        String namespaceId = requireText(args, "namespaceId");
        String group = requireText(args, "group");
        String dataId = requireText(args, "dataId");
        requireConfigNamespaceAllowed(principal, namespaceId);
        try {
            if (byNid) {
                int nid = integer(args, "nid", -1);
                if (nid < 1) {
                    throw McpException.invalidParams("nid 必填（来自 list-history 返回的 records[].nid）");
                }
                return maskedHistoryContent(principal, services.configCenterService.getHistoryContent(
                        namespaceId, group, dataId, nid));
            }
            return services.configCenterService.listHistory(
                    namespaceId, group, dataId,
                    integer(args, "pageNum", 1), integer(args, "pageSize", 10));
        } catch (InfrastructureConfigCenterException ex) {
            if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE) {
                Map<String, Object> unavailable = new LinkedHashMap<String, Object>();
                unavailable.put("available", Boolean.FALSE);
                unavailable.put("code",
                        InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE.getCode());
                return unavailable;
            }
            // 2026-11-21 波10 R182：不原样上抛——域异常落 handler 会以 INTERNAL_ERROR 拼
            // message（曾含 Nacos 原文坐标）；这里翻译成 -32603 带 stable code，原文留服务端日志
            throw configCenterFailureToRpc(ex);
        }
    }

    private Object configCenterListeners(McpPrincipal principal, Map<String, Object> args) {
        String namespaceId = requireText(args, "namespaceId");
        String group = requireText(args, "group");
        String dataId = requireText(args, "dataId");
        requireConfigNamespaceAllowed(principal, namespaceId);
        try {
            return services.configCenterService.listConfigListeners(namespaceId, group, dataId);
        } catch (InfrastructureConfigCenterException ex) {
            if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE) {
                Map<String, Object> unavailable = new LinkedHashMap<String, Object>();
                unavailable.put("available", Boolean.FALSE);
                unavailable.put("code",
                        InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE.getCode());
                return unavailable;
            }
            // 2026-11-21 波10 R182：同 list-history 判例——翻译成带 stable code 的
            // JSON-RPC 错误，数据面原文绝不透 MCP 面
            throw configCenterFailureToRpc(ex);
        }
    }

    private Object configCenterPublishAudit(McpPrincipal principal, Map<String, Object> args) {
        String namespaceId = str(args, "namespaceId");
        if (namespaceId != null && !namespaceId.isEmpty()) {
            requireConfigNamespaceAllowed(principal, namespaceId);
        }
        int pageNum = integer(args, "pageNum", 1);
        if (pageNum < 1) {
            throw McpException.invalidParams("pageNum 必须 ≥ 1，实际收到 " + pageNum);
        }
        int pageSize = integer(args, "pageSize", AUDIT_DEFAULT_PAGE_SIZE);
        if (pageSize < 1 || pageSize > AUDIT_MAX_PAGE_SIZE) {
            throw McpException.invalidParams("pageSize 取值 1~" + AUDIT_MAX_PAGE_SIZE
                    + "，实际收到 " + pageSize);
        }
        boolean available = services.publishAuditService != null && services.publishAuditService.hasInternalStore();
        List<Map<String, Object>> records = new ArrayList<Map<String, Object>>();
        if (available) {
            for (JdbcConfigPublishAuditStore.PublishAuditRecord row : services.publishAuditService
                    .listPublishAudit(namespaceId, str(args, "group"), str(args, "dataId"),
                            pageSize, (pageNum - 1) * pageSize)) {
                Map<String, Object> item = new LinkedHashMap<String, Object>();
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
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        // false（无内置表）与空列表（没发布过）必须可区分（REST 同判例）
        result.put("available", Boolean.valueOf(available));
        result.put("records", records);
        result.put("pageNum", Integer.valueOf(pageNum));
        result.put("pageSize", Integer.valueOf(pageSize));
        return result;
    }

    private Object configCenterReferencingResources(McpPrincipal principal, Map<String, Object> args) {
        String namespaceId = str(args, "namespaceId");
        if (namespaceId != null && !namespaceId.isEmpty()) {
            requireConfigNamespaceAllowed(principal, namespaceId);
        }
        String dataId = requireText(args, "dataId");
        int limit = integer(args, "limit", REFERENCING_DEFAULT_LIMIT);
        if (limit < 1 || limit > REFERENCING_MAX_LIMIT) {
            throw McpException.invalidParams("limit 取值 1~" + REFERENCING_MAX_LIMIT
                    + "，实际收到 " + limit);
        }
        // REST accessScope() 同构：第一位=资源侧读权限（反查可达性由它裁决），第二位=
        // 资源侧写权限位（反查只读，本动作不消费该位，装配保持判据对象与资源域同形）
        InfrastructureAccessScope access = new InfrastructureAccessScope(
                principal.hasPermission(RESOURCE_VIEW),
                principal.hasPermission(RESOURCE_CONFIG));
        return services.configCenterService.listReferencingResources(
                namespaceId, str(args, "group"), dataId, limit, access);
    }
}
