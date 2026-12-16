package io.github.dengmeiluan.infra.mcp.key;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    /** G3 夹具：带全局默认口径（infrastructure.mcp.default-credential-scope）的服务。 */
    private static McpKeyService serviceWithDefaultScope(String defaultScope) {
        io.github.dengmeiluan.infra.mcp.McpProperties properties = KeyFixtures.properties();
        properties.setDefaultCredentialScope(defaultScope);
        return KeyFixtures.service(new InMemoryMcpKeyStore(), properties,
                new KeyFixtures.TestClock(1_700_000_000_000L));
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
    void storedNullBlankResolvesToEndpointAndUnknownFailsClosedToMeta() {
        assertEquals(McpCredentialScope.ENDPOINT, McpCredentialScope.ofStored(null), "缺省记录 = endpoint（安全默认）");
        assertEquals(McpCredentialScope.ENDPOINT, McpCredentialScope.ofStored("  "), "空白 = endpoint");
        assertEquals(McpCredentialScope.META, McpCredentialScope.ofStored("half-open"),
                "未知值按 fail-closed 收窄为 meta，绝不静默放大为 full");
        assertEquals(McpCredentialScope.ENDPOINT_ACCOUNT,
                McpCredentialScope.parseStrict(" endpoint-account "), "严格解析 trim 后命中");
        assertNull(McpCredentialScope.parseStrict(null));
        assertNull(McpCredentialScope.parseStrict("FULL"),
                "wire 名是 kebab-case 小写（full 不是 FULL）——大小写敏感，让签发人写对");
    }

    // ───────────────────────── 签发 / 更新 / 轮换 ─────────────────────────

    @Test
    void issueWithoutScopeDefaultsToEndpointAndRedactsIt() {
        McpKeyService.Issued issued = service().issue(KeyFixtures.admin(), spec("legacy", null));
        assertEquals("endpoint", issued.getRecord().getCredentialScope(), "不传口径 = 默认 endpoint（不默认暴露密码）");
        assertEquals("endpoint", issued.getRecord().redacted().get("credentialScope"),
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

    // ───────────────────────── G3 全局默认口径 ─────────────────────────

    @Test
    void issueOmittingScopeFollowsConfiguredGlobalDefault() {
        McpKeyService.Issued issued = serviceWithDefaultScope("endpoint").issue(
                KeyFixtures.admin(), spec("delegated", null));
        assertEquals("endpoint", issued.getRecord().getCredentialScope(),
                "宿主配了默认档 → 签发缺省跟走（而不是写死 full）");
    }

    @Test
    void explicitScopeOverridesGlobalDefault() {
        McpKeyService.Issued issued = serviceWithDefaultScope("endpoint").issue(
                KeyFixtures.admin(), spec("tighter", "meta"));
        assertEquals("meta", issued.getRecord().getCredentialScope(),
                "spec 显式给值永远压过全局默认（收紧与放宽都一样）");
    }

    @Test
    void invalidExplicitScopeIsStillRejectedWhenDefaultIsConfigured() {
        McpKeyService keyService = serviceWithDefaultScope("endpoint");
        McpKeyException ex = assertThrows(McpKeyException.class, () ->
                keyService.issue(KeyFixtures.admin(), spec("broken", "everything")));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("everything"),
                "spec 显式给值仍严格校验（全局默认只兜「没给」的缺省，不洗白非法值）");
    }

    @Test
    void unknownGlobalDefaultWarnsAndFallsBackToMeta() {
        // WARN 走日志；行为断言钉 fail-closed 回落：默认档配错不能静默放大为 full
        McpKeyService.Issued issued = serviceWithDefaultScope("read-everything").issue(
                KeyFixtures.admin(), spec("odd-default", null));
        assertEquals("meta", issued.getRecord().getCredentialScope(),
                "默认档非空但未知 → WARN 并 fail-closed 回落 meta");
    }

    @Test
    void updateWithEmptyScopeKeepsExistingEvenWhenGlobalDefaultDiffers() {
        McpKeyService keyService = serviceWithDefaultScope("endpoint");
        McpKeyRecord record = keyService.issue(KeyFixtures.admin(), spec("pinned", "meta"))
                .getRecord();

        McpKeySpec untouched = new McpKeySpec();
        untouched.setName("pinned-renamed");
        assertEquals("meta", keyService.update(KeyFixtures.admin(), record.getId(), untouched)
                        .getCredentialScope(),
                "update 不传口径 = 不改（null=不改 语义不因全局默认而变——默认只作用于签发缺省，"
                        + "否则改个名字就把已收紧的 key 悄悄换成默认档）");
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

    // ───────────────────────── G4① 管理动作留档带口径 ─────────────────────────

    /** 取记录 auditLog 里最近一条指定 action 的条目（appendAudit 只保 30 条尾巴）。 */
    private static Map<String, Object> lastAuditEntry(McpKeyRecord record, String action) {
        java.util.List<Map<String, Object>> entries = record.getAuditLog();
        for (int index = entries.size() - 1; index >= 0; index--) {
            if (action.equals(entries.get(index).get("action"))) {
                return entries.get(index);
            }
        }
        throw new AssertionError("auditLog 里没有 action=" + action + " 的条目");
    }

    @Test
    void issueAuditLogRecordsIssuedScope() {
        McpKeyService.Issued issued = service().issue(KeyFixtures.admin(),
                spec("audited", "endpoint-account"));
        Map<String, Object> entry = lastAuditEntry(issued.getRecord(), "create");
        assertEquals("endpoint-account", entry.get("credentialScope"),
                "create 条目记签出档——「谁在什么时候发了一把什么口径的 key」是追问的起点");
    }

    @Test
    void updateAuditLogRecordsBeforeAfterScope() {
        McpKeyService keyService = service();
        McpKeyRecord record = keyService.issue(KeyFixtures.admin(), spec("narrowing", null))
                .getRecord();
        McpKeySpec change = new McpKeySpec();
        change.setCredentialScope("meta");
        McpKeyRecord updated = keyService.update(KeyFixtures.admin(), record.getId(), change);

        assertEquals("endpoint->meta", lastAuditEntry(updated, "update").get("credentialScope"),
                "update 条目记改前→改后（缺省签发起点为 endpoint）");
    }

    @Test
    void rotateAuditLogRecordsPreservedScope() {
        McpKeyService keyService = service();
        McpKeyRecord record = keyService.issue(KeyFixtures.admin(), spec("rotating-audit", "endpoint"))
                .getRecord();
        McpKeyRecord rotated = keyService.rotate(KeyFixtures.admin(), record.getId()).getRecord();

        assertEquals("endpoint(轮换保留)", lastAuditEntry(rotated, "rotate").get("credentialScope"),
                "rotate 条目明记「口径保留」——轮换换凭据不换边界，留档要说得出来");
    }

    @Test
    void revokeAuditLogKeepsLegacyShapeWithoutScope() {
        McpKeyService keyService = service();
        McpKeyRecord record = keyService.issue(KeyFixtures.admin(), spec("leaving", "meta"))
                .getRecord();
        McpKeyRecord revoked = keyService.revoke(KeyFixtures.admin(), record.getId());
        assertFalse(lastAuditEntry(revoked, "revoke").containsKey("credentialScope"),
                "revoke 不改口径，条目维持既有形状（最小改动：只给 create/update/rotate 加口径）");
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
