package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.core.InfrastructureBatchSelectionResolver.ResolvedSelection;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportPreflightItemVO;
import org.springframework.stereotype.Component;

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

    InfrastructureExportPolicy(
            InfrastructureConnectionResolver resolver,
            InfrastructureConnectionTemplateRegistry templateRegistry,
            InfrastructureConnectionPolicy connectionPolicy) {
        this.resolver = resolver;
        this.templateRegistry = templateRegistry;
        this.secretAccessPolicy = new InfrastructureSecretAccessPolicy(connectionPolicy);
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
                        && "REACHABLE".equals(record.getConnectivityStatus())
                        && resolvedCredentialCapability(selection.getLocators().get(
                                record.getConnectionId()), true)) {
                    category = PRODUCTION_CONFIRMATION;
                    reasonCode = "PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED";
                } else {
                    category = METADATA_ONLY;
                    reasonCode = "PRODUCTION_SECRET_BLOCKED";
                }
            } else if (isTestEnvironment(record.getEnvironment())
                    && record.getAllowedActions().contains("EXPORT_CREDENTIALS")
                    && resolvedCredentialCapability(selection.getLocators().get(
                            record.getConnectionId()), false)) {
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
        if (!requested) {
            return false;
        }
        if (EXPORTABLE.equals(item.getCategory())
                && isTestEnvironment(record.getEnvironment())) {
            return true;
        }
        return PRODUCTION_CONFIRMATION.equals(item.getCategory())
                && productionConfirmed
                && "READ_ONLY".equals(record.getAccessMode());
    }

    private boolean resolvedCredentialCapability(SourceLocator locator, boolean readOnlyOnly) {
        if (locator == null) {
            return false;
        }
        try {
            return resolver.withResolvedConnection(locator, resolved -> {
                InfrastructureSecretCapabilities capabilities =
                        secretAccessPolicy.capabilitiesFor(resolved);
                if (readOnlyOnly && !"READ_ONLY_PREFIX".equals(
                        resolved.getSafeFields().get("credentialMode"))) {
                    return false;
                }
                return !capabilities.getAllowedRevealFields().isEmpty()
                        || !capabilities.getAllowedCopyFormats().isEmpty();
            });
        } catch (RuntimeException exception) {
            return false;
        }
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
