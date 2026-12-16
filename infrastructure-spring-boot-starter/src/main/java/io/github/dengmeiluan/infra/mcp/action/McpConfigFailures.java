package io.github.dengmeiluan.infra.mcp.action;


import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.mcp.McpException;

import static io.github.dengmeiluan.infra.mcp.action.McpActionArguments.*;
import static io.github.dengmeiluan.infra.mcp.action.McpActionCache.scopeFingerprint;
import static io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard.*;
import static io.github.dengmeiluan.infra.mcp.action.McpResponseEnvelopeFactory.*;
import static io.github.dengmeiluan.infra.mcp.action.McpConfigFailures.*;

/** Stable, credential-safe MCP error translation for the configuration domain. */
public final class McpConfigFailures {

    private McpConfigFailures() {
    }

    public static McpException publishFailureToRpc(InfrastructureConfigCenterException ex) {
        // 2026-11-21 波10 R182：不再拼 ex.getMessage()——双参构造（translate 包 cause）的
        // message 曾带 Nacos SDK 原文（serverAddr/user 坐标）；异常收口后 message=code，
        // 这里只透 code+固定文案，原文留服务端日志（cause 在异常链上，打堆栈即见）。
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN) {
            // 2026-11-21 用户红线：public 共享命名空间无条件禁写（无开关可放行）。
            // 照 PRODUCTION_PUBLISH_FORBIDDEN 范式 → -32003 forbidden（策略拒绝），
            // 对 agent 的含义=「换非 public 命名空间或走人工流程」，不是参数错。
            return McpException.forbidden(ex.getCode()
                    + "（public 是共享命名空间，严禁写入；无任何开关可放行——"
                    + "请改在业务命名空间发布，或走数据面人工流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PRODUCTION_PUBLISH_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（生产命名空间默认拒发；MCP 面与 REST /config-center/publish 同一条服务层链，"
                    + "infrastructure.config-center.allow-publish-production 由宿主运维决策）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（该配置文件包含脱敏密钥，在控制台与 MCP 面均为只读保护，禁止覆盖发布以防真实凭据被 ****** 覆盖；"
                    + "如需变更请走数据面原生控制台或授权运维流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT) {
            return McpException.internal(ex.getCode()
                    + "——远端内容已被他人修改，请重新 get-config 取新 md5 作 baseMd5 再试（不是事故，重试可自愈）");
        }
        return McpException.internal("数据面错误 " + ex.getCode() + "：" + ex.getSafeMessage());
    }

    public static McpException deleteFailureToRpc(InfrastructureConfigCenterException ex) {
        // 2026-11-21 波10 P2-1：不再拼 ex.getMessage()——异常收口后 message==code，
        // 拼上会呈「DELETE_CONFLICT：DELETE_CONFLICT——…」code 重复两遍；对齐
        // publishFailureToRpc 形态只拼 code+固定文案（原文留服务端日志，见异常链 cause）
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（public 是共享命名空间，删除就是写入、严禁；无任何开关可放行——"
                    + "请改在业务命名空间操作，或走数据面人工流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PRODUCTION_DELETE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（生产命名空间默认拒删；MCP 面与 REST /config-center/delete 同一条服务层链，"
                    + "infrastructure.config-center.allow-delete-production 由宿主运维决策——"
                    + "与发布开关刻意分开：删除恢复只能去数据面控制台捞 history）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（该配置文件包含脱敏密钥，在控制台与 MCP 面均为只读保护，禁止删除以防误删真实凭据；"
                    + "如需下线请走数据面原生控制台或授权运维流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.DELETE_CONFLICT) {
            return McpException.internal(ex.getCode()
                    + "——想删的版本已被他人修改，请重新 get-config 取新 md5 作 expectedMd5 再试"
                    + "（或放弃删除；不是事故，重试可自愈）");
        }
        return McpException.internal("数据面错误 " + ex.getCode() + "：" + ex.getSafeMessage());
    }

    public static McpException rollbackFailureToRpc(InfrastructureConfigCenterException ex) {
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（public 是共享命名空间，回滚就是覆盖写、严禁；无任何开关可放行——"
                    + "请改在业务命名空间操作，或走数据面人工流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PRODUCTION_ROLLBACK_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（生产命名空间默认拒回滚；MCP 面与 REST /config-center/rollback 同一条"
                    + "服务层链，与发布同门开关 infrastructure.config-center.allow-publish-production"
                    + " 由宿主运维决策——回滚是覆盖写，风险同级，一体决策）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（该配置文件包含脱敏密钥，在控制台与 MCP 面均为只读保护，禁止回滚以防覆盖真实凭据；"
                    + "如需回滚请走数据面原生控制台或授权运维流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.ROLLBACK_CONFLICT) {
            return McpException.internal(ex.getCode()
                    + "——想覆盖的基线已被他人修改，请重新 get-config 取新 md5 作 expectedMd5 再试"
                    + "（不是事故，重试可自愈；绝不无锁盲滚盖掉别人的新版本）");
        }
        return McpException.internal("数据面错误 " + ex.getCode() + "：" + ex.getSafeMessage());
    }

    public static McpException configCenterFailureToRpc(InfrastructureConfigCenterException ex) {
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（该配置文件包含脱敏密钥，受写保护禁止通过控制台/MCP 修改、回滚或删除；"
                    + "如需变更请走数据面原生控制台或授权运维流程）");
        }
        return McpException.internal(ex.getCode() + "：配置中心读取失败（稳定码见前；"
                + "报文原文留服务端日志，不透 MCP 面）");
    }
}
