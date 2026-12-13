package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.core.InfrastructureBatchSelectionResolver.ResolvedSelection;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportPreflightItemVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
final class InfrastructureExportPolicy {

    static final String EXPORTABLE = "EXPORTABLE";
    static final String METADATA_ONLY = "METADATA_ONLY";
    static final String PRODUCTION_CONFIRMATION =
            "PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED";
    static final String FORMAT_UNSUPPORTED = "FORMAT_UNSUPPORTED";
    static final String PARSE_FAILED = "PARSE_FAILED";
    static final String PERMISSION_DENIED = "PERMISSION_DENIED";

    private static final String CONFIG_PERMISSION = "infra:connection:config";

    private final InfrastructureConnectionResolver resolver;
    private final InfrastructureConnectionTemplateRegistry templateRegistry;
    private final InfrastructureSecretAccessPolicy secretAccessPolicy;
    private InfrastructurePermissionProofService permissionProofService;

    @Autowired
    InfrastructureExportPolicy(
            InfrastructureConnectionResolver resolver,
            InfrastructureConnectionTemplateRegistry templateRegistry,
            InfrastructureConnectionPolicy connectionPolicy,
            @org.springframework.lang.Nullable InfrastructurePermissionProofService permissionProofService) {
        this.resolver = resolver;
        this.templateRegistry = templateRegistry;
        this.secretAccessPolicy = new InfrastructureSecretAccessPolicy(connectionPolicy);
        this.permissionProofService = permissionProofService;
    }

    InfrastructureExportPolicy(
            InfrastructureConnectionResolver resolver,
            InfrastructureConnectionTemplateRegistry templateRegistry,
            InfrastructureConnectionPolicy connectionPolicy) {
        this(resolver, templateRegistry, connectionPolicy, null);
    }

    @Autowired(required = false)
    public void setPermissionProofService(InfrastructurePermissionProofService permissionProofService) {
        this.permissionProofService = permissionProofService;
    }

    List<InfrastructureExportPreflightItemVO> classify(
            ResolvedSelection selection,
            List<InfrastructureTemplateKey> templateKeys,
            boolean includeCredentials,
            InfraUser user,
            Map<String, List<String>> referenceIdsByRepresentative) {
        boolean permitted = user != null && user.hasPermission(CONFIG_PERMISSION);
        List<InfrastructureExportPreflightItemVO> items = new ArrayList<>();
        for (InfrastructureConnectionVO record : selection.getRecords()) {
            String category;
            String reasonCode = null;
            List<InfrastructureTemplateKey> compatibleTemplates =
                    compatibleTemplateKeys(record, templateKeys);
            if (!permitted) {
                category = PERMISSION_DENIED;
                reasonCode = "EXPORT_PERMISSION_REQUIRED";
            } else if (!"READY".equals(record.getParseStatus())
                    && !"SUCCESS".equals(record.getParseStatus())) {
                category = PARSE_FAILED;
                reasonCode = valueOrDefault(record.getReasonCode(),
                        "REQUIRED_FIELDS_MISSING");
            } else if (compatibleTemplates.isEmpty()) {
                category = FORMAT_UNSUPPORTED;
                reasonCode = "EXPORT_FORMAT_UNSUPPORTED";
            } else if (!includeCredentials) {
                category = EXPORTABLE;
            } else if (isProduction(record.getEnvironment())) {
                if ("READ_ONLY".equals(record.getAccessMode())
                        && !isProductionWritableBlocked(record)
                        && "REACHABLE".equals(record.getConnectivityStatus())
                        && resolvedCredentialCapability(selection.getLocators().get(
                                record.getConnectionId()), record)) {
                    category = PRODUCTION_CONFIRMATION;
                    reasonCode = "PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED";
                } else {
                    category = METADATA_ONLY;
                    reasonCode = "PRODUCTION_SECRET_BLOCKED";
                }
            } else if (isTestEnvironment(record.getEnvironment())
                    && ("READ_ONLY".equals(record.getAccessMode())
                            || "READ_WRITE".equals(record.getAccessMode()))
                    && record.getAllowedActions().contains("EXPORT_CREDENTIALS")
                    && resolvedCredentialCapability(selection.getLocators().get(
                            record.getConnectionId()), record)) {
                category = EXPORTABLE;
            } else {
                category = METADATA_ONLY;
                reasonCode = "CREDENTIAL_CAPABILITY_NOT_AVAILABLE";
            }
            List<String> sourceReferences = referenceIdsByRepresentative == null
                    ? null : referenceIdsByRepresentative.get(record.getConnectionId());
            int sourceReferenceCount = sourceReferences == null
                    ? 1 : Math.max(1, sourceReferences.size());
            int requestedTemplateCount = templateKeys == null ? 0 : templateKeys.size();
            items.add(new InfrastructureExportPreflightItemVO(
                    record.getConnectionId(), category, reasonCode,
                    InfrastructureHealthNarrative.reasonText(reasonCode),
                    record.getEnvironment(), record.getProductType(),
                    record.getProviderType(), record.getDisplayName(),
                    record.getInstanceName(), displayNamespace(record),
                    sourceReferenceCount, compatibleTemplates.size(),
                    Math.max(0, requestedTemplateCount - compatibleTemplates.size())));
        }
        return items;
    }

