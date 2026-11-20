package io.github.dengmeiluan.infra.mcp.key;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-20 credentialScope 的密钥链行为锁：签发收参（非法值拒）、原地改口径、
 * 轮换保留口径、redacted 回显、存量记录（无值）=full、JDBC 档整记录往返。
 *
 * <p>口径是凭据边界：拼错值静默落成默认 full 等于把「最宽档」发给以为自己在收紧的
 * 签发人——非法值必须像 role 一样报错并给出合法值全集。
 */
class McpKeyCredentialScopeTest {

    private static McpKeyService service() {
        return KeyFixtures.service(new InMemoryMcpKeyStore(), new KeyFixtures.TestClock(1_700_000_000_000L));
    }

    private static McpKeySpec spec(String name, String credentialScope) {
        McpKeySpec spec = new McpKeySpec();
        spec.setName(name);
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        if (credentialScope != null) {
            spec.setCredentialScope(credentialScope);
        }
        return spec;
    }

    // ───────────────────────── 解析口径 ─────────────────────────

    @Test
    void storedNullBlankOrUnknownResolvesToFull() {
        assertEquals(McpCredentialScope.FULL, McpCredentialScope.ofStored(null), "存量记录无值 = full");
        assertEquals(McpCredentialScope.FULL, McpCredentialScope.ofStored("  "), "空白 = full");
        assertEquals(McpCredentialScope.FULL, McpCredentialScope.ofStored("half-open"),
                "未知值（只能来自绕过签发链的直改库）按 full——与置 null 等价，不另造报错路径");
        assertEquals(McpCredentialScope.ENDPOINT_ACCOUNT,
                McpCredentialScope.parseStrict(" endpoint-account "), "严格解析 trim 后命中");
        assertNull(McpCredentialScope.parseStrict(null));
        assertNull(McpCredentialScope.parseStrict("FULL"),
                "wire 名是 kebab-case 小写（full 不是 FULL）——大小写敏感，让签发人写对");
    }

    // ───────────────────────── 签发 / 更新 / 轮换 ─────────────────────────

    @Test
    void issueWithoutScopeDefaultsToFullAndRedactsIt() {
        McpKeyService.Issued issued = service().issue(KeyFixtures.admin(), spec("legacy", null));
        assertEquals("full", issued.getRecord().getCredentialScope(), "不传口径 = 默认 full");
        assertEquals("full", issued.getRecord().redacted().get("credentialScope"),
                "redacted 视图回显归一后的口径（面板直接读）");
    }

    @Test
    void issueWithExplicitScopeStoresWireName() {
        McpKeyService.Issued issued = service().issue(KeyFixtures.admin(),
                spec("limited", "endpoint-account"));
        assertEquals("endpoint-account", issued.getRecord().getCredentialScope());
        assertEquals("endpoint-account",
                issued.getRecord().redacted().get("credentialScope"));
        assertEquals(McpCredentialScope.ENDPOINT_ACCOUNT,
                McpCredentialScope.ofStored(issued.getRecord().getCredentialScope()));
    }

    @Test
    void issueWithInvalidScopeIsRejectedWithValidValues() {
        McpKeyService keyService = service();
        McpKeyException ex = assertThrows(McpKeyException.class, () ->
                keyService.issue(KeyFixtures.admin(), spec("broken", "endpoint+account")));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("full / endpoint-account / endpoint / meta"),
                "报错带合法值全集，实际=" + ex.getMessage());
        assertTrue(ex.getMessage().contains("endpoint+account"), "报错回显原值");
    }

    @Test
    void updateChangesScopeInPlaceAndEmptyKeepsIt() {
        McpKeyService keyService = service();
        McpKeyRecord record = keyService.issue(KeyFixtures.admin(), spec("mutable", null)).getRecord();

        McpKeySpec narrowing = new McpKeySpec();
        narrowing.setCredentialScope("meta");
        assertEquals("meta", keyService.update(KeyFixtures.admin(), record.getId(), narrowing)
                .getCredentialScope(), "口径可原地收紧（与配额同款 null=不改 语义）");

        McpKeySpec untouched = new McpKeySpec();
        untouched.setName("mutable-renamed");
        assertEquals("meta", keyService.update(KeyFixtures.admin(), record.getId(), untouched)
                .getCredentialScope(), "不传口径 = 不改");

        McpKeyException ex = assertThrows(McpKeyException.class, () -> {
            McpKeySpec invalid = new McpKeySpec();
            invalid.setCredentialScope("everything");
            keyService.update(KeyFixtures.admin(), record.getId(), invalid);
        });
        assertEquals(400, ex.getStatus().value(), "改口径同样只收四档");
    }

    @Test
    void rotatePreservesScopeButChangesSecret() {
        McpKeyService keyService = service();
        McpKeyService.Issued first = keyService.issue(KeyFixtures.admin(), spec("rotating", "endpoint"));
        McpKeyService.Issued rotated = keyService.rotate(KeyFixtures.admin(), first.getRecord().getId());
        assertEquals("endpoint", rotated.getRecord().getCredentialScope(),
                "轮换保留口径边界（rotate 换凭据不换权限，口径是边界的一部分）");
        assertNotEquals(first.getSecret(), rotated.getSecret());
        assertNull(keyService.authenticate(first.getSecret()), "旧明文立即失效");
        assertNotNull(keyService.authenticate(rotated.getSecret()));
    }

    // ───────────────────────── JDBC 档往返 ─────────────────────────

    @Test
    void jdbcStoreRoundTripsCredentialScopeAndKeepsLegacyNull() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:mcp_key_scope;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        McpKeyStore store = new JdbcMcpKeyStore(dataSource, new com.fasterxml.jackson.databind.ObjectMapper());

        McpKeyRecord scoped = new McpKeyRecord();
        scoped.setId("scope-1");
        scoped.setPrefix("infra_mcp_scoped");
        scoped.setName("scoped-key");
        scoped.setOwner("alice");
        scoped.setRole("OPERATOR");
        scoped.setKeyHash("hash-scope");
        scoped.setPermissions(Arrays.asList("infra:connection:view"));
        scoped.setCredentialScope("endpoint-account");
        scoped.setCreatedAt(1_700_000_000_000L);
        store.create(scoped);
        assertEquals("endpoint-account", store.findById("scope-1").getCredentialScope(),
                "JDBC 档：口径列整记录往返不丢（丢了=重启后静默升回 full）");
        assertEquals("endpoint-account", store.findByHash("hash-scope").getCredentialScope());

        McpKeyRecord legacy = new McpKeyRecord();
        legacy.setId("legacy-1");
        legacy.setPrefix("infra_mcp_legacy");
        legacy.setName("legacy-key");
        legacy.setOwner("alice");
        legacy.setRole("VIEWER");
        legacy.setKeyHash("hash-legacy");
        legacy.setCreatedAt(1_700_000_000_001L);
        store.create(legacy);
        assertNull(store.findById("legacy-1").getCredentialScope(),
                "存量记录往返保持 null（读取侧按 full 解释，不把落库值改写成 full）");
    }
}
