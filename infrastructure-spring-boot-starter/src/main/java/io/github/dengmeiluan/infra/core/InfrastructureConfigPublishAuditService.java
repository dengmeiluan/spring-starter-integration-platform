package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 配置发布的 starter 内部审计（2026-11-21 配置写路径）。
 *
 * <p>形态照 {@link InfrastructureConnectionAuditService#recordHandoff}：独立 INTERNAL
 * 事件、resource 摘要式、审计失败被吞——**发布决策**（成功/失败 + 错误码）必须留下
 * 一条独立于 HTTP 切面审计的账，而配置原文绝不能进任何审计串（发布的内容可能就是
 * 新口令本身，复制进日志表等于把配置内容外泄一份）。
 */
@Service
public class InfrastructureConfigPublishAuditService {

    private final InfrastructureAuditLogger auditLogger;

    public InfrastructureConfigPublishAuditService(InfrastructureAuditLogger auditLogger) {
        this.auditLogger = auditLogger;
    }

    /**
     * 记一次发布决策（成功与失败都记）。
     *
     * @param namespaceId 命名空间（坐标短值，直接进审计串）
     * @param group       分组（同上）
     * @param dataId      Data ID——可能很长且带敏感字面（如库名），一律走 SHA-256 摘要
     * @param success     发布是否成功
     * @param errorMsg    失败原因短码（如 PUBLISH_CONFLICT）；成功时传 null
     */
    public void recordPublish(String namespaceId,
                              String group,
                              String dataId,
                              boolean success,
                              String errorMsg) {
        String resource = "config-publish ns=" + clip(namespaceId, 64)
                + " group=" + clip(group, 64)
                + " dataId=" + digest(dataId);
        InfraAuditEvent.Builder event = InfraAuditEvent.builder()
                .module("基础设施")
                .action("CONFIG_PUBLISH")
                .method("INTERNAL")
                .url("/api/infrastructure/config-center/publish")
                .success(success)
                .resource(resource);
        if (!success) {
            event.errorMsg(clip(errorMsg, 64));
        }
        try {
            auditLogger.audit(event.build());
        } catch (RuntimeException ignored) {
            // 审计持久化失败不得把发布内容带进异常路径，也不得影响业务结果回传
        }
    }

    private String clip(String value, int length) {
        if (value == null) {
            return "";
        }
        String safe = value.replaceAll("[^A-Za-z0-9._-]", "_");
        return safe.length() <= length ? safe : safe.substring(0, length);
    }

    private String digest(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(
                    (value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(12);
            for (int index = 0; index < 6; index++) {
                result.append(String.format("%02x", bytes[index] & 0xff));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    /*
     * 摘要口径说明（2026-11-21 兵蚁 P3-2）：本 INTERNAL 账用 SHA-256 前 6 字节（48bit，
     * 审计定位用途足够，十万级条目碰撞 ~1e-5 且不构成安全边界——只用于人工对账）。
     * 它与 HTTP 切面的 digestKeyword（HMAC + 长度标注）是**两种口径**：跨账对账时
     * 同一 dataId 会呈现两种摘要形态，「对不上」≠「被篡改」。统一两者的成本大于
     * 收益（两条账的消费方与检索键不同），此处点明防后人误判。
     */
}
