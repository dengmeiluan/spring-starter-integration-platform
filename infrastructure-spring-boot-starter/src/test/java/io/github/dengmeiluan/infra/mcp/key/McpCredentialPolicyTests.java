package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link McpCredentialPolicy} 行为锁（2026-11-21 字段级 allowlist + 命名空间作用域）。
 *
 * <p>核心钉三件事：
 * <ol>
 *   <li><b>交集语义（只收不放）</b>：可见字段 = 档允许 ∩ allowlist——非 full 档
 *       detailFields 已被清空，allowlist 交集只会更少，永远不能比所在档更宽；</li>
 *   <li><b>摘要按族归零</b>：allowlist 与坐标族/账号族交集为空时对应摘要置 null
 *       ——摘要与字段不同口径就是「字段都收了、摘要还躺在第一屏」；</li>
 *   <li><b>fromKey 兼容</b>：yml/存量 key（无字段）→ 不限制，行为与 full 零差异。</li>
 * </ol>
 */
class McpCredentialPolicyTests {

    private static final Set<String> ALLOWLIST_URL_USERNAME = set("url", "username");
    private static final Set<String> ALLOWLIST_URL_ONLY = set("url");
    private static final Set<String> ALLOWLIST_USERNAME_ONLY = set("username");
    private static final Set<String> ALLOWLIST_OTHER_ONLY = set("database");

    private static Set<String> set(String... values) {
        return new LinkedHashSet<String>(Arrays.asList(values));
    }

    /** 全集样例行：坐标族 + 账号族 + 其他族各取代表 + 两个摘要 + 目录元信息。 */
    private static InfrastructureConnectionVO row() {
        Map<String, String> details = new LinkedHashMap<String, String>();
        details.put("url", "jdbc:mysql://mysql.qa.internal:3306/app");
        details.put("host", "mysql.qa.internal");
        details.put("port", "3306");
        details.put("username", "app_rw");
        details.put("rwUser", "app_rw");
        details.put("database", "app");
        return InfrastructureConnectionVO.builder()
                .connectionId("c-1")
                .displayName("orders-db")
                .namespaceId("ns-a")
                .endpointSummary("jdbc:mysql://mysql.qa.internal:3306/app")
                .principalSummary("app_rw")
                .observedFieldNames(Arrays.asList("url", "host", "port", "username", "rwUser", "database"))
                .detailFields(details)
                .allowedRevealFields(Arrays.asList("password"))
                .allowedCopyFormats(Arrays.asList("jdbc-url"))
                .healthState("HEALTHY")
                .build();
    }

    private static McpCredentialPolicy policy(McpCredentialScope scope, Set<String> allowlist) {
        return new McpCredentialPolicy(scope, allowlist, null);
    }

    // ───────────── ① 交集语义（只收不放） ─────────────

    @Test
    void nullAllowlistIsUnrestrictedEvenForNonFullScope() {
        InfrastructureConnectionVO source = row();
        // full + 无 allowlist：原样返回同一实例（默认态零开销、零行为变化）
        assertSame(source, policy(McpCredentialScope.FULL, null).applyTo(source));
        // 受限档 + 无 allowlist：与 scope.applyTo 等价（EA 保留两摘要、清 detail/揭示位）
        InfrastructureConnectionVO ea = policy(McpCredentialScope.ENDPOINT_ACCOUNT, null).applyTo(source);
        assertEquals("jdbc:mysql://mysql.qa.internal:3306/app", ea.getEndpointSummary());
        assertEquals("app_rw", ea.getPrincipalSummary());
        assertTrue(ea.getDetailFields().isEmpty(), "EA 档无 allowlist：detailFields 仍按档清空");
        assertEquals("orders-db", ea.getDisplayName(), "目录元信息任何策略都不动");
    }

    @Test
    void fullScopeWithAllowlistIntersectsDetailFieldsAndObservedNames() {
        InfrastructureConnectionVO after = policy(McpCredentialScope.FULL, ALLOWLIST_URL_USERNAME)
                .applyTo(row());
        // 交集：url/username 保留，host/port/rwUser/database 收掉
        assertEquals(2, after.getDetailFields().size());
        assertEquals("jdbc:mysql://mysql.qa.internal:3306/app", after.getDetailFields().get("url"));
        assertEquals("app_rw", after.getDetailFields().get("username"));
        assertFalse(after.getDetailFields().containsKey("host"));
        assertEquals(Arrays.asList("url", "username"), after.getObservedFieldNames(),
                "observedFieldNames 与 detailFields 同口径交集，否则「观测到但没有」自相矛盾");
    }

