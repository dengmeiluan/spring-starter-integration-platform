package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry;
import io.github.dengmeiluan.infra.registry.InfrastructureProductDescriptor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class InfrastructureSecretAccessPolicy {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureSecretAccessPolicy.class);

    static final String WRITABLE_SECRET_UI_FORBIDDEN_MESSAGE =
            "生产环境可写连接凭据受安全隔离保护：控制台（含超级管理员）禁止查看、复制或导出明文密码，仅允许已登记生产服务器通过受控内部通道使用";

    private final InfrastructureConnectionPolicy sourceAccessPolicy;
    private final InfrastructureProductCapabilityRegistry productRegistry;

    public InfrastructureSecretAccessPolicy(InfrastructureConnectionPolicy sourceAccessPolicy) {
        this(sourceAccessPolicy, new InfrastructureProductCapabilityRegistry());
    }

    public InfrastructureSecretAccessPolicy(InfrastructureConnectionPolicy sourceAccessPolicy,
                                            InfrastructureProductCapabilityRegistry productRegistry) {
        this.sourceAccessPolicy = Objects.requireNonNull(sourceAccessPolicy,
                "Infrastructure connection policy is required");
        this.productRegistry = Objects.requireNonNull(productRegistry,
                "Infrastructure product capability registry is required");
    }

    public InfrastructureSecretCapabilities capabilitiesFor(
            ResolvedInfrastructureConnection resolved) {
        return capabilitiesFor(resolved, null, null, Instant.now());
    }

    /**
     * Fail-closed 3 参重载：未传环境时按生产域（{@code environment = null}）处理，
     * 绝不向未知环境暴露可写凭据能力。
     */
    public InfrastructureSecretCapabilities capabilitiesFor(
            ResolvedInfrastructureConnection resolved,
            PermissionProofFact proof,
            Instant now) {
        return capabilitiesFor(resolved, proof, null, now);
    }

    /**
     * 2026-12-08 安全收口（2.0.446 仅生产域可写隔离 · Fail-Closed）：
     * <ul>
     *   <li>测试域（{@link EnvironmentDomains#isTestEnvironment(String)}，严格限定 {@code dev}/{@code qa}/{@code uat}）：
     *       恢复研发正常自助能力——支持只读前导通道且标注 {@code READ_ONLY_PREFIX} 放行 {@code ro_passwd} +
     *       {@code READ_ONLY_PROPERTIES}；其余经 {@code sourceAccessPolicy.allowsStandardCredentialAccess} 放行已评审产品字段。</li>
     *   <li>生产域及 {@code null}/空/未知环境（Fail-Closed）：
     *       1) 触发 {@code PROVEN_READ_WRITE} 一票否决，一律返回空能力；
     *       2) 支持只读前导通道（SQL 数据库 / Milvus）的 {@code READ_ONLY_PREFIX} 仅放行 {@code ro_passwd} +
     *          {@code READ_ONLY_PROPERTIES}；
     *       3) 非 {@code READ_WRITE_PREFIX} 的数据库类产品且具备新鲜未过期 {@code PROVEN_OBSERVE_ONLY} 证明
     *          （并经 {@code sourceAccessPolicy.allowsStandardCredentialAccess} 放行），剔除 {@code rw_*} / {@code READ_WRITE_*}；
     *       4) 其余生产可写连接与单账号中间件一律返回空能力。</li>
     * </ul>
     */
    public InfrastructureSecretCapabilities capabilitiesFor(
            ResolvedInfrastructureConnection resolved,
            PermissionProofFact proof,
            String environment,
            Instant now) {
        if (resolved == null
                || resolved.getState() != SecretState.AVAILABLE) {
            return InfrastructureSecretCapabilities.empty();
        }
        InfrastructureProductDescriptor descriptor =
                productRegistry.describeOrUnknown(resolved.getProductType());
        String credentialMode = resolved.getSafeFields() == null
                ? null : resolved.getSafeFields().get("credentialMode");
        if (EnvironmentDomains.isTestEnvironment(environment)) {
            if (supportsReadOnlyPrefix(descriptor)
                    && "READ_ONLY_PREFIX".equals(credentialMode)) {
                log.debug("[RO-BYPASS] capabilities granted via READ_ONLY_PREFIX channel "
                                + "sourceKey={} productType={}",
                        resolved.getSource().getConnectionSourceKey(), resolved.getProductType());
                return reviewedCapabilities(resolved,
                        Collections.singletonList("ro_passwd"),
                        Collections.singletonList("READ_ONLY_PROPERTIES"));
            }
            if (!sourceAccessPolicy.allowsStandardCredentialAccess(resolved.getSource())) {
                return InfrastructureSecretCapabilities.empty();
            }
            if (descriptor.getRevealFields().isEmpty() && descriptor.getCopyFormats().isEmpty()) {
                return InfrastructureSecretCapabilities.empty();
            }
            return reviewedCapabilities(resolved,
                    descriptor.getRevealFields(), descriptor.getCopyFormats());
        }
        // Production domain (or null / blank / unknown environment — fail-closed):
        if (proof != null
                && PermissionProofFact.PROVEN_READ_WRITE.equals(proof.getProofStatus())) {
            return InfrastructureSecretCapabilities.empty();
        }
        if (supportsReadOnlyPrefix(descriptor)
                && "READ_ONLY_PREFIX".equals(credentialMode)) {
            // 列表/能力评估走 DEBUG 防日志风暴；实际 reveal / copy / handoff 动作仍落 WARN 留痕
            log.debug("[RO-BYPASS] capabilities granted via READ_ONLY_PREFIX channel "
                            + "sourceKey={} productType={}",
                    resolved.getSource().getConnectionSourceKey(), resolved.getProductType());
            return reviewedCapabilities(resolved,
                    Collections.singletonList("ro_passwd"),
                    Collections.singletonList("READ_ONLY_PROPERTIES"));
        }
        if (descriptor.isDatabase()
                && !"READ_WRITE_PREFIX".equals(credentialMode)
                && isFreshObserveOnly(proof, now)
                && sourceAccessPolicy.allowsStandardCredentialAccess(resolved.getSource())) {
            List<String> readOnlyReveal = filterReadOnlyFields(descriptor.getRevealFields());
            List<String> readOnlyCopy = filterReadOnlyFormats(descriptor.getCopyFormats());
            if (readOnlyReveal.isEmpty() && readOnlyCopy.isEmpty()) {
                return InfrastructureSecretCapabilities.empty();
            }
            return reviewedCapabilities(resolved, readOnlyReveal, readOnlyCopy);
        }
        return InfrastructureSecretCapabilities.empty();
    }

    static boolean supportsReadOnlyPrefix(InfrastructureProductDescriptor descriptor) {
        // Read-only prefixed accounts exist only on the SQL databases whose full
        // credential contract includes READ_WRITE_PROPERTIES (MySQL/PostgreSQL family).
        // 20260921 裁决扩展：Milvus 双账号形态（ro_/rw_ 键，解析器同产
        // READ_ONLY_PREFIX 标注）走同一只读直通——只交付 ro_passwd +
        // READ_ONLY_PROPERTIES 只读制品；单一 password / AK-SK 形态产品
        // （Redis/MQ/ES 等，无只读语义）仍不在列，凭证一律不交付、仅暴露地址。
        return (descriptor.isDatabase()
                && descriptor.getCopyFormats().contains("READ_WRITE_PROPERTIES"))
                || "MILVUS".equals(descriptor.getProductKey());
    }

    static boolean isFreshObserveOnly(PermissionProofFact proof, Instant now) {
        Instant effectiveNow = now == null ? Instant.now() : now;
        return proof != null
                && PermissionProofFact.PROVEN_OBSERVE_ONLY.equals(proof.getProofStatus())
                && !proof.isExpired(effectiveNow);
    }

    private static List<String> filterReadOnlyFields(List<String> fields) {
        List<String> filtered = new ArrayList<>();
        for (String field : fields) {
            if (field != null && !field.startsWith("rw_")) {
                filtered.add(field);
            }
        }
        return filtered;
    }

    private static List<String> filterReadOnlyFormats(List<String> formats) {
        List<String> filtered = new ArrayList<>();
        for (String format : formats) {
            if (format != null && !format.contains("READ_WRITE")) {
                filtered.add(format);
            }
        }
        return filtered;
    }

    private InfrastructureSecretCapabilities reviewedCapabilities(
            ResolvedInfrastructureConnection resolved,
            List<String> revealAllowlist,
            List<String> copyAllowlist) {
        List<String> revealFields = new ArrayList<>();
        for (String field : revealAllowlist) {
            if (resolved.supportsReveal(field)) {
                revealFields.add(field);
            }
        }
        List<String> copyFormats = new ArrayList<>();
        for (String format : copyAllowlist) {
            if (resolved.supportsCopy(format)) {
                copyFormats.add(format);
            }
        }
        return InfrastructureSecretCapabilities.of(revealFields, copyFormats);
    }

    public void requireRevealAllowed(ResolvedInfrastructureConnection resolved, String field) {
        if (!capabilitiesFor(resolved).allowsReveal(field)) {
            throw new BizException("秘密字段不可用");
        }
        logRoBypassActionIfApplicable("reveal", field, resolved);
    }

    public void requireCopyAllowed(ResolvedInfrastructureConnection resolved, String format) {
        if (!capabilitiesFor(resolved).allowsCopy(format)) {
            throw new BizException("复制格式不受支持");
        }
        logRoBypassActionIfApplicable("copy", format, resolved);
    }

    public void requireUiReadOnlyRevealAllowed(ResolvedInfrastructureConnection resolved,
                                             PermissionProofFact proof,
                                             String environment,
                                             String field,
                                             Instant now) {
        InfrastructureSecretCapabilities capabilities =
                capabilitiesFor(resolved, proof, environment, now);
        if (capabilities.allowsReveal(field)) {
            logRoBypassActionIfApplicable("reveal", field, resolved);
            return;
        }
        if (!EnvironmentDomains.isTestEnvironment(environment)
                && resolved != null
                && resolved.getState() == SecretState.AVAILABLE
                && (capabilities.getAllowedRevealFields().isEmpty()
                        || resolved.supportsReveal(field)
                        || isWritableFieldSelector(field))) {
            throw writableDenied(resolved, environment, field);
        }
        throw new BizException("秘密字段不可用");
    }

    public void requireUiReadOnlyCopyAllowed(ResolvedInfrastructureConnection resolved,
                                           PermissionProofFact proof,
                                           String environment,
                                           String format,
                                           Instant now) {
        InfrastructureSecretCapabilities capabilities =
                capabilitiesFor(resolved, proof, environment, now);
        if (capabilities.allowsCopy(format)) {
            logRoBypassActionIfApplicable("copy", format, resolved);
            return;
        }
        if (!EnvironmentDomains.isTestEnvironment(environment)
                && resolved != null
                && resolved.getState() == SecretState.AVAILABLE
                && (capabilities.getAllowedCopyFormats().isEmpty()
                        || resolved.supportsCopy(format)
                        || isWritableCopySelector(format))) {
            throw writableDenied(resolved, environment, format);
        }
        throw new BizException("复制格式不受支持");
    }

    private void logRoBypassActionIfApplicable(String action,
                                               String target,
                                               ResolvedInfrastructureConnection resolved) {
        if (resolved == null || resolved.getSafeFields() == null) {
            return;
        }
        if (!"READ_ONLY_PREFIX".equals(resolved.getSafeFields().get("credentialMode"))) {
            return;
        }
        InfrastructureProductDescriptor descriptor =
                productRegistry.describeOrUnknown(resolved.getProductType());
        if (supportsReadOnlyPrefix(descriptor)) {
            log.warn("[RO-BYPASS] {} target={} allowed via READ_ONLY_PREFIX channel sourceKey={} productType={}",
                    action,
                    target,
                    resolved.getSource() == null ? "-" : resolved.getSource().getConnectionSourceKey(),
                    resolved.getProductType());
        }
    }

    /**
     * Production-only credential handoff guard (2.0.446 Fail-Closed):
     * {@code TEST} domain passes for normal developer self-service; {@code PROD} or any
     * null/blank/unknown domain fails closed — a {@code PROVEN_READ_WRITE} proof always
     * refuses handoff, {@code READ_ONLY_PREFIX} on a supported product is released when
     * not {@code PROVEN_READ_WRITE}, a non-RW-prefixed database with a fresh
     * {@code PROVEN_OBSERVE_ONLY} proof is released, and anything else throws
     * {@link WritableSecretAccessDeniedException}.
     */
    public void requireHandoffAllowed(ResolvedInfrastructureConnection resolved,
                                      PermissionProofFact proof,
                                      String credentialDomain,
                                      Instant now) {
        if (EnvironmentDomains.DOMAIN_TEST.equalsIgnoreCase(credentialDomain)) {
            return;
        }
        Instant effectiveNow = now == null ? Instant.now() : now;
        if (proof != null
                && PermissionProofFact.PROVEN_READ_WRITE.equals(proof.getProofStatus())) {
            throw writableDenied(resolved, credentialDomain, "handoff");
        }
        if (resolved == null) {
            throw writableDenied(null, credentialDomain, "handoff");
        }
        InfrastructureProductDescriptor descriptor =
                productRegistry.describeOrUnknown(resolved.getProductType());
        String credentialMode = resolved.getSafeFields() == null
                ? null : resolved.getSafeFields().get("credentialMode");
        if (supportsReadOnlyPrefix(descriptor)
                && "READ_ONLY_PREFIX".equals(credentialMode)) {
            // 第五十三轮（可疑点 3 收口·透明化）：ro 直通免 proof 同样留痕
            log.warn("[RO-BYPASS] {} handoff allowed via READ_ONLY_PREFIX channel "
                            + "sourceKey={} productType={}",
                    credentialDomain,
                    resolved.getSource().getConnectionSourceKey(),
                    resolved.getProductType());
            return;
        }
        if (descriptor.isDatabase()
                && !"READ_WRITE_PREFIX".equals(credentialMode)
                && isFreshObserveOnly(proof, effectiveNow)) {
            return;
        }
        throw writableDenied(resolved, credentialDomain, "handoff");
    }

    private static boolean isWritableFieldSelector(String field) {
        return field != null && field.startsWith("rw_");
    }

    private static boolean isWritableCopySelector(String format) {
        return format != null && format.contains("READ_WRITE");
    }

    private static WritableSecretAccessDeniedException writableDenied(
            ResolvedInfrastructureConnection resolved,
            String environment,
            String target) {
        String connectionId = resolved == null || resolved.getSource() == null
                ? null : resolved.getSource().getConnectionId();
        String productType = resolved == null ? null : resolved.getProductType();
        return new WritableSecretAccessDeniedException(
                WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN,
                WRITABLE_SECRET_UI_FORBIDDEN_MESSAGE,
                connectionId,
                environment,
                productType,
                target);
    }
}
