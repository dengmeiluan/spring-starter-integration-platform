package io.github.dengmeiluan.infra.mcp.key;

import com.github.benmanes.caffeine.cache.Cache;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpKeyCaffeineAuthCacheTest {

    @Test
    void keepsWarmEntriesWhenCachePassesOldClearThresholdAndExpiresAtFiveSeconds() throws Exception {
        AtomicLong clock = new AtomicLong(1_760_000_000_000L);
        McpKeyStore store = mock(McpKeyStore.class);
        when(store.findByHash(anyString())).thenAnswer(invocation -> {
            McpKeyRecord record = new McpKeyRecord();
            record.setId(invocation.getArgument(0, String.class));
            return record;
        });
        McpKeyService keyService = new McpKeyService(new McpProperties(), store,
                new McpSecretCipher("test-master-key-0123456789abcdef"), null, null, clock::get, null);
        try {
            assertNotNull(keyService.authenticate("hot-key"));
            for (int index = 0; index < 2200; index++) {
                assertNotNull(keyService.authenticate("key-" + index));
            }
            verify(store, times(2201)).findByHash(anyString());

            assertNotNull(keyService.authenticate("hot-key"));
            verify(store, times(2201)).findByHash(anyString());

            clock.addAndGet(5000L);
            assertNotNull(keyService.authenticate("hot-key"));
            verify(store, times(2202)).findByHash(anyString());

            Field field = McpKeyService.class.getDeclaredField("authCache");
            field.setAccessible(true);
            Cache<?, ?> cache = (Cache<?, ?>) field.get(keyService);
            assertTrue(cache.policy().eviction().isPresent());
            assertEquals(4096L, cache.policy().eviction().orElseThrow().getMaximum());
        } finally {
            keyService.destroy();
        }
    }
}
