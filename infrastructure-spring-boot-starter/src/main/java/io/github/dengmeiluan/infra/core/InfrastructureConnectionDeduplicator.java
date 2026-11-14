package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class InfrastructureConnectionDeduplicator {

    private static final String[] LOGICAL_SCOPE_FIELDS = {
            "database", "databaseName", "schema", "schemaName", "id",
            "db", "dbIndex", "namespace", "collectionName", "bucket"
    };

    Result deduplicate(
            List<InfrastructureConnectionVO> records,
            InfrastructureExportDeduplicationMode mode,
            String preferredProvider) {
        return deduplicate(records, mode, preferredProvider,
                InfrastructureProviderSelectionMode.PREFER_WITH_FALLBACK);
    }

    Result deduplicate(
            List<InfrastructureConnectionVO> records,
            InfrastructureExportDeduplicationMode mode,
            String preferredProvider,
            InfrastructureProviderSelectionMode providerSelectionMode) {
        List<InfrastructureConnectionVO> input = records == null
                ? Collections.emptyList() : records;
        List<InfrastructureConnectionVO> candidates = providerCandidates(
                input, preferredProvider, providerSelectionMode);
        InfrastructureExportDeduplicationMode effectiveMode = mode == null
                ? InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION : mode;
        Map<String, Group> groups = new LinkedHashMap<>();
        for (InfrastructureConnectionVO record : candidates) {
            String identity = effectiveMode
                    == InfrastructureExportDeduplicationMode.SOURCE_REFERENCE
                    ? "reference\u0000" + normalize(record.getConnectionId())
                    : canonicalIdentity(record);
            Group group = groups.get(identity);
            if (group == null) {
                groups.put(identity, new Group(record));
                continue;
            }
            group.add(record, preferredProvider);
        }

        List<InfrastructureConnectionVO> unique = new ArrayList<>();
        Map<String, List<String>> references = new LinkedHashMap<>();
        for (Group group : groups.values()) {
            unique.add(group.representative);
            references.put(group.representative.getConnectionId(),
                    Collections.unmodifiableList(new ArrayList<>(group.referenceIds)));
        }
        return new Result(input.size(), candidates.size(), unique, references,
                preferredProvider);
    }

    private List<InfrastructureConnectionVO> providerCandidates(
            List<InfrastructureConnectionVO> records,
            String preferredProvider,
            InfrastructureProviderSelectionMode selectionMode) {
        if (selectionMode != InfrastructureProviderSelectionMode.ONLY_PREFERRED
                || normalize(preferredProvider).isEmpty()) {
            return records;
        }
        List<InfrastructureConnectionVO> filtered = new ArrayList<>();
        for (InfrastructureConnectionVO record : records) {
            if (normalize(preferredProvider).equals(normalize(record.getProviderType()))) {
                filtered.add(record);
            }
        }
        return filtered;
    }

    private String canonicalIdentity(InfrastructureConnectionVO record) {
        String endpoint = normalize(record.getEndpointSummary());
        if (endpoint.isEmpty()) {
            return "reference\u0000" + normalize(record.getConnectionId());
        }
        List<String> parts = new ArrayList<>();
        parts.add(normalize(record.getEnvironment()));
        parts.add(normalize(record.getProductType()));
        parts.add(normalizeEndpoint(endpoint));
        parts.add(logicalScope(record.getDetailFields()));
        parts.add(normalize(record.getPrincipalSummary()));
        parts.add(normalize(record.getAccessMode()));
        return String.join("\u0000", parts);
    }

    private String logicalScope(Map<String, String> details) {
        if (details == null || details.isEmpty()) {
            return "";
        }
        List<String> values = new ArrayList<>();
        for (String field : LOGICAL_SCOPE_FIELDS) {
            String value = details.get(field);
            if (value != null && !value.trim().isEmpty()) {
                values.add(field.toLowerCase(Locale.ROOT) + "=" + normalize(value));
            }
        }
        Collections.sort(values);
        return String.join("|", values);
    }

    private String normalizeEndpoint(String value) {
        String normalized = normalize(value);
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private int representativeScore(
            InfrastructureConnectionVO record,
            String preferredProvider) {
        int score = 0;
        if (preferredProvider != null
                && preferredProvider.trim().equalsIgnoreCase(record.getProviderType())) {
            score += 100;
        }
        if (!record.isStale()) {
            score += 20;
        }
        if ("REACHABLE".equals(record.getConnectivityStatus())) {
            score += 10;
        }
        if (!record.getAllowedRevealFields().isEmpty()
                || !record.getAllowedCopyFormats().isEmpty()) {
            score += 5;
        }
        return score;
    }

    private final class Group {
        private InfrastructureConnectionVO representative;
        private int score;
        private final List<String> referenceIds = new ArrayList<>();

        private Group(InfrastructureConnectionVO record) {
            this.representative = record;
            this.score = representativeScore(record, null);
            this.referenceIds.add(record.getConnectionId());
        }

        private void add(InfrastructureConnectionVO candidate, String preferredProvider) {
            referenceIds.add(candidate.getConnectionId());
            int currentScore = representativeScore(representative, preferredProvider);
            int candidateScore = representativeScore(candidate, preferredProvider);
            if (candidateScore > currentScore) {
                representative = candidate;
                score = candidateScore;
            } else {
                score = currentScore;
            }
        }
    }

    static final class Result {
        private final int inputReferenceCount;
        private final int candidateReferenceCount;
        private final List<InfrastructureConnectionVO> records;
        private final Map<String, List<String>> referenceIdsByRepresentative;
        private final int preferredProviderConnectionCount;
        private final int fallbackProviderConnectionCount;

        private Result(
                int inputReferenceCount,
                int candidateReferenceCount,
                List<InfrastructureConnectionVO> records,
                Map<String, List<String>> referenceIdsByRepresentative,
                String preferredProvider) {
            this.inputReferenceCount = inputReferenceCount;
            this.candidateReferenceCount = candidateReferenceCount;
            this.records = Collections.unmodifiableList(new ArrayList<>(records));
            this.referenceIdsByRepresentative = Collections.unmodifiableMap(
                    new LinkedHashMap<>(referenceIdsByRepresentative));
            int preferredCount = 0;
            if (!normalizeStatic(preferredProvider).isEmpty()) {
                for (InfrastructureConnectionVO record : records) {
                    if (normalizeStatic(preferredProvider).equals(
                            normalizeStatic(record.getProviderType()))) {
                        preferredCount++;
                    }
                }
            }
            this.preferredProviderConnectionCount = preferredCount;
            this.fallbackProviderConnectionCount = normalizeStatic(preferredProvider).isEmpty()
                    ? 0 : Math.max(0, records.size() - preferredCount);
        }

        int getInputReferenceCount() {
            return inputReferenceCount;
        }

        int getUniqueConnectionCount() {
            return records.size();
        }

        int getDuplicateReferenceCount() {
            return Math.max(0, candidateReferenceCount - records.size());
        }

        int getCandidateReferenceCount() {
            return candidateReferenceCount;
        }

        int getProviderExcludedReferenceCount() {
            return Math.max(0, inputReferenceCount - candidateReferenceCount);
        }

        int getPreferredProviderConnectionCount() {
            return preferredProviderConnectionCount;
        }

        int getFallbackProviderConnectionCount() {
            return fallbackProviderConnectionCount;
        }

        List<InfrastructureConnectionVO> getRecords() {
            return records;
        }

        Map<String, List<String>> getReferenceIdsByRepresentative() {
            return referenceIdsByRepresentative;
        }

        private static String normalizeStatic(String value) {
            return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        }
    }
}
