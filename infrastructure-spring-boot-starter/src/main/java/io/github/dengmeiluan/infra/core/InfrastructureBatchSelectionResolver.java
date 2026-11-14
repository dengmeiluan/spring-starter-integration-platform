package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.dto.InfrastructureBatchSelectionRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache.CachedSnapshot;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Component
final class InfrastructureBatchSelectionResolver {

    private final InfrastructureConnectionService connectionService;
    private final InfrastructureConnectionSnapshotCache cache;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    InfrastructureBatchSelectionResolver(
            InfrastructureConnectionService connectionService,
            InfrastructureConnectionSnapshotCache cache,
            Clock clock,
            ObjectMapper objectMapper) {
        this.connectionService = connectionService;
        this.cache = cache;
        this.clock = clock;
        this.objectMapper = objectMapper;
    }

    ResolvedSelection resolve(InfrastructureBatchSelectionRequest request) {
        if (request == null || request.getSelectionMode() == null) {
            throw new BizException("批量选择参数无效");
        }
        if (request.getSelectionMode()
                == InfrastructureBatchSelectionRequest.SelectionMode.FILTER_ALL) {
            return resolveFiltered(request);
        }
        return resolveExplicit(request);
    }

    String digest(InfrastructureBatchSelectionRequest selection,
                  List<InfrastructureTemplateKey> keys,
                  boolean includeCredentials) {
        return digest(selection, keys, includeCredentials,
                InfrastructureExportDeduplicationMode.SOURCE_REFERENCE, null,
                InfrastructureProviderSelectionMode.PREFER_WITH_FALLBACK);
    }

    String digest(InfrastructureBatchSelectionRequest selection,
                  List<InfrastructureTemplateKey> keys,
                  boolean includeCredentials,
                  InfrastructureExportDeduplicationMode deduplicationMode,
                  String preferredProvider) {
        return digest(selection, keys, includeCredentials, deduplicationMode,
                preferredProvider,
                InfrastructureProviderSelectionMode.PREFER_WITH_FALLBACK);
    }

