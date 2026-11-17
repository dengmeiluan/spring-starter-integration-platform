package io.github.dengmeiluan.infra.mcp.key;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 内存档的索引语义（回归：2026-11-17 实测踩到过）。
 *
 * <p>内存档刻意返回**同一实例**（配额窗口要原地推进，见 {@link InMemoryMcpKeyStore} 类注释）。
 * 副作用是：service 轮换时先改字段、后调 {@code update}，若 {@code update} 靠
 * 「新旧哈希是否相等」判断要不要摘旧索引，比较永远相等 —— 旧明文轮换后仍然能认证。
 * 这组用例把「按值清除」这条实现细节钉死：它不是优化，是撤销/轮换能不能真生效的前提。
 */
class McpInMemoryKeyStoreTest {

    private static McpKeyRecord record(String id, String hash) {
        McpKeyRecord record = new McpKeyRecord();
        record.setId(id);
        record.setPrefix("infra_mcp_x");
        record.setName("k-" + id);
        record.setOwner("alice");
        record.setRole("OPERATOR");
        record.setKeyHash(hash);
        record.setCreatedAt(1_700_000_000_000L);
        return record;
    }

    @Test
    void inPlaceHashChangeOnTheSharedInstancePurgesTheOldIndex() {
        InMemoryMcpKeyStore store = new InMemoryMcpKeyStore();
        McpKeyRecord record = record("k1", "hash-old");
        store.create(record);

        // 模拟轮换：service 拿到的是同一实例，就地改哈希后再 update
        record.setKeyHash("hash-new");
        store.update(record);

        assertNull(store.findByHash("hash-old"), "旧哈希必须查不到（否则旧明文轮换后仍可用）");
        assertNotNull(store.findByHash("hash-new"));
    }

    @Test
    void replacingTheObjectWithANewHashAlsoPurges() {
        InMemoryMcpKeyStore store = new InMemoryMcpKeyStore();
        store.create(record("k2", "hash-1"));

        McpKeyRecord replacement = record("k2", "hash-2");
        store.update(replacement);

        assertNull(store.findByHash("hash-1"));
        assertEquals("hash-2", store.findByHash("hash-2").getKeyHash());
    }

    @Test
    void revokeKeepsTheRowAndRecordsTheTimestamp() {
        InMemoryMcpKeyStore store = new InMemoryMcpKeyStore();
        store.create(record("k3", "hash-3"));

        McpKeyRecord revoked = store.revoke("k3", 1_700_000_100_000L);

        assertNotNull(store.findById("k3"), "撤销不删行：审计要留证");
        assertEquals(1_700_000_100_000L, revoked.getRevokedAt());
        assertEquals(1, store.list().size());
        assertNull(store.update(record("ghost", "hash-x")), "更新不存在的行返回 null");
    }

    @Test
    void missingLookupsReturnNullInsteadOfThrowing() {
        InMemoryMcpKeyStore store = new InMemoryMcpKeyStore();
        assertNull(store.findById(null));
        assertNull(store.findByHash(null));
        assertNull(store.revoke("nope", 1L));
    }
}
