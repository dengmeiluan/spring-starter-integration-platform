package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Executes the bounded exact, prefix, and BM25 search stages in rank order. */
public final class UnifiedSearchQueryPlanner {

    private UnifiedSearchQueryPlanner() {
    }

    public static List<InfrastructureUnifiedSearchDoc> search(
            InfrastructureUnifiedSearchDocMapper mapper,
            String keyword,
            List<String> prefixTokens,
            List<String> objectTypes,
            int limit,
            List<String> authzSourceKeys,
            List<String> environments,
            List<String> namespaceIds) {
        return search(mapper, keyword, prefixTokens, objectTypes, limit, authzSourceKeys,
                environments, namespaceIds, null);
    }

    public static List<InfrastructureUnifiedSearchDoc> search(
            InfrastructureUnifiedSearchDocMapper mapper,
            String keyword,
            List<String> prefixTokens,
            List<String> objectTypes,
            int limit,
            List<String> authzSourceKeys,
            List<String> environments,
            List<String> namespaceIds,
            List<String> configEnvironments) {
        if (mapper == null || keyword == null || keyword.trim().isEmpty()
                || objectTypes == null || objectTypes.isEmpty() || limit < 1
                || isEmptyScope(environments) || isEmptyScope(namespaceIds)
                || isEmptyScope(configEnvironments)) {
            return Collections.emptyList();
        }

        String normalizedKeyword = keyword.trim();
        List<InfrastructureUnifiedSearchDoc> exact = mapper.searchExact(
                normalizedKeyword, objectTypes, limit, authzSourceKeys, environments,
                namespaceIds, configEnvironments);
        if (exact != null && exact.size() >= limit) {
            return merge(normalizedKeyword, exact,
                    Collections.<InfrastructureUnifiedSearchDoc>emptyList(),
                    Collections.<InfrastructureUnifiedSearchDoc>emptyList(), limit);
        }
        List<InfrastructureUnifiedSearchDoc> prefix = mapper.searchPrefix(
                prefixPattern(normalizedKeyword), objectTypes, limit, authzSourceKeys,
                environments, namespaceIds, configEnvironments);
        List<InfrastructureUnifiedSearchDoc> exactAndPrefix = merge(
                normalizedKeyword, exact, prefix,
                Collections.<InfrastructureUnifiedSearchDoc>emptyList(), limit);
        if (exactAndPrefix.size() >= limit) {
            return exactAndPrefix;
        }
        List<InfrastructureUnifiedSearchDoc> bm25;
        if ((environments == null || environments.isEmpty())
                && (namespaceIds == null || namespaceIds.isEmpty())) {
            bm25 = mapper.search(normalizedKeyword, prefixTokens, objectTypes, limit,
                    authzSourceKeys, configEnvironments);
        } else {
            bm25 = mapper.searchScoped(normalizedKeyword, prefixTokens, objectTypes,
                    limit, authzSourceKeys, environments, namespaceIds, configEnvironments);
        }
        return merge(normalizedKeyword, exact, prefix, bm25, limit);
    }

    private static boolean isEmptyScope(List<String> scope) {
        return scope != null && scope.isEmpty();
    }

    private static String prefixPattern(String keyword) {
        return keyword.toLowerCase(Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    /** Exact-tier rows precede prefix-tier rows and then BM25-only rows. */
    public static List<InfrastructureUnifiedSearchDoc> merge(
            String keyword,
            List<InfrastructureUnifiedSearchDoc> exact,
            List<InfrastructureUnifiedSearchDoc> prefix,
            List<InfrastructureUnifiedSearchDoc> bm25,
            int limit) {
        if (limit < 1) {
            return Collections.emptyList();
        }
        Map<String, InfrastructureUnifiedSearchDoc> unique =
                new LinkedHashMap<String, InfrastructureUnifiedSearchDoc>();
        addTier(unique, exact);
        addTier(unique, prefix);
        addTier(unique, bm25);

        List<InfrastructureUnifiedSearchDoc> merged =
                new ArrayList<InfrastructureUnifiedSearchDoc>(unique.values());
        Collections.sort(merged, new Comparator<InfrastructureUnifiedSearchDoc>() {
            @Override
            public int compare(InfrastructureUnifiedSearchDoc left,
                               InfrastructureUnifiedSearchDoc right) {
                return Integer.compare(UnifiedSearchRankPolicy.rankOf(keyword, left).ordinal(),
                        UnifiedSearchRankPolicy.rankOf(keyword, right).ordinal());
            }
        });
        if (merged.size() > limit) {
            merged = new ArrayList<InfrastructureUnifiedSearchDoc>(merged.subList(0, limit));
        }
        return Collections.unmodifiableList(merged);
    }

    private static void addTier(Map<String, InfrastructureUnifiedSearchDoc> unique,
                                List<InfrastructureUnifiedSearchDoc> docs) {
        if (docs == null) {
            return;
        }
        for (InfrastructureUnifiedSearchDoc doc : docs) {
            if (doc == null) {
                continue;
            }
            String key = identity(doc);
            if (key != null && !unique.containsKey(key)) {
                unique.put(key, doc);
            }
        }
    }

    private static String identity(InfrastructureUnifiedSearchDoc doc) {
        if (doc.getObjectType() == null || doc.getObjectKey() == null) {
            return null;
        }
        return doc.getObjectType().toUpperCase(Locale.ROOT) + '\u0000' + doc.getObjectKey();
    }
}