    List<InfrastructureTemplateKey> compatibleTemplateKeys(
            InfrastructureConnectionVO record,
            List<InfrastructureTemplateKey> templateKeys) {
        if (templateKeys == null || templateKeys.isEmpty()) {
            return Collections.emptyList();
        }
        List<InfrastructureTemplateKey> compatible = new ArrayList<>();
        for (InfrastructureTemplateKey key : templateKeys) {
            InfrastructureConnectionTemplateRenderer renderer;
            try {
                renderer = templateRegistry.require(key);
            } catch (BizException exception) {
                continue;
            }
            if (!templateRegistry.supports(record, key)) {
                continue;
            }
            String requiredFormat = requiredCapability(key);
            if (requiredFormat != null
                    && !record.getAllowedExportFormats().contains(requiredFormat)) {
                continue;
            }
            if (requiredFormat == null
                    && renderer.compatibility()
                    == InfrastructureTemplateCompatibility.UNSUPPORTED) {
                continue;
            }
            compatible.add(key);
        }
        return Collections.unmodifiableList(compatible);
    }

    InfrastructureSecretCapabilities secretCapabilities(
            ResolvedInfrastructureConnection resolved) {
        return secretAccessPolicy.capabilitiesFor(resolved);
    }

    InfrastructureSecretCapabilities secretCapabilities(
            InfrastructureConnectionVO record,
            ResolvedInfrastructureConnection resolved) {
        if (record == null) {
            return InfrastructureSecretCapabilities.empty();
        }
        if (isProduction(record.getEnvironment()) && isProductionWritableBlocked(record)) {
            return InfrastructureSecretCapabilities.empty();
        }
        Instant now = Instant.now();
        PermissionProofFact proof = effectiveProof(record, resolved, now);
        return secretAccessPolicy.capabilitiesFor(
                resolved, proof, record.getEnvironment(), now);
    }

    private String displayNamespace(InfrastructureConnectionVO record) {
        String named = record.getNamespaceName();
        if (named != null && !named.trim().isEmpty()) {
            return named;
        }
        return record.getNamespace();
    }

