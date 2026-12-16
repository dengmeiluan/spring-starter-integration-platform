package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.mcp.McpAccessService;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-21 字段级 allowlist + 命名空间作用域的密钥链行为锁：签发收参与归一、
 * 非法值 400（未知字段/密码类字段/空白 ns 项）、原地改与清空、审计快照「前-&gt;后」
 * 带新字段摘要、认证装配（principal 持完整 policy）、口径试算复用同一校验。
 *
 * <p>校验风格照 {@code requireCredentialScope}：报文回显原值并给合法值全集——
 * 白名单拼错键名不报错只会静默少放行，必须当场 400 让签发人知道。
 */
class McpKeyFieldAllowlistTest {

    private static McpKeyService service() {
        return KeyFixtures.service(new InMemoryMcpKeyStore(), new KeyFixtures.TestClock(1_700_000_000_000L));
    }

    private static McpKeySpec spec(String name) {
        McpKeySpec spec = new McpKeySpec();
        spec.setName(name);
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        return spec;
    }

    /** 取 auditLog 里最近一条指定 action 的条目。 */
    private static Map<String, Object> lastAuditEntry(McpKeyRecord record, String action) {
        List<Map<String, Object>> entries = record.getAuditLog();
        for (int index = entries.size() - 1; index >= 0; index--) {
            if (action.equals(entries.get(index).get("action"))) {
                return entries.get(index);
            }
        }
        throw new AssertionError("auditLog 里没有 action=" + action + " 的条目");
    }

    // ───────────── 签发收参 ─────────────

    @Test
    void issueStoresNormalizedAllowlistAndNamespacesAndRedactsThem() {
        McpKeySpec spec = spec("scoped");
        spec.setCredentialScope("full");
        // 去空去重：空白项剔除、重复项合并（判例同 allowedTools/permissions 的 normalize）
        spec.setFieldAllowlist(Arrays.asList(" url ", null, "username", "url"));
        spec.setNamespaces(Arrays.asList(" ns-a ", "ns-a", "ns-b"));
        McpKeyService.Issued issued = service().issue(KeyFixtures.admin(), spec);

        assertEquals(Arrays.asList("url", "username"), issued.getRecord().getFieldAllowlist());
        assertEquals(Arrays.asList("ns-a", "ns-b"), issued.getRecord().getNamespaces());
        Map<String, Object> redacted = issued.getRecord().redacted();
        assertEquals(Arrays.asList("url", "username"), redacted.get("fieldAllowlist"),
                "redacted 回显归一后的清单（面板直接读）");
        assertEquals(Arrays.asList("ns-a", "ns-b"), redacted.get("namespaces"));
    }

    @Test
    void issueWithoutListsLeavesThemNullAndRedactsEmpty() {
        McpKeyService.Issued issued = service().issue(KeyFixtures.admin(), spec("legacy"));
        assertNull(issued.getRecord().getFieldAllowlist(), "不传 = 不限制（null，非空清单）");
        assertNull(issued.getRecord().getNamespaces());
        assertEquals(Arrays.asList(), issued.getRecord().redacted().get("fieldAllowlist"),
                "redacted 对 null 回显空清单（不限制在面板上的形态）");
    }

