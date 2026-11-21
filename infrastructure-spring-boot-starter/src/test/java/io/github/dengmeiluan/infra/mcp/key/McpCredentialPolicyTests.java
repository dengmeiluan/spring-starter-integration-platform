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
    /** 固定「当下」（2023-11-14T22:13:20Z）：override 的 expiresAt 判定用它，测试可推进语义靠注入。 */
    private static final long T0 = 1_700_000_000_000L;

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

    // ───────────── ⑦ scopeOverrides 装配语义（2026-11-21 波8：按连接粒度收窄） ─────────────

    /** 带行坐标（productType/environment）的样例行：override 的 match 判定吃这三个键。 */
    private static InfrastructureConnectionVO rowWith(String productType, String environment) {
        return row().toBuilder().productType(productType).environment(environment).build();
    }

    /** wire 形状的覆盖条目：{match:{key:value}, fieldAllowlist:[...]}。 */
    private static Map<String, Object> override(String matchKey, String matchValue, String... fields) {
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        match.put(matchKey, matchValue);
        entry.put("match", match);
        entry.put("fieldAllowlist", Arrays.asList(fields));
        return entry;
    }

    private static McpCredentialPolicy policyWithOverrides(Set<String> baseline,
                                                           long now,
                                                           Map<String, Object>... overrides) {
        return new McpCredentialPolicy(McpCredentialScope.FULL, baseline, null,
                Arrays.asList(overrides), now);
    }

    @Test
    void overrideNarrowsOnlyRowsMatchingTheContext() {
        // 命中：MYSQL 行的有效口径 = 基线(null=不限制) ∩ override [url] → 只剩 url
        McpCredentialPolicy policy = policyWithOverrides(null, T0,
                override("productType", "MYSQL", "url"));
        InfrastructureConnectionVO hit = policy.applyTo(rowWith("MYSQL", "qa"));
        assertEquals(Collections.singletonList("url"), hit.getObservedFieldNames(),
                "命中行的 detailFields/observed 按「基线 ∩ override」收窄（细维度诉求的本体）");
        assertEquals(1, hit.getDetailFields().size());
        assertNull(hit.getPrincipalSummary(), "账号族 ∩ [url] 为空 → principalSummary 按族归零（摘要与字段同口径）");
        // 未命中：productType=REDIS 的行不受该条影响（基线 null = 不限制，原样）
        InfrastructureConnectionVO miss = policy.applyTo(rowWith("REDIS", "qa"));
        assertEquals(6, miss.getDetailFields().size(), "未命中行走基线口径，override 不能越界收别人的字段");
        // environment 维度 match：同一把 key 按 environment 分层收窄（例：qa 只露连接串）
        McpCredentialPolicy byEnv = policyWithOverrides(null, T0,
                override("environment", "prod", "url"));
        assertEquals(1, byEnv.applyTo(rowWith("MYSQL", "prod")).getDetailFields().size());
        assertEquals(6, byEnv.applyTo(rowWith("MYSQL", "qa")).getDetailFields().size(),
                "environment 不匹配的行不受影响");
    }

    @Test
    void expiredOverrideIsIgnoredAndBaselineSurvives() {
        // expiresAt 已过 → 条目整条忽略（到期=回到基线，不是把整把 key 打死）
        // T0=2023-11-14：过期串必须早于它（2022），未来串晚于它（2999）
        Map<String, Object> expired = override("productType", "MYSQL", "url");
        expired.put("expiresAt", "2022-01-01T00:00:00Z");
        McpCredentialPolicy policy = policyWithOverrides(null, T0, expired);
        assertEquals(0, policy.getScopeOverrideCount(), "过期条目构造期即丢弃（计数不含它）");
        assertEquals(6, policy.applyTo(rowWith("MYSQL", "qa")).getDetailFields().size(),
                "过期 override 视同没有：命中行也走基线口径");
        // 未过期条目正常生效
        Map<String, Object> live = override("productType", "MYSQL", "url");
        live.put("expiresAt", "2999-01-01T00:00:00Z");
        assertEquals(1, policyWithOverrides(null, T0, live).getScopeOverrideCount());
        assertEquals(1, policyWithOverrides(null, T0, live)
                .applyTo(rowWith("MYSQL", "qa")).getDetailFields().size());
    }

    @Test
    void overrideNeverWidensBaselineAndMultipleHitsIntersect() {
        // 只收不放（设计红线）：基线 [url, username]，override 清单写得更宽（多列 host/rwUser）
        // ——交集仍是基线，host/rwUser 一个都放不出来
        McpCredentialPolicy wider = policyWithOverrides(ALLOWLIST_URL_USERNAME, T0,
                override("productType", "MYSQL", "url", "username", "host", "rwUser"));
        InfrastructureConnectionVO after = wider.applyTo(rowWith("MYSQL", "qa"));
        assertEquals(Arrays.asList("url", "username"), after.getObservedFieldNames(),
                "override 不能比基线宽（交集语义），宽清单只当没写多");
        // 多条命中逐条再交：[url,username] ∩ [url,host] = [url]
        McpCredentialPolicy stacked = policyWithOverrides(ALLOWLIST_URL_USERNAME, T0,
                override("productType", "MYSQL", "url", "host"));
        assertEquals(Collections.singletonList("url"),
                stacked.applyTo(rowWith("MYSQL", "qa")).getObservedFieldNames(),
                "多条命中收窄可叠加（仍只收不放）");
    }

    @Test
    void matchOnlyOverrideChangesNothing() {
        // match-only（无 fieldAllowlist）条目：命中也不改变口径（回显/计数仍能看到它）
        Map<String, Object> matchOnly = new LinkedHashMap<String, Object>();
        matchOnly.put("match", Collections.singletonMap("productType", "MYSQL"));
        McpCredentialPolicy policy = policyWithOverrides(ALLOWLIST_URL_USERNAME, T0, matchOnly);
        assertEquals(1, policy.getScopeOverrideCount(), "match-only 条目保留在计数里（面板如实回显）");
        assertEquals(Arrays.asList("url", "username"),
                policy.applyTo(rowWith("MYSQL", "qa")).getObservedFieldNames(),
                "无清单的条目命中也不收窄（与「match-only 条目无效果」的诚实语义一致）");
        // 异形条目（match 三键全缺 / null 条目）防御性丢弃，绝不放大
        Map<String, Object> malformed = new LinkedHashMap<String, Object>();
        malformed.put("match", new LinkedHashMap<String, Object>());
        malformed.put("fieldAllowlist", Arrays.asList("url"));
        assertEquals(0, policyWithOverrides(null, T0, malformed).getScopeOverrideCount(),
                "三键全缺 = 永真覆盖，运行期防御性丢弃（签发链已 400）");
    }

    @Test
    void fromKeyAssemblesScopeOverridesFromWireShape() {
        McpKeyRecord record = new McpKeyRecord();
        record.setId("override-1");
        record.setCredentialScope("full");
        record.setScopeOverrides(Arrays.asList(
                override("connectionId", "c-1", "url"),
                override("productType", "MYSQL", "url", "host")));
        McpCredentialPolicy policy = McpCredentialPolicy.fromKey(record, T0);
        assertEquals(2, policy.getScopeOverrideCount(), "fromKey 装配 wire 形状的覆盖条目");
        // connectionId 精确命中：c-1 行按 [url] 收窄（基线 null=不限制 → override 即有效口径）
        assertEquals(Collections.singletonList("url"),
                policy.applyTo(rowWith("MYSQL", "qa")).getObservedFieldNames(),
                "row() 的 connectionId 是 c-1：connectionId 命中与 productType 命中两条叠加再交");
        // 存量 key 无 overrides → 计数 0，行为与旧策略零差异
        assertEquals(0, McpCredentialPolicy.fromKey(new McpKeyRecord(), T0).getScopeOverrideCount());
    }
}
