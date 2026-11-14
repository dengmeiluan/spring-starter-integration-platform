package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import lombok.Builder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class InfrastructureTemplateContext implements AutoCloseable {

    private final InfrastructureConnectionVO connection;
    private final Map<String, String> resolvedFields;
    private final String applicationName;
    private final String profile;
    private final List<String> requestedDataIds;
    private final Map<String, Boolean> refreshFlags;

    @Builder
    private InfrastructureTemplateContext(InfrastructureConnectionVO connection,
                                          Map<String, String> resolvedFields,
                                          String applicationName,
                                          String profile,
                                          List<String> requestedDataIds,
                                          Map<String, Boolean> refreshFlags) {
        this.connection = Objects.requireNonNull(connection, "connection");
        this.resolvedFields = new LinkedHashMap<>(resolvedFields == null
                ? Collections.emptyMap() : resolvedFields);
        this.applicationName = valueOrDefault(applicationName, "application");
        this.profile = valueOrDefault(profile, "dev");
        this.requestedDataIds = Collections.unmodifiableList(new ArrayList<>(
                requestedDataIds == null ? Collections.emptyList() : requestedDataIds));
        this.refreshFlags = Collections.unmodifiableMap(new LinkedHashMap<>(
                refreshFlags == null ? Collections.emptyMap() : refreshFlags));
    }

    public InfrastructureConnectionVO getConnection() {
        return connection;
    }

    public String getResolvedField(String name) {
        return resolvedFields.get(name);
    }

    public Map<String, String> getResolvedFields() {
        return Collections.unmodifiableMap(resolvedFields);
    }

    public String getApplicationName() {
        return applicationName;
    }

    public String getProfile() {
        return profile;
    }

    public List<String> getRequestedDataIds() {
        return requestedDataIds;
    }

    public boolean isRefreshEnabled(String dataId) {
        return Boolean.TRUE.equals(refreshFlags.get(dataId));
    }

    public Map<String, Boolean> getRefreshFlags() {
        return refreshFlags;
    }

    @Override
    public void close() {
        resolvedFields.clear();
    }

    private static String valueOrDefault(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }
}
