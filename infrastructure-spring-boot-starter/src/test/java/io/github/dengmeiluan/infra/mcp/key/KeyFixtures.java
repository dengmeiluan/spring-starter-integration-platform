package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * 密钥面测试夹具（类名刻意不含 Test/Mcp 前缀：既不会被 surefire 当测试类，
 * 也不会被 {@code -Dtest=*Mcp*} 选中，避免"夹具被当成测试跑"的假绿/假红）。
 *
 * <p>时钟由夹具注入：限流窗口、UTC 日/月边界都是**时间**语义，靠 {@code Thread.sleep}
 * 跨过 60 秒既慢又不稳定；可推进的时钟才是这类断言的正确工具。
 */
final class KeyFixtures {

    static final String ADMIN_USER = "ops-admin";
    static final String OP_USER = "alice";
    static final String OTHER_USER = "bob";

    private KeyFixtures() {
    }

    /** 可推进的时钟。 */
    static final class TestClock implements LongSupplier {
        private long now;

        TestClock(long start) {
            this.now = start;
        }

        @Override
        public long getAsLong() {
            return now;
        }

        void advance(long millis) {
            this.now += millis;
        }

        void set(long millis) {
            this.now = millis;
        }
    }

    static McpProperties properties() {
        McpProperties properties = new McpProperties();
        properties.setEnabled(true);
        properties.setKeyEncryptionKey("unit-test-master-key");
        return properties;
    }

    static McpToolRegistry registry() {
        return new McpToolRegistry();
    }

    static McpKeyService service(McpKeyStore store, McpProperties properties, LongSupplier clock) {
        return new McpKeyService(properties, store,
                new McpSecretCipher(properties.getKeyEncryptionKey()), registry(),
                new NoOpInfrastructureAuditLogger(), clock);
    }

    static McpKeyService service(McpKeyStore store, LongSupplier clock) {
        return service(store, properties(), clock);
    }

    /** 持 manage-all 的管理员（可代签、可见全部）。 */
    static McpKeyService.Caller admin() {
        return new McpKeyService.Caller(ADMIN_USER, permissions(
                McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                McpKeyPermissions.KEY_REVOKE, McpKeyPermissions.KEY_MANAGE_ALL,
                "infra:connection:view", "infra:connection:config",
                "infra:resource-locator:view", "infra:resource-locator:config"));
    }

    /** 普通签发人：只能签自己的，且不得超出自身权限集。 */
    static McpKeyService.Caller operator() {
        return new McpKeyService.Caller(OP_USER, permissions(
                McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                McpKeyPermissions.KEY_REVOKE,
                "infra:connection:view", "infra:resource-locator:view"));
    }

    static McpKeyService.Caller otherOperator() {
        return new McpKeyService.Caller(OTHER_USER, permissions(
                McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                McpKeyPermissions.KEY_REVOKE,
                "infra:connection:view", "infra:resource-locator:view"));
    }

    static McpKeyService.Caller viewer() {
        return new McpKeyService.Caller("read-only-guest",
                permissions(McpKeyPermissions.OVERVIEW));
    }

    static Set<String> permissions(String... permissions) {
        return new HashSet<String>(Arrays.asList(permissions));
    }

    /** 签发一把「读过两个中心」的 key。 */
    static McpKeyService.Issued issueReadOnly(McpKeyService service, McpKeyService.Caller caller) {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("cursor-readonly");
        spec.setPermissions(Arrays.asList("infra:connection:view", "infra:resource-locator:view"));
        return service.issue(caller, spec);
    }
}
