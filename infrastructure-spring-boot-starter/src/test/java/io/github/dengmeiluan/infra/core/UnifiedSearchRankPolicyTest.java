package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UnifiedSearchRankPolicyTest {

    @Test
    void exactRanksBeforePrefixAndBm25AndExactIsCaseInsensitive() {
        InfrastructureUnifiedSearchDoc bm25 = doc("CONNECTION", "bm25-key", "other", "search match");
        InfrastructureUnifiedSearchDoc prefix = doc("CONNECTION", "prefix-key", "orders-api", "search match");
        InfrastructureUnifiedSearchDoc exact = doc("CONNECTION", "exact-key", "ORDERS", "search match");

        List<InfrastructureUnifiedSearchDoc> ranked = UnifiedSearchQueryPlanner.merge(
                "orders", Collections.singletonList(exact),
                Collections.singletonList(prefix), Collections.singletonList(bm25), 10);

        assertEquals(Arrays.asList("exact-key", "prefix-key", "bm25-key"), keys(ranked));
        assertEquals(UnifiedSearchRankPolicy.Rank.EXACT, UnifiedSearchRankPolicy.rankOf("orders", exact));
    }

    @Test
    void duplicateObjectKeepsHighestRankAndStableOrder() {
        InfrastructureUnifiedSearchDoc duplicateBm25 = doc("RESOURCE", "same", "order-service", "orders service");
        InfrastructureUnifiedSearchDoc duplicateExact = doc("RESOURCE", "same", "ORDERS", "orders service");
        InfrastructureUnifiedSearchDoc prefix = doc("RESOURCE", "prefix", "orders-worker", "orders worker");
        InfrastructureUnifiedSearchDoc secondExact = doc("CONNECTION", "second", "orders", "orders");

        List<InfrastructureUnifiedSearchDoc> ranked = UnifiedSearchQueryPlanner.merge(
                "orders", Arrays.asList(duplicateExact, secondExact),
                Arrays.asList(prefix, duplicateBm25), Collections.singletonList(duplicateBm25), 10);

        assertEquals(Arrays.asList("same", "second", "prefix"), keys(ranked));
        assertEquals(3, ranked.size());
    }

    private static InfrastructureUnifiedSearchDoc doc(String type, String key, String title, String text) {
        InfrastructureUnifiedSearchDoc doc = new InfrastructureUnifiedSearchDoc();
        doc.setObjectType(type);
        doc.setObjectKey(key);
        doc.setTitle(title);
        doc.setSearchText(text);
        return doc;
    }

    private static List<String> keys(List<InfrastructureUnifiedSearchDoc> docs) {
        List<String> keys = new ArrayList<String>();
        for (InfrastructureUnifiedSearchDoc doc : docs) {
            keys.add(doc.getObjectKey());
        }
        return keys;
    }
}