    @Test
    void allowlistNeverWidensARestrictedScope() {
        // 只收不放的关键断言：EA 档 + 「宽」allowlist，detailFields 仍为空——
        // 档先把字段面清零，交集只能在零上做，allowlist 写得再宽也放不出一个字段
        InfrastructureConnectionVO ea = policy(McpCredentialScope.ENDPOINT_ACCOUNT,
                set("url", "username", "host", "port", "rwUser", "database")).applyTo(row());
        assertTrue(ea.getDetailFields().isEmpty(), "非 full 档 detailFields 已清空，allowlist 不能放宽");
        // observedFieldNames 是「解析器看到过哪些字段名」的元信息：任何档都不清
        //（McpCredentialScope.applyTo 不碰它），allowlist 交集仍按清单收窄
        assertEquals(Arrays.asList("url", "host", "port", "username", "rwUser", "database"),
                ea.getObservedFieldNames(), "宽 allowlist 交集后 observed 保留全部名字");
        InfrastructureConnectionVO eaNarrow = policy(McpCredentialScope.ENDPOINT_ACCOUNT,
                set("url")).applyTo(row());
        assertEquals(Arrays.asList("url"), eaNarrow.getObservedFieldNames(),
                "窄 allowlist 同样收窄 observed（字段名与字段值同口径）");
        // 两摘要保留是 EA 档自身的语义（档允许），不是 allowlist 放出来的
        assertEquals("jdbc:mysql://mysql.qa.internal:3306/app", ea.getEndpointSummary());
        assertEquals("app_rw", ea.getPrincipalSummary());
        // meta 档 + 宽 allowlist：摘要照样归零
        InfrastructureConnectionVO meta = policy(McpCredentialScope.META,
                set("url", "username")).applyTo(row());
        assertNull(meta.getEndpointSummary(), "meta 档 endpointSummary=null，allowlist 不能放回");
        assertNull(meta.getPrincipalSummary(), "meta 档 principalSummary=null，allowlist 不能放回");
        assertNull(policy(McpCredentialScope.FULL, null).applyTo(null), "null 行任何策略都返回 null");
    }

    @Test
    void emptyAllowlistNormalizesToUnrestricted() {
        // 空集与 null 语义等价（归一为 null）：签发链「传空清单=清空=不限制」的读取侧依据
        InfrastructureConnectionVO after = policy(McpCredentialScope.FULL,
                Collections.<String>emptySet()).applyTo(row());
        assertEquals(6, after.getDetailFields().size(), "空 allowlist = 不限制");
        assertNull(policy(McpCredentialScope.FULL, Collections.<String>emptySet()).getFieldAllowlist());
    }

    // ───────────── ② 摘要按族归零 ─────────────

    @Test
    void endpointSummaryZeroesWhenEndpointFamilyIntersectIsEmpty() {
        // allowlist 只含账号族：坐标族交集为空 → endpointSummary 置 null
        InfrastructureConnectionVO after = policy(McpCredentialScope.FULL, ALLOWLIST_USERNAME_ONLY)
                .applyTo(row());
        assertNull(after.getEndpointSummary(), "坐标族 ∩ allowlist = ∅ → endpointSummary 置 null");
        assertEquals("app_rw", after.getPrincipalSummary(), "账号族交集非空 → principalSummary 保留");
        // allowlist 只含其他族（database）：两族交集皆空 → 两摘要都归零
        InfrastructureConnectionVO otherOnly = policy(McpCredentialScope.FULL, ALLOWLIST_OTHER_ONLY)
                .applyTo(row());
        assertNull(otherOnly.getEndpointSummary());
        assertNull(otherOnly.getPrincipalSummary());
        assertEquals(1, otherOnly.getDetailFields().size(), "database 本身仍在交集里");
    }

    @Test
    void principalSummaryZeroesWhenPrincipalFamilyIntersectIsEmpty() {
        // allowlist 只含坐标族：账号族交集为空 → principalSummary 置 null
        InfrastructureConnectionVO after = policy(McpCredentialScope.FULL, ALLOWLIST_URL_ONLY)
                .applyTo(row());
        assertNull(after.getPrincipalSummary(), "账号族 ∩ allowlist = ∅ → principalSummary 置 null");
        assertEquals("jdbc:mysql://mysql.qa.internal:3306/app", after.getEndpointSummary(),
                "坐标族交集非空 → endpointSummary 保留");
    }

    // ───────────── ③ fieldVisible ─────────────

    @Test
    void fieldVisibleFollowsScopeThenAllowlist() {
        // full + 不限制：全可见
        McpCredentialPolicy unrestricted = policy(McpCredentialScope.FULL, null);
        assertTrue(unrestricted.fieldVisible("url"));
        assertTrue(unrestricted.fieldVisible("username"));
        // full + allowlist：按成员判定
        McpCredentialPolicy restricted = policy(McpCredentialScope.FULL, ALLOWLIST_URL_USERNAME);
        assertTrue(restricted.fieldVisible("url"));
        assertFalse(restricted.fieldVisible("host"), "full 档允许但不在 allowlist → 不可见");
        // 非 full 档：一律不可见（detailFields 已被档清空，allowlist 只能收不能放）
        McpCredentialPolicy ea = policy(McpCredentialScope.ENDPOINT_ACCOUNT, ALLOWLIST_URL_USERNAME);
        assertFalse(ea.fieldVisible("url"), "非 full 档 fieldVisible 恒 false");
        assertFalse(ea.fieldVisible(null));
        assertFalse(restricted.fieldVisible(null));
    }

