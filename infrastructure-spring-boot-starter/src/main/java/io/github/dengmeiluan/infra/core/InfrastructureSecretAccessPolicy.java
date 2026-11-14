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
        if (resolved == null
                || resolved.getState() != SecretState.AVAILABLE) {
            return InfrastructureSecretCapabilities.empty();
        }
        InfrastructureProductDescriptor descriptor =
                productRegistry.describeOrUnknown(resolved.getProductType());
        if (supportsReadOnlyPrefix(descriptor)
                && "READ_ONLY_PREFIX".equals(resolved.getSafeFields().get("credentialMode"))) {
            // 第五十三轮（可疑点 3 收口·透明化）：ro 直通绕过来源白名单与环境闸门
            // 是 2.0.21 设计（账号只读凭据，泄露风险低），但必须留痕可审计——
            // WARN 级（logback 吞 INFO 纪律），不改变放行行为。
            log.warn("[RO-BYPASS] capabilities granted via READ_ONLY_PREFIX channel "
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

    private static boolean supportsReadOnlyPrefix(InfrastructureProductDescriptor descriptor) {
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
    }

    public void requireCopyAllowed(ResolvedInfrastructureConnection resolved, String format) {
        if (!capabilitiesFor(resolved).allowsCopy(format)) {
            throw new BizException("复制格式不受支持");
        }
    }

    /**
     * Production credential handoff (SAFE-06/SAFE-10) is decided in three steps:
     * a fresh PROVEN_READ_WRITE proof always refuses the handoff because the
     * account demonstrably exceeds the observe-only delivery contract, and this
     * evidence takes precedence over any annotation; a connection annotated
     * credentialMode=READ_ONLY_PREFIX is released without further proof because
     * the account can only read by construction; anything else stays fail-closed
     * and requires a fresh PROVEN_OBSERVE_ONLY proof. Non-production domains
     * keep the existing behaviour.
     */
    public void requireHandoffAllowed(ResolvedInfrastructureConnection resolved,
                                      PermissionProofFact proof,
                                      String credentialDomain,
                                      Instant now) {
        if (!"PROD".equals(credentialDomain)) {
            return;
        }
        if (proof != null
                && PermissionProofFact.PROVEN_READ_WRITE.equals(proof.getProofStatus())) {
            throw new BizException("生产凭据交付需要有效的只读权限证明");
        }
        if (resolved != null
                && "READ_ONLY_PREFIX".equals(resolved.getSafeFields().get("credentialMode"))) {
            // 第五十三轮（可疑点 3 收口·透明化）：PROD 域 ro 直通免 proof 同样留痕
            log.warn("[RO-BYPASS] PROD handoff allowed via READ_ONLY_PREFIX channel "
                            + "sourceKey={} productType={}",
                    resolved.getSource().getConnectionSourceKey(), resolved.getProductType());
            return;
        }
        if (proof == null
                || !PermissionProofFact.PROVEN_OBSERVE_ONLY.equals(proof.getProofStatus())
                || proof.isExpired(now)) {
            throw new BizException("生产凭据交付需要有效的只读权限证明");
        }
    }
}
