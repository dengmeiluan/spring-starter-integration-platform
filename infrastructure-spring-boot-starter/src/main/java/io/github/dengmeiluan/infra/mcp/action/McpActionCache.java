package io.github.dengmeiluan.infra.mcp.action;


import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** Bounded, per-key single-flight caches shared by MCP read actions. */
public final class McpActionCache {

    private static final int MAXIMUM_ENTRIES = 128;
    private static final int MAXIMUM_REFRESHES = 256;

    private final Cache<String, Value> census = boundedCache();
    private final Cache<String, Value> search = boundedCache();
    private final Cache<String, Value> detail = Caffeine.newBuilder()
            .maximumSize(MAXIMUM_ENTRIES)
            .expireAfterWrite(60, TimeUnit.SECONDS)
            .build();
    private final Cache<String, Boolean> refreshes = Caffeine.newBuilder()
            .maximumSize(MAXIMUM_REFRESHES)
            .expireAfterWrite(5, TimeUnit.MINUTES)
            .build();
    private final ExecutorService refresher = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "infra-mcp-cache-refresh");
            thread.setDaemon(true);
            return thread;
        }
    });

    private static Cache<String, Value> boundedCache() {
        return Caffeine.newBuilder()
                .maximumSize(MAXIMUM_ENTRIES)
                .expireAfterWrite(5, TimeUnit.MINUTES)
                .build();
    }

    public Object read(String key, Supplier<?> loader) {
        long ttlMs = McpToolInvoker.detailPanelCacheTtlMs();
        if (ttlMs <= 0L) {
            return loader.get();
        }
        return getOrLoad(Region.DETAIL, key, ttlMs, loader).payload;
    }

    public void submitRefresh(Runnable task) {
        refresher.submit(task);
    }

    public void shutdown() {
        refresher.shutdownNow();
    }

    public Value get(Region region, String key) {
        return cache(region).getIfPresent(key);
    }

    public Value getOrLoad(Region region, String key, long ttlMillis, Supplier<?> loader) {
        Cache<String, Value> cache = cache(region);
        AtomicReference<Value> loaded = new AtomicReference<Value>();
        long now = System.currentTimeMillis();
        cache.asMap().compute(key, (ignored, current) -> {
            long currentTime = System.currentTimeMillis();
            if (current != null && current.expiresAt > currentTime) {
                return current;
            }
            Value next = new Value(loader.get(), currentTime, currentTime + ttlMillis);
            loaded.set(next);
            return next;
        });
        Value result = loaded.get();
        return result == null ? cache.getIfPresent(key) : result;
    }

    public void put(Region region, String key, Object value, long ttlMillis) {
        long createdAt = System.currentTimeMillis();
        cache(region).put(key, new Value(value, createdAt, createdAt + ttlMillis));
    }

    public void invalidate(Region region, String key) {
        cache(region).invalidate(key);
    }

    public void invalidateAll() {
        census.invalidateAll();
        search.invalidateAll();
        detail.invalidateAll();
        refreshes.invalidateAll();
    }

    public void invalidateDetails() {
        detail.invalidateAll();
    }

    public boolean beginRefresh(String key) {
        return refreshes.asMap().putIfAbsent(key, Boolean.TRUE) == null;
    }

    public void endRefresh(String key) {
        refreshes.invalidate(key);
    }

    public static String scopeFingerprint(McpPrincipal principal) {
        List<String> permissions = new ArrayList<String>(principal.getPermissions());
        Collections.sort(permissions);
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        return "p:" + permissions
                + "|e:" + sorted(policy == null ? null : policy.getEnvironments())
                + "|n:" + sorted(policy == null ? null : policy.getNamespaces());
    }

    public static String sorted(java.util.Collection<?> values) {
        if (values == null || values.isEmpty()) {
            return "[]";
        }
        List<String> copy = new ArrayList<String>(values.size());
        for (Object value : values) {
            copy.add(String.valueOf(value));
        }
        Collections.sort(copy);
        return copy.toString();
    }

    private Cache<String, Value> cache(Region region) {
        switch (region) {
            case CENSUS:
                return census;
            case SEARCH:
                return search;
            case DETAIL:
                return detail;
            default:
                throw new IllegalArgumentException("Unsupported cache region " + region);
        }
    }

    public enum Region {
        CENSUS,
        SEARCH,
        DETAIL
    }

    public static final class Value {
        public final Object payload;
        public final long createdAt;
        public final long expiresAt;

        public Value(Object payload, long createdAt, long expiresAt) {
            this.payload = payload;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
        }
    }
}
