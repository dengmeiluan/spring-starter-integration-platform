package io.github.dengmeiluan.infra.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class InfrastructureConnectionCapabilities {

    /**
     * SAFE-07: the QuoteHub platform itself never performs writes against
     * any infrastructure; the platform-side action profile is a constant.
     */
    public static final String PLATFORM_ACTION_PROFILE_OBSERVE_ONLY = "OBSERVE_ONLY";

    private final String architectureType;
    private final String accessMode;
    private final String connectivityStatus;
    private final String permissionProofStatus;
    private final String credentialHandoffProfile;
    private final String reasonCode;
    private final List<String> allowedExportFormats;
    private final List<String> allowedActions;

    public InfrastructureConnectionCapabilities(String architectureType,
                                                String accessMode,
                                                String connectivityStatus,
                                                String reasonCode,
                                                List<String> allowedExportFormats,
                                                List<String> allowedActions) {
        this(architectureType, accessMode, connectivityStatus, "UNPROVEN", "NONE",
                reasonCode, allowedExportFormats, allowedActions);
    }

    public InfrastructureConnectionCapabilities(String architectureType,
                                                String accessMode,
                                                String connectivityStatus,
                                                String permissionProofStatus,
                                                String reasonCode,
                                                List<String> allowedExportFormats,
                                                List<String> allowedActions) {
        this(architectureType, accessMode, connectivityStatus, permissionProofStatus,
                "NONE", reasonCode, allowedExportFormats, allowedActions);
    }

    public InfrastructureConnectionCapabilities(String architectureType,
                                                String accessMode,
                                                String connectivityStatus,
                                                String permissionProofStatus,
                                                String credentialHandoffProfile,
                                                String reasonCode,
                                                List<String> allowedExportFormats,
                                                List<String> allowedActions) {
        this.architectureType = architectureType;
        this.accessMode = accessMode;
        this.connectivityStatus = connectivityStatus;
        this.permissionProofStatus = permissionProofStatus == null
                ? "UNPROVEN" : permissionProofStatus;
        this.credentialHandoffProfile = credentialHandoffProfile == null
                ? "NONE" : credentialHandoffProfile;
        this.reasonCode = reasonCode;
        this.allowedExportFormats = immutableCopy(allowedExportFormats);
        this.allowedActions = immutableCopy(allowedActions);
    }

    public String getArchitectureType() {
        return architectureType;
    }

    public String getAccessMode() {
        return accessMode;
    }

    public String getConnectivityStatus() {
        return connectivityStatus;
    }

    public String getPermissionProofStatus() {
        return permissionProofStatus;
    }

    public String getPlatformActionProfile() {
        return PLATFORM_ACTION_PROFILE_OBSERVE_ONLY;
    }

    public String getCredentialHandoffProfile() {
        return credentialHandoffProfile;
    }

    public String getReasonCode() {
        return reasonCode;
    }

    public List<String> getAllowedExportFormats() {
        return allowedExportFormats;
    }

    public List<String> getAllowedActions() {
        return allowedActions;
    }

    private static List<String> immutableCopy(List<String> values) {
        return Collections.unmodifiableList(new ArrayList<>(values));
    }
}