    // ───────────── ④ namespaceAllowed 边界 ─────────────

    @Test
    void namespaceAllowedBoundaries() {
        // 无作用域 = 不限制（真）：包括 null namespaceId 的行
        McpCredentialPolicy unrestricted = policy(McpCredentialScope.FULL, null);
        assertTrue(unrestricted.namespaceAllowed("ns-a"));
        assertTrue(unrestricted.namespaceAllowed(null));
        // 有作用域：成员判定；null namespaceId（无 ns 的行）fail-closed
        McpCredentialPolicy scoped = new McpCredentialPolicy(McpCredentialScope.FULL,
                null, set("ns-a", "ns-b"));
        assertTrue(scoped.namespaceAllowed("ns-a"));
        assertTrue(scoped.namespaceAllowed("ns-b"));
        assertFalse(scoped.namespaceAllowed("ns-c"), "圈外命名空间必须挡住");
        assertFalse(scoped.namespaceAllowed(null), "无 ns 的行不属于任何所列命名空间（fail-closed）");
    }

    // ───────────── ⑤ fromKey 兼容（yml/存量 key） ─────────────

    @Test
    void fromKeyTreatsLegacyRecordAsUnrestricted() {
        McpKeyRecord legacy = new McpKeyRecord();
        legacy.setId("legacy-1");
        legacy.setCredentialScope(null);
        McpCredentialPolicy policy = McpCredentialPolicy.fromKey(legacy);
        assertNull(policy.getFieldAllowlist(), "存量 key 无字段 → 不限制");
        assertNull(policy.getNamespaces());
        assertEquals(McpCredentialScope.FULL, policy.getCredentialScope(), "存量口径 null → full");
        InfrastructureConnectionVO source = row();
        assertSame(source, policy.applyTo(source), "存量 key 的裁剪 = 原样（零行为变化）");

        assertEquals(McpCredentialPolicy.FULL_POLICY, McpCredentialPolicy.fromKey(null),
                "null 记录回落 FULL_POLICY（防溃散，不抛 NPE）");
    }

    @Test
    void fromKeyAssemblesScopeAllowlistAndNamespaces() {
        McpKeyRecord record = new McpKeyRecord();
        record.setId("scoped-1");
        record.setCredentialScope("full");
        record.setFieldAllowlist(Arrays.asList("url", "username"));
        record.setNamespaces(Arrays.asList("ns-a"));
        McpCredentialPolicy policy = McpCredentialPolicy.fromKey(record);
        assertEquals(McpCredentialScope.FULL, policy.getCredentialScope());
        assertTrue(policy.fieldVisible("url"));
        assertFalse(policy.fieldVisible("host"));
        assertTrue(policy.namespaceAllowed("ns-a"));
        assertFalse(policy.namespaceAllowed("ns-b"));
        assertEquals(set("url", "username"), policy.getFieldAllowlist(), "fromKey 保留清单顺序（面板稳定显示）");
        assertEquals(set("ns-a"), policy.getNamespaces());
    }

    // ───────────── ⑥ 密码类字段不进目录（校验层拒收的词汇表依据） ─────────────

    @Test
    void catalogRejectsSecretFieldsAndAcceptsOnlyKnownOnes() {
        // 密码类：任何形态都不可进 allowlist（校验层据此 400，这里钉词汇表本身）
        for (String secret : Arrays.asList("password", "passwd", "pwd", "secretKey",
                "apiKey", "token", "authorization", "credential", "ro_passwd")) {
            assertTrue(McpKeyFieldCatalog.isSecretField(secret), secret + " 必须判密码类");
            assertFalse(McpKeyFieldCatalog.isAllowableField(secret), secret + " 不得进合法全集");
        }
        // accessKey 是账号不是密码（AK/SK 对里的 AK）：可进 allowlist（PRINCIPAL 族）
        assertFalse(McpKeyFieldCatalog.isSecretField("accessKey"), "AK 是账号（用户诉求：最多查到连接串/账号）");
        assertTrue(McpKeyFieldCatalog.isAllowableField("accessKey"));
        assertEquals("principal", McpKeyFieldCatalog.familyOf("accessKey"));
        // 未知字段：不可进 allowlist
        assertFalse(McpKeyFieldCatalog.isAllowableField("urls"), "拼错键名必须在校验层被 400 挡住");
        assertEquals("endpoint", McpKeyFieldCatalog.familyOf("url"));
        assertEquals("other", McpKeyFieldCatalog.familyOf("database"));
    }
}
