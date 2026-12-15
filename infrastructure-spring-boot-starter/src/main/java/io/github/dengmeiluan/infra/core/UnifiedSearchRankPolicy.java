package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;

import java.util.Locale;

/** Stable, case-insensitive ranking tiers for unified search results. */
public final class UnifiedSearchRankPolicy {

    public enum Rank {
        EXACT_KEY,
        EXACT_TITLE,
        PREFIX,
        BM25
    }

    private UnifiedSearchRankPolicy() {
    }

    public static Rank rankOf(String keyword, InfrastructureUnifiedSearchDoc doc) {
        if (doc == null) {
            return Rank.BM25;
        }
        String needle = normalize(keyword);
        String key = normalize(doc.getObjectKey());
        String title = normalize(doc.getTitle());
        if (!needle.isEmpty() && needle.equals(key)) {
            return Rank.EXACT_KEY;
        }
        if (!needle.isEmpty() && needle.equals(title)) {
            return Rank.EXACT_TITLE;
        }
        if (!needle.isEmpty() && (key.startsWith(needle) || title.startsWith(needle))) {
            return Rank.PREFIX;
        }
        return Rank.BM25;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