    @Test
    void issueRejectsUnknownFieldWithFullCatalog() {
        McpKeySpec spec = spec("broken");
        spec.setFieldAllowlist(Arrays.asList("url", "urls"));
        McpKeyException ex = assertThrows(McpKeyException.class, () ->
                service().issue(KeyFixtures.admin(), spec));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("urls"), "报错回显原值：" + ex.getMessage());
        assertTrue(ex.getMessage().contains(McpKeyFieldCatalog.describeAllFields()),
                "报错带合法字段全集，实际=" + ex.getMessage());
    }

    @Test
    void issueRejectsPasswordFieldFromAllowlist() {
        // 用户诉求「最多能查到连接串/账号，暂时不提供密码」：密码类字段进 allowlist
        // 必须当场 400——静默忽略会让签发人以为密码可见性被精确控制了
        for (String secret : Arrays.asList("password", "secretKey", "apiKey", "token", "ro_passwd")) {
            McpKeySpec spec = spec("sneaky-" + secret);
            spec.setFieldAllowlist(Arrays.asList("url", secret));
            McpKeyException ex = assertThrows(McpKeyException.class, () ->
                    service().issue(KeyFixtures.admin(), spec));
            assertEquals(400, ex.getStatus().value(), secret + " 必须被拒");
            assertTrue(ex.getMessage().contains("密码类字段"), "报错说明是密码类拒绝：" + ex.getMessage());
            assertTrue(ex.getMessage().contains(McpKeyFieldCatalog.describeAllFields()),
                    "报错同时给合法全集");
        }
    }

    @Test
    void issueRejectsBlankNamespaceItem() {
        McpKeySpec spec = spec("blank-ns");
        spec.setNamespaces(Arrays.asList("ns-a", "   "));
        McpKeyException ex = assertThrows(McpKeyException.class, () ->
                service().issue(KeyFixtures.admin(), spec));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("namespaces"), "空白 ns 项 400 而非静默丢弃");
    }

    // ───────────── 原地改 / 清空 / 审计快照 ─────────────

    @Test
    void updateChangesListsInPlaceAndEmptyListClears() {
        McpKeyService keyService = service();
        McpKeySpec spec = spec("mutable");
        spec.setFieldAllowlist(Arrays.asList("url", "username"));
        spec.setNamespaces(Arrays.asList("ns-a"));
        McpKeyRecord record = keyService.issue(KeyFixtures.admin(), spec).getRecord();

        // null = 不改（改名字不该顺带清掉边界）
        McpKeySpec untouched = new McpKeySpec();
        untouched.setName("mutable-renamed");
        McpKeyRecord renamed = keyService.update(KeyFixtures.admin(), record.getId(), untouched);
        assertEquals(Arrays.asList("url", "username"), renamed.getFieldAllowlist(), "不传 = 不改");
        assertEquals(Arrays.asList("ns-a"), renamed.getNamespaces(), "不传 = 不改");

        // 收窄 + 扩 ns
        McpKeySpec change = new McpKeySpec();
        change.setFieldAllowlist(Arrays.asList("url"));
        change.setNamespaces(Arrays.asList("ns-a", "ns-b"));
        McpKeyRecord updated = keyService.update(KeyFixtures.admin(), record.getId(), change);
        assertEquals(Arrays.asList("url"), updated.getFieldAllowlist());
        assertEquals(Arrays.asList("ns-a", "ns-b"), updated.getNamespaces());

        // 空清单 = 清空（不限制）
        McpKeySpec clear = new McpKeySpec();
        clear.setFieldAllowlist(Arrays.asList());
        clear.setNamespaces(Arrays.asList());
        McpKeyRecord cleared = keyService.update(KeyFixtures.admin(), record.getId(), clear);
        assertNull(cleared.getFieldAllowlist(), "空清单归一为 null = 不限制");
        assertNull(cleared.getNamespaces());
    }

    @Test
    void updateRejectsIllegalListsSameAsIssue() {
        McpKeyService keyService = service();
        McpKeyRecord record = keyService.issue(KeyFixtures.admin(), spec("guard")).getRecord();

        McpKeySpec unknownField = new McpKeySpec();
        unknownField.setFieldAllowlist(Arrays.asList("not-a-field"));
        assertEquals(400, assertThrows(McpKeyException.class, () ->
                keyService.update(KeyFixtures.admin(), record.getId(), unknownField)).getStatus().value());

        McpKeySpec password = new McpKeySpec();
        password.setFieldAllowlist(Arrays.asList("password"));
        assertEquals(400, assertThrows(McpKeyException.class, () ->
                keyService.update(KeyFixtures.admin(), record.getId(), password)).getStatus().value());

        McpKeySpec blankNs = new McpKeySpec();
        blankNs.setNamespaces(Arrays.asList(" "));
        assertEquals(400, assertThrows(McpKeyException.class, () ->
                keyService.update(KeyFixtures.admin(), record.getId(), blankNs)).getStatus().value(),
                "update 与 issue 同一套校验（非法值不得借 update 洗白）");
    }

    @Test
    void auditSnapshotsCarryFieldsAndNamespacesSummaries() {
        McpKeyService keyService = service();
        McpKeySpec spec = spec("audited");
        spec.setCredentialScope("endpoint-account");
        spec.setFieldAllowlist(Arrays.asList("url", "username"));
        spec.setNamespaces(Arrays.asList("ns-a"));
        McpKeyRecord record = keyService.issue(KeyFixtures.admin(), spec).getRecord();

        // create：签出快照带清单摘要
        assertEquals("endpoint-account fields=[url, username] ns=[ns-a]",
                lastAuditEntry(record, "create").get("credentialScope"),
                "create 快照串带字段/命名空间摘要（扁平串沿袭，不新造容器）");

        // update：前->后 形态（ns 未提交 = 不改，两侧都带 ns=[ns-a]）
        McpKeySpec change = new McpKeySpec();
        change.setCredentialScope("full");
        change.setFieldAllowlist(Arrays.asList("url"));
        McpKeyRecord updated = keyService.update(KeyFixtures.admin(), record.getId(), change);
        assertEquals("endpoint-account fields=[url, username] ns=[ns-a]->full fields=[url] ns=[ns-a]",
                lastAuditEntry(updated, "update").get("credentialScope"),
                "update 快照记「前->后」：清单收窄、ns 不动（null=不改）");

        // rotate：口径与清单都保留
        McpKeyRecord rotated = keyService.rotate(KeyFixtures.admin(), updated.getId()).getRecord();
        assertEquals("full fields=[url] ns=[ns-a](轮换保留)",
                lastAuditEntry(rotated, "rotate").get("credentialScope"),
                "rotate 快照带完整边界并明记保留");
    }

    // ───────────── 认证装配：principal 持完整 policy ─────────────

    @Test
    void authenticateAssemblesPrincipalPolicyFromRecord() {
        McpKeyService keyService = service();
        McpKeySpec spec = spec("wired");
        spec.setCredentialScope("full");
        spec.setFieldAllowlist(Arrays.asList("url", "username"));
        spec.setNamespaces(Arrays.asList("ns-a"));
        McpKeyService.Issued issued = keyService.issue(KeyFixtures.admin(), spec);

        McpAccessService access = new McpAccessService(KeyFixtures.properties(),
                new io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger(), keyService);
        McpPrincipal principal = access.authenticate("Bearer " + issued.getSecret());
        assertNotNull(principal, "store 命中");
        assertEquals(McpCredentialScope.FULL, principal.getCredentialScope(), "档位从 policy 读出");
        assertNotNull(principal.getCredentialPolicy());
        assertTrue(principal.getCredentialPolicy().fieldVisible("url"));
        assertFalse(principal.getCredentialPolicy().fieldVisible("host"));
        assertTrue(principal.getCredentialPolicy().namespaceAllowed("ns-a"));
        assertFalse(principal.getCredentialPolicy().namespaceAllowed("ns-b"));
    }

    @Test
    void legacyKeyAuthenticatesToUnrestrictedPolicy() {
        McpKeyService keyService = service();
        // 不带任何新字段的存量形态（无清单、无 ns；scope 落默认 full）
        McpKeyService.Issued legacy = keyService.issue(KeyFixtures.admin(), spec("legacy-wired"));

        McpAccessService access = new McpAccessService(KeyFixtures.properties(),
                new io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger(), keyService);
        McpPrincipal principal = access.authenticate("Bearer " + legacy.getSecret());
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        assertEquals(McpCredentialScope.ENDPOINT, policy.getCredentialScope(),
                "未指定口径的 key 默认采用安全 endpoint 档（不默认暴露密码/账号）");
        assertNull(policy.getFieldAllowlist());
        assertNull(policy.getNamespaces());
    }

    // ───────────── 口径试算（service 面）：校验同签发 + 确定性 ─────────────

    @Test
    void previewScopeUsesIssueValidationAndSyntheticFixture() {
        McpKeyService keyService = service();
        McpKeySpec spec = new McpKeySpec();
        spec.setCredentialScope("full");
        spec.setFieldAllowlist(Arrays.asList("url", "username"));
        spec.setNamespaces(Arrays.asList("ns-a"));
        Map<String, Object> preview = keyService.previewScope(spec).toMap();

        assertEquals("full", preview.get("credentialScope"));
        assertEquals(Arrays.asList("url", "username"), preview.get("fieldAllowlist"));
        assertEquals(Arrays.asList("ns-a"), preview.get("namespaces"));
        // 前后对照复用同一份裁剪代码：connectionAfter 是 policy.applyTo 的结果
        Map<?, ?> before = (Map<?, ?>) preview.get("connectionBefore");
        Map<?, ?> after = (Map<?, ?>) preview.get("connectionAfter");
        assertTrue(((Map<?, ?>) before.get("detailFields")).size() > 2, "合成行覆盖字段全集");
        assertEquals(2, ((Map<?, ?>) after.get("detailFields")).size(),
                "after 只剩 allowlist 交集字段");
        // url ∈ 坐标族、username ∈ 账号族：两族交集皆非空 → 两摘要都保留
        assertEquals("jdbc:mysql://sample-mysql.internal:3306/sample_db",
                after.get("endpointSummary"), "坐标族交集非空 → endpointSummary 保留");
        assertEquals("app_rw", after.get("principalSummary"), "账号族交集非空 → principalSummary 保留");
        // notes 含资源面诚实边界
        assertTrue(((List<String>) preview.get("notes")).toString().contains("资源面"),
                "notes 必须写明资源面不适用作用域（诚实边界）");

        // 校验同签发：非法字段在试算里就 400
        McpKeySpec bad = new McpKeySpec();
        bad.setCredentialScope("full");
        bad.setFieldAllowlist(Arrays.asList("password"));
        assertEquals(400, assertThrows(McpKeyException.class, () ->
                keyService.previewScope(bad)).getStatus().value(), "试算与签发同一套校验");

        // 确定性：同一入参两次试算逐字节一致（fixture 全合成，不读真实目录）
        assertEquals(keyService.previewScope(spec).toMap(), preview, "试算是纯函数");
    }
}