    String digest(InfrastructureBatchSelectionRequest selection,
                  List<InfrastructureTemplateKey> keys,
                  boolean includeCredentials,
                  InfrastructureExportDeduplicationMode deduplicationMode,
                  String preferredProvider,
                  InfrastructureProviderSelectionMode providerSelectionMode) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("mode", selection.getSelectionMode() == null
                ? "" : selection.getSelectionMode().name());
        canonical.put("snapshotVersion", selection.getSnapshotVersion());
        canonical.put("connectionIds", sorted(normalizedIds(selection.getConnectionIds())));
        canonical.put("excludedIds", sorted(normalizedIds(selection.getExcludedIds())));
        canonical.put("filter", canonicalFilter(selection.getFilter()));
        canonical.put("formats", formatKeys(keys));
        canonical.put("includeCredentials", includeCredentials);
        canonical.put("deduplicationMode", deduplicationMode == null
                ? "" : deduplicationMode.name());
        canonical.put("preferredProvider", preferredProvider == null
                ? "" : preferredProvider.trim());
        canonical.put("providerSelectionMode", providerSelectionMode == null
                ? "" : providerSelectionMode.name());
        try {
            return sha256(objectMapper.writeValueAsBytes(canonical));
        } catch (JsonProcessingException exception) {
            throw new BizException("生成批量选择摘要失败");
        }
    }

    List<String> formatKeys(List<InfrastructureTemplateKey> keys) {
        List<String> values = new ArrayList<>();
        if (keys != null) {
            for (InfrastructureTemplateKey key : keys) {
                if (key != null) {
                    values.add(key.toString());
                }
            }
        }
        Collections.sort(values);
        return values;
    }

    /**
     * FILTER_ALL 解析（Task 8 保护）：list() 已改服务端分页新契约（records 仅当前页 +
     * 筛选仅投影可下推维度），批量选择必须保持全维度筛选 + 全量记录语义——
     * records 一律取缓存快照全量并以 InfrastructureConnectionServiceImpl.matches
     * 内存匹配（与旧 list/project 契约逐字段一致）；list(filter) 仅用于触发快照装载
     * 与 snapshotVersion 校验，其分页 records 不作为选择集。
     */
    private ResolvedSelection resolveFiltered(InfrastructureBatchSelectionRequest request) {
        InfrastructureConnectionQuery filter = request.getFilter() == null
                ? new InfrastructureConnectionQuery() : request.getFilter();
        InfrastructureConnectionListVO current = connectionService.list(filter);
        if (current == null
                || !Objects.equals(request.getSnapshotVersion(), current.getSnapshotVersion())) {
            return ResolvedSelection.changed();
        }
        CachedSnapshot snapshot = cache.findSnapshot(
                request.getSnapshotVersion(), clock.instant()).orElse(null);
        if (snapshot == null) {
            return ResolvedSelection.changed();
        }
        Set<String> exclusions = normalizedIds(request.getExcludedIds());
        List<InfrastructureConnectionVO> records = new ArrayList<>();
        Map<String, SourceLocator> locators = new LinkedHashMap<>();
        for (InfrastructureConnectionVO record : snapshot.getList().getRecords()) {
            if (!InfrastructureConnectionServiceImpl.matches(filter, record)
                    || exclusions.contains(record.getConnectionId())) {
                continue;
            }
            records.add(record);
            locators.put(record.getConnectionId(),
                    snapshot.getLocators().get(record.getConnectionId()));
        }
        return ResolvedSelection.ready(records, locators);
    }

    private ResolvedSelection resolveExplicit(InfrastructureBatchSelectionRequest request) {
        CachedSnapshot snapshot = cache.findSnapshot(
                request.getSnapshotVersion(), clock.instant()).orElse(null);
        if (snapshot == null) {
            return ResolvedSelection.changed();
        }
        Map<String, InfrastructureConnectionVO> byId = new LinkedHashMap<>();
        for (InfrastructureConnectionVO record : snapshot.getList().getRecords()) {
            byId.put(record.getConnectionId(), record);
        }
        List<InfrastructureConnectionVO> records = new ArrayList<>();
        Map<String, SourceLocator> locators = new LinkedHashMap<>();
        for (String id : normalizedIds(request.getConnectionIds())) {
            InfrastructureConnectionVO record = byId.get(id);
            SourceLocator locator = snapshot.getLocators().get(id);
            if (record == null || locator == null) {
                return ResolvedSelection.changed();
            }
            records.add(record);
            locators.put(id, locator);
        }
        return ResolvedSelection.ready(records, locators);
    }

    private Map<String, Object> canonicalFilter(InfrastructureConnectionQuery query) {
        if (query == null) {
            return Collections.emptyMap();
        }
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("regions", sorted(query.getRegions()));
        filter.put("instances", sorted(query.getInstances()));
        filter.put("namespaces", sorted(query.getNamespaces()));
        filter.put("groups", sorted(query.getGroups()));
        filter.put("categories", sorted(query.getCategories()));
        filter.put("productTypes", sorted(query.getProductTypes()));
        filter.put("environments", sorted(query.getEnvironments()));
        filter.put("providerTypes", sorted(query.getProviderTypes()));
        filter.put("architectureTypes", sorted(query.getArchitectureTypes()));
        filter.put("accessModes", sorted(query.getAccessModes()));
        filter.put("parseStatuses", sorted(query.getParseStatuses()));
        filter.put("connectivityStatuses", sorted(query.getConnectivityStatuses()));
        filter.put("exportFormats", sorted(query.getExportFormats()));
        filter.put("keyword", query.getKeyword() == null ? "" : query.getKeyword().trim());
        return filter;
    }

    private Set<String> normalizedIds(List<String> ids) {
        Set<String> result = new LinkedHashSet<>();
        if (ids != null) {
            for (String id : ids) {
                if (id != null && !id.trim().isEmpty()) {
                    result.add(id.trim());
                }
            }
        }
        return result;
    }

    private List<String> sorted(Iterable<String> values) {
        List<String> result = new ArrayList<>();
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.trim().isEmpty()) {
                    result.add(value.trim());
                }
            }
        }
        Collections.sort(result);
        return result;
    }

    private String sha256(byte[] value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value);
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte current : digest) {
                result.append(String.format("%02x", current & 0xff));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    static final class ResolvedSelection {
        private final List<InfrastructureConnectionVO> records;
        private final Map<String, SourceLocator> locators;
        private final boolean snapshotChanged;

        private ResolvedSelection(List<InfrastructureConnectionVO> records,
                                  Map<String, SourceLocator> locators,
                                  boolean snapshotChanged) {
            this.records = records;
            this.locators = locators;
            this.snapshotChanged = snapshotChanged;
        }

        static ResolvedSelection ready(
                List<InfrastructureConnectionVO> records,
                Map<String, SourceLocator> locators) {
            return new ResolvedSelection(
                    Collections.unmodifiableList(new ArrayList<>(records)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(locators)), false);
        }

        static ResolvedSelection changed() {
            return new ResolvedSelection(
                    Collections.emptyList(), Collections.emptyMap(), true);
        }

        List<InfrastructureConnectionVO> getRecords() {
            return records;
        }

        Map<String, SourceLocator> getLocators() {
            return locators;
        }

        boolean isSnapshotChanged() {
            return snapshotChanged;
        }
    }
}