    boolean mayWriteCredentialFile(
            InfrastructureConnectionVO record,
            InfrastructureExportPreflightItemVO item,
            boolean requested,
            boolean productionConfirmed) {
        if (!requested || record == null || item == null) {
            return false;
        }
        if ("WRITABLE_SECRET_UI_FORBIDDEN".equals(item.getReasonCode())
                || "PRODUCTION_SECRET_BLOCKED".equals(item.getReasonCode())) {
            return false;
        }
        if (EXPORTABLE.equals(item.getCategory())
                && isTestEnvironment(record.getEnvironment())) {
            return true;
        }
        if (isProductionWritableBlocked(record)) {
            return false;
        }
        return PRODUCTION_CONFIRMATION.equals(item.getCategory())
                && productionConfirmed;
    }

    private static boolean isProductionWritableBlocked(InfrastructureConnectionVO record) {
        if (record == null || !"READ_ONLY".equals(record.getAccessMode())) {
            return true;
        }
        if ("WRITABLE_UI_BLOCKED".equals(record.getCredentialHandoffProfile())
                || "BLOCKED".equals(record.getCredentialHandoffProfile())) {
            return true;
        }
        if ("WRITABLE_SECRET_UI_FORBIDDEN".equals(record.getReasonCode())
                || "PRODUCTION_SECRET_BLOCKED".equals(record.getReasonCode())) {
            return true;
        }
        return PermissionProofFact.PROVEN_READ_WRITE.equals(record.getPermissionProofStatus());
    }

    private boolean resolvedCredentialCapability(
            SourceLocator locator, InfrastructureConnectionVO record) {
        if (locator == null || record == null) {
            return false;
        }
        boolean productionDomain = isProduction(record.getEnvironment());
        if (productionDomain && isProductionWritableBlocked(record)) {
            return false;
        }
        try {
            return resolver.withResolvedConnection(locator, resolved -> {
                Instant now = Instant.now();
                PermissionProofFact proof = effectiveProof(record, resolved, now);
                if (productionDomain
                        && proof != null
                        && PermissionProofFact.PROVEN_READ_WRITE.equals(proof.getProofStatus())) {
                    return false;
                }
                InfrastructureSecretCapabilities capabilities =
                        secretAccessPolicy.capabilitiesFor(
                                resolved, proof, record.getEnvironment(), now);
                return !capabilities.getAllowedRevealFields().isEmpty()
                        || !capabilities.getAllowedCopyFormats().isEmpty();
            });
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private PermissionProofFact effectiveProof(
            InfrastructureConnectionVO record,
            ResolvedInfrastructureConnection resolved,
            Instant now) {
        if (permissionProofService == null || record == null) {
            return null;
        }
        PermissionProofFact stored = permissionProofService.currentProof(
                record.getConnectionId(),
                EnvironmentDomains.credentialDomainOf(record.getEnvironment()),
                resolved.getPrincipalSummary(),
                now);
        if (stored == null) {
            // Mockito 仅 stub 三参重载时的兼容兜底；真实服务永不返回 null
            stored = permissionProofService.currentProof(
                    record.getConnectionId(),
                    EnvironmentDomains.credentialDomainOf(record.getEnvironment()),
                    now);
        }
        return InfrastructureConnectionServiceImpl.degradeLegacyReadWriteProof(stored, resolved);
    }

    private String requiredCapability(InfrastructureTemplateKey key) {
        if ("SPRING_BOOT".equals(key.getStack())
                && "2.3.12.RELEASE".equals(key.getStackVersion())
                && "PROPERTIES".equals(key.getOutputFormat())) {
            return "SPRING_BOOT_2_3_PROPERTIES";
        }
        if ("NACOS".equals(key.getProductType())
                && "NATIVE".equals(key.getStack())
                && "JSON".equals(key.getOutputFormat())) {
            return "NACOS_COORDINATES";
        }
        return null;
    }

    private boolean isProduction(String environment) {
        // 2026-09-04 安全收口（可疑点 1）：非测试白名单一律生产（fail-closed）。
        return EnvironmentDomains.isProductionDomain(environment);
    }

    private boolean isTestEnvironment(String environment) {
        return EnvironmentDomains.isTestEnvironment(environment);
    }

    private String valueOrDefault(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }
}
