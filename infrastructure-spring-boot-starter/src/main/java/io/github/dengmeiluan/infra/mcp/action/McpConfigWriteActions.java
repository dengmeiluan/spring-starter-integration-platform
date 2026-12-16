package io.github.dengmeiluan.infra.mcp.action;

import io.github.dengmeiluan.infra.mcp.McpProductionGuard;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigDeleteResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigPublishResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigRollbackResult;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;

import static io.github.dengmeiluan.infra.mcp.action.McpActionArguments.*;
import static io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard.*;
import static io.github.dengmeiluan.infra.mcp.action.McpConfigFailures.*;

/** Controlled configuration publish, delete and rollback with the existing CAS and safety guards. */
public final class McpConfigWriteActions {

    private final McpActionServices services;

    public McpConfigWriteActions(McpActionServices services) {
        this.services = services;
    }

    public Object invoke(McpPrincipal principal, String action, Map<String, Object> args) {
        if ("publish-config".equals(action)) {
            /*
             * 2026-11-21 配置写路径：发布一份配置全文（唯一写动作）。
             * 门禁四道与 REST POST /config-center/publish 的双权同构：allow-write
             * （key 总闸）+ infra:config:write（域权限；view 已由本工具分支共性把住）
             * + per-key ns 作用域（带 namespaceId 的 action 分派前判定）+ confirm=true
             * （缺 -32602，判例 :2233-2239）。生产拒不在 MCP 层重复——服务层按
             * 「生产命名空间且 allow-publish-production=false → PRODUCTION_PUBLISH_FORBIDDEN」
             * 承担（REST/MCP 同一条链，McpProductionGuard 的硬不变量不覆盖这条）。
             * PUBLISH_CONFLICT → -32603 如实带码（JSON-RPC 无 409 家族；语义=刷新重试，
             * 不是要上报的事故）。content 绝不回显、绝不进审计（argsDigest 整值打码）。
             */
            requireWrite(principal);
            requirePermission(principal, CONFIG_CENTER_VIEW);
            requirePermission(principal, CONFIG_CENTER_WRITE);
            String namespaceId = requireText(args, "namespaceId");
            String dataId = requireText(args, "dataId");
            String content = requireText(args, "content");
            String baseMd5 = requireBaseMd5(args);
            requireConfigNamespaceAllowed(principal, namespaceId);
            requireConfirm(args);
            // P0 绝对红线：无论宿主配置如何，MCP 永远禁止向生产/public/未知命名空间写入配置
            requireNonProductionConfigWrite(namespaceId, services.configCenterService);
            InfrastructureConfigPublishRequest request = new InfrastructureConfigPublishRequest();
            request.setNamespaceId(namespaceId);
            request.setGroup(str(args, "group"));
            request.setDataId(dataId);
            request.setContent(content);
            request.setBaseMd5(baseMd5);
            // 2026-11-22 灰度发布（betaIps 全链）：可选透传（缺省 null=正式发布）。
            // 形态校验/守卫链/审计 BETA 标记全在 service 层（与 REST 同一条链，
            // MCP 面不重复裁决——同门判例）；本层只保证「不认识的形态原样交给
            // service 拒」，绝不在 MCP 层静默丢弃 betaIps（那会把灰度变成全量）。
            request.setBetaIps(str(args, "betaIps"));
            InfrastructureConfigPublishResult published;
            try {
                published = services.configCenterService.publish(request);
            } catch (InfrastructureConfigCenterException ex) {
                throw publishFailureToRpc(ex);
            }
            // R143：全分支 Map。回执只回坐标 + 新 md5（下一次的 baseMd5）+ 服务端时刻，
            // content 结构性不回显。
            Map<String, Object> receipt = new LinkedHashMap<String, Object>();
            receipt.put("namespaceId", published.getNamespaceId());
            receipt.put("group", published.getGroup());
            receipt.put("dataId", published.getDataId());
            receipt.put("md5", published.getMd5());
            receipt.put("publishedAtEpochMs", Long.valueOf(published.getPublishedAtEpochMs()));
            return receipt;
        }
        if ("delete-config".equals(action)) {
            /*
             * 2026-11-21 波10 DELETE 链：删除一份配置。门禁四道与 publish-config
             * 完全镜像：allow-write（key 总闸）+ infra:config:write（域权限，view 已由
             * 分支共性把住）+ per-key ns 作用域 + confirm=true。生产拒删由服务层承担
             * （独立开关 allow-delete-production，与 allow-publish-production 分开）。
             *
             * expectedMd5 在 MCP 面**必传**（REST 面可空）：REST 的空=无锁删除是
             * UI 流程里「用户看着原文点删除」的明知而为；模型调用没有这个语境——
             * 漏传这一道就等于允许模型盲删任意版本（调用方看不到的并发修改会一起
             * 被删掉）。取码通道与 publish 同源：get-config/get-configs 回执的 md5。
             * DELETE_CONFLICT → -32603 如实带码（语义=重取 md5 再试或放弃）。
             */
            requireWrite(principal);
            requirePermission(principal, CONFIG_CENTER_VIEW);
            requirePermission(principal, CONFIG_CENTER_WRITE);
            String namespaceId = requireText(args, "namespaceId");
            String dataId = requireText(args, "dataId");
            String expectedMd5 = requireExpectedMd5(args);
            requireConfigNamespaceAllowed(principal, namespaceId);
            requireConfirm(args);
            // P0 绝对红线：无论宿主配置如何，MCP 永远禁止删除生产/public/未知命名空间配置
            requireNonProductionConfigWrite(namespaceId, services.configCenterService);
            InfrastructureConfigDeleteRequest request = new InfrastructureConfigDeleteRequest();
            request.setNamespaceId(namespaceId);
            request.setGroup(str(args, "group"));
            request.setDataId(dataId);
            request.setExpectedMd5(expectedMd5);
            InfrastructureConfigDeleteResult deleted;
            try {
                deleted = services.configCenterService.deleteConfig(request);
            } catch (InfrastructureConfigCenterException ex) {
                throw deleteFailureToRpc(ex);
            }
            // R143：全分支 Map。回执只回坐标 + 被删内容 md5 + 服务端时刻。
            Map<String, Object> receipt = new LinkedHashMap<String, Object>();
            receipt.put("namespaceId", deleted.getNamespaceId());
            receipt.put("group", deleted.getGroup());
            receipt.put("dataId", deleted.getDataId());
            receipt.put("deletedMd5", deleted.getDeletedMd5());
            receipt.put("deletedAtEpochMs", Long.valueOf(deleted.getDeletedAtEpochMs()));
            return receipt;
        }
        if ("rollback-config".equals(action)) {
            /*
             * 2026-11-22 波14 W-J3：一键回滚（写动作，守卫链全复用 REST POST /rollback
             * 的服务层链——public 两道红线/组白名单/生产开关（与发布同门
             * allow-publish-production）都在 service.rollback 内承担，MCP 层不重复裁决
             * 也不放松任何一道）。门禁四道与 publish-config/delete-config 完全镜像：
             * allow-write（key 总闸）+ 双权（view 已由分支共性把住 + write）+ per-key ns
             * 作用域 + confirm=true（照 delete-config 形态——回滚是覆盖写，模型调用
             * 没有「看着原文点确认」的语境）。expectedMd5 **必填**（REST 面也必填——
             * 回滚没有「可空=无锁」契约位，绝不无锁盲滚盖掉别人的新版本）。
             * ROLLBACK_CONFLICT → -32603 如实带码（语义=重新 get-config 取新 md5 再试）。
             * 审计 opType=ROLLBACK 在服务层落账；本层 argsDigest 由 handler 统一留档
             * （expectedMd5 非敏感键名、不命中敏感片段表——MD5 摘要本身不含原文）。
             */
            requireWrite(principal);
            requirePermission(principal, CONFIG_CENTER_VIEW);
            requirePermission(principal, CONFIG_CENTER_WRITE);
            String namespaceId = requireText(args, "namespaceId");
            String dataId = requireText(args, "dataId");
            String expectedMd5 = requireExpectedMd5(args);
            long nid = requireLong(args, "nid");
            if (nid < 1) {
                throw McpException.invalidParams(
                        "nid 必须是正整数历史版本 id（来自 list-history 返回的 records[].nid）");
            }
            requireConfigNamespaceAllowed(principal, namespaceId);
            requireConfirm(args);
            // P0 绝对红线：无论宿主配置如何，MCP 永远禁止回滚生产/public/未知命名空间配置
            requireNonProductionConfigWrite(namespaceId, services.configCenterService);
            InfrastructureConfigRollbackRequest request = new InfrastructureConfigRollbackRequest();
            request.setNamespaceId(namespaceId);
            request.setGroup(str(args, "group"));
            request.setDataId(dataId);
            request.setNid(Long.valueOf(nid));
            request.setExpectedMd5(expectedMd5);
            InfrastructureConfigRollbackResult rolledBack;
            try {
                rolledBack = services.configCenterService.rollback(request);
            } catch (InfrastructureConfigCenterException ex) {
                throw rollbackFailureToRpc(ex);
            }
            // R143：全分支 Map。回执只回坐标 + 回滚源 nid + 回滚后内容 md5 + 服务端时刻。
            Map<String, Object> receipt = new LinkedHashMap<String, Object>();
            receipt.put("namespaceId", rolledBack.getNamespaceId());
            receipt.put("group", rolledBack.getGroup());
            receipt.put("dataId", rolledBack.getDataId());
            receipt.put("nid", Long.valueOf(rolledBack.getNid()));
            receipt.put("md5", rolledBack.getMd5());
            receipt.put("rolledBackAtEpochMs", Long.valueOf(rolledBack.getRolledBackAtEpochMs()));
            return receipt;
        }
        throw McpException.actionUnsupported("infra_config_write", action);
    }

}
