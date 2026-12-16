package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link McpCredentialPolicy} 行为锁（2026-11-21 字段级 allowlist + 命名空间作用域；
 * 2026-11-22 档内明细语义 + match 增 tool/action 调用上下文键）。
 *
 * <p>核心钉四件事：
 * <ol>
 *   <li><b>交集语义（只收不放）</b>：可见字段 = 档允许族 ∩ 有效 allowlist——
 *       档允许族是上限（EA=坐标∪账号、endpoint=坐标、meta=空），allowlist/override
 *       交集只能更少，永远不能比所在档更宽；</li>
 *   <li><b>密码运行期双保险</b>：签发链 400 之外，applyTo 出口层按
 *       {@link McpKeyFieldCatalog#isSecretField} 再滤一次——原始明细混入密码键时
 *       任何配置、任何路径都放不出去；</li>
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
        // 受限档 + 无 allowlist：与 scope.applyTo 等价（EA 保留两摘要、明细按档允许族裁）
        InfrastructureConnectionVO ea = policy(McpCredentialScope.ENDPOINT_ACCOUNT, null).applyTo(source);
        assertEquals("jdbc:mysql://mysql.qa.internal:3306/app", ea.getEndpointSummary());
        assertEquals("app_rw", ea.getPrincipalSummary());
        // 档内明细（2026-11-22）：EA 档允许族 = 坐标∪账号，database（其他族）收掉
        assertEquals(Arrays.asList("url", "host", "port", "username", "rwUser"),
                new ArrayList<String>(ea.getDetailFields().keySet()),
                "EA 档无 allowlist：明细 = 原始 ∩ 档允许族（不再整档清空）");
        assertEquals(Arrays.asList("url", "host", "port", "username", "rwUser"),
                ea.getObservedFieldNames(), "字段名与字段值同口径");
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
        // 只收不放的关键断言：EA 档 + 「宽」allowlist（含档外字段 database）——
        // 明细仍被档允许族封顶，database 写进 allowlist 也放不出一个字段
        InfrastructureConnectionVO ea = policy(McpCredentialScope.ENDPOINT_ACCOUNT,
                set("url", "username", "host", "port", "rwUser", "database")).applyTo(row());
        assertEquals(set("url", "host", "port", "username", "rwUser"), ea.getDetailFields().keySet(),
                "可见明细 = 档允许族 ∩ allowlist：档是上限，档外字段（database）无效");
        // observedFieldNames 与 detailFields 同口径（2026-11-22 起非 full 档按族裁剪）
        assertEquals(Arrays.asList("url", "host", "port", "username", "rwUser"),
                ea.getObservedFieldNames(), "字段名与字段值同口径");
        InfrastructureConnectionVO eaNarrow = policy(McpCredentialScope.ENDPOINT_ACCOUNT,
                set("url")).applyTo(row());
        assertEquals(Arrays.asList("url"), eaNarrow.getObservedFieldNames(),
                "窄 allowlist 同样收窄 observed（字段名与字段值同口径）");
        assertEquals(set("url"), eaNarrow.getDetailFields().keySet());
        // 两摘要保留是 EA 档自身的语义（档允许），不是 allowlist 放出来的
        assertEquals("jdbc:mysql://mysql.qa.internal:3306/app", ea.getEndpointSummary());
        assertEquals("app_rw", ea.getPrincipalSummary());
        // meta 档 + 宽 allowlist：摘要照样归零、明细照样为空（档允许族=空集）
        InfrastructureConnectionVO meta = policy(McpCredentialScope.META,
                set("url", "username")).applyTo(row());
        assertTrue(meta.getDetailFields().isEmpty(), "meta 档档允许族=空：勾啥都不可见");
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
        // full + 不限制：全可见（密码类除外——红线恒不可见）
        McpCredentialPolicy unrestricted = policy(McpCredentialScope.FULL, null);
        assertTrue(unrestricted.fieldVisible("url"));
        assertTrue(unrestricted.fieldVisible("username"));
        assertFalse(unrestricted.fieldVisible("password"), "密码类任何档任何清单恒不可见");
        // full + allowlist：按成员判定
        McpCredentialPolicy restricted = policy(McpCredentialScope.FULL, ALLOWLIST_URL_USERNAME);
        assertTrue(restricted.fieldVisible("url"));
        assertFalse(restricted.fieldVisible("host"), "full 档允许但不在 allowlist → 不可见");
        // 档内明细语义（2026-11-22）：非 full 档 = 档允许族 ∩ allowlist（不再恒 false）
        McpCredentialPolicy ea = policy(McpCredentialScope.ENDPOINT_ACCOUNT, ALLOWLIST_URL_USERNAME);
        assertTrue(ea.fieldVisible("url"), "EA 档允许 url 且在 allowlist → 可见");
        assertTrue(ea.fieldVisible("username"), "EA 档允许 username 且在 allowlist → 可见");
        assertFalse(ea.fieldVisible("host"), "EA 档允许但不在 allowlist → 不可见");
        assertFalse(ea.fieldVisible("database"), "database 不在 EA 档允许族 → 任何清单都不可见");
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
        assertEquals(McpCredentialScope.ENDPOINT, policy.getCredentialScope(), "缺省口径 null → endpoint（安全默认）");
        InfrastructureConnectionVO source = row();
        InfrastructureConnectionVO masked = policy.applyTo(source);
        assertEquals(source.getEndpointSummary(), masked.getEndpointSummary(), "endpoint 档保留连接串摘要");
        assertNull(masked.getPrincipalSummary(), "endpoint 档不透账号摘要");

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

    // ───────────── ⑧ 档内明细语义（2026-11-22：可见 = 档允许族 ∩ 有效 allowlist） ─────────────

    @Test
    void inScopeDetailVisibilityMatrixAcrossTiers() {
        // EA 档勾 url+username → 明细可见两者（用户诉求本体：最多查到连接串/账号的明细值）
        InfrastructureConnectionVO both = policy(McpCredentialScope.ENDPOINT_ACCOUNT,
                ALLOWLIST_URL_USERNAME).applyTo(row());
        assertEquals(set("url", "username"), both.getDetailFields().keySet());
        assertEquals("jdbc:mysql://mysql.qa.internal:3306/app", both.getDetailFields().get("url"),
                "明细给的是字段值，不是摘要");
        assertEquals("app_rw", both.getDetailFields().get("username"));
        assertEquals(Arrays.asList("url", "username"), both.getObservedFieldNames());
        // EA 档勾 url 不勾 username → 只见 url；账号族交集空 → principalSummary 归零
        InfrastructureConnectionVO urlOnly = policy(McpCredentialScope.ENDPOINT_ACCOUNT,
                ALLOWLIST_URL_ONLY).applyTo(row());
        assertEquals(set("url"), urlOnly.getDetailFields().keySet(), "只勾 url → 只见 url");
        assertNull(urlOnly.getPrincipalSummary(),
                "账号族 ∩ 有效口径 = ∅ → principalSummary 按族归零（摘要与字段同口径）");
        assertEquals("jdbc:mysql://mysql.qa.internal:3306/app", urlOnly.getEndpointSummary());
        // endpoint 档勾 username → 不可见（账号不在 endpoint 档允许族，只收不放）
        InfrastructureConnectionVO endpoint = policy(McpCredentialScope.ENDPOINT,
                ALLOWLIST_USERNAME_ONLY).applyTo(row());
        assertTrue(endpoint.getDetailFields().isEmpty(),
                "endpoint 档允许族=坐标：勾 username 也放不出（档是上限）");
        assertNull(endpoint.getPrincipalSummary(), "endpoint 档本身不揭示账号摘要");
        assertNull(endpoint.getEndpointSummary(),
                "有效口径=[username] 与坐标族交集为空 → endpointSummary 按族归零（既有行为保持）");
        // meta 档勾啥都不可见（档允许族=空集）
        InfrastructureConnectionVO meta = policy(McpCredentialScope.META,
                ALLOWLIST_URL_USERNAME).applyTo(row());
        assertTrue(meta.getDetailFields().isEmpty(), "meta 档勾啥都不可见");
        assertNull(meta.getEndpointSummary());
        assertNull(meta.getPrincipalSummary());
    }

    /** 明细混入密码键的原始行（parser safeFields 理论不含——双保险防直改库/parser 变更混入）。 */
    private static InfrastructureConnectionVO rowWithSecrets() {
        Map<String, String> details = new LinkedHashMap<String, String>();
        details.put("url", "jdbc:mysql://mysql.qa.internal:3306/app");
        details.put("username", "app_rw");
        details.put("password", "should-never-leak");
        details.put("secretKey", "also-never");
        return InfrastructureConnectionVO.builder()
                .connectionId("c-secret")
                .displayName("orders-db")
                .endpointSummary("jdbc:mysql://mysql.qa.internal:3306/app")
                .principalSummary("app_rw")
                .observedFieldNames(Arrays.asList("url", "username", "password", "secretKey"))
                .detailFields(details)
                .allowedRevealFields(Arrays.asList("password"))
                .allowedCopyFormats(Arrays.asList("jdbc-url"))
                .healthState("HEALTHY")
                .build();
    }

    @Test
    void secretFieldsNeverSurviveApplyToRegardlessOfConfiguration() {
        // 密码运行期双保险（2026-11-22）：签发链 400 之外，出口层按 pattern 再滤一次——
        // 三条路径全覆盖：full+无收窄（快路径）、full+收窄（交集循环）、EA 档（族过滤）
        InfrastructureConnectionVO fast = policy(McpCredentialScope.FULL, null).applyTo(rowWithSecrets());
        assertEquals(set("url", "username"), fast.getDetailFields().keySet(),
                "full+不限制：快路径仍滤掉密码键（干净行才零复制）");
        assertFalse(fast.getObservedFieldNames().contains("password"));
        assertFalse(fast.getObservedFieldNames().contains("secretKey"));
        // 清单里塞密码（绕过签发链直接构造 policy 的形态）也放不出
        InfrastructureConnectionVO sneaky = policy(McpCredentialScope.FULL,
                set("url", "username", "password", "secretKey")).applyTo(rowWithSecrets());
        assertEquals(set("url", "username"), sneaky.getDetailFields().keySet(),
                "allowlist 含密码键（直改库形态）：交集循环里按 pattern 滤掉");
        assertFalse(sneaky.getObservedFieldNames().contains("secretKey"));
        // 档族过滤本身结构性排除（密码键不在任何族白名单里）
        InfrastructureConnectionVO ea = policy(McpCredentialScope.ENDPOINT_ACCOUNT, null)
                .applyTo(rowWithSecrets());
        assertEquals(set("url", "username"), ea.getDetailFields().keySet());
        // 干净行零开销语义保持：无密码键时原样返回同一实例
        InfrastructureConnectionVO clean = row();
        assertSame(clean, policy(McpCredentialScope.FULL, null).applyTo(clean));
    }

    @Test
    void overrideCannotWidenBeyondTierFamily() {
        // 只收不放（档是上限）：EA 档 + 基线不限制 + override 清单含档外字段 database
        // ——override 命中后的有效口径仍在档允许族之内，database 放不出
        McpCredentialPolicy policy = new McpCredentialPolicy(McpCredentialScope.ENDPOINT_ACCOUNT,
                null, null, Arrays.asList(override("productType", "MYSQL",
                        "url", "username", "database")), T0);
        InfrastructureConnectionVO after = policy.applyTo(rowWith("MYSQL", "qa"));
        assertEquals(set("url", "username"), after.getDetailFields().keySet(),
                "override 清单含档外字段：档允许族封顶，database 放不出（只收不放）");
        assertEquals(Arrays.asList("url", "username"), after.getObservedFieldNames());
    }

    // ───────────── ⑨ tool/action 调用上下文键（2026-11-22：match 五键） ─────────────

    /** wire 形状：match 含 tool/action 的覆盖条目。 */
    private static Map<String, Object> contextOverride(Map<String, Object> match, String... fields) {
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        entry.put("match", match);
        if (fields.length > 0) {
            entry.put("fieldAllowlist", Arrays.asList(fields));
        }
        return entry;
    }

    private static Map<String, Object> matchOf(Object... keyValues) {
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        for (int i = 0; i < keyValues.length; i += 2) {
            match.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return match;
    }

    @Test
    void toolActionOverrideHitsOnlyInMatchingContext() {
        // match:{tool, action}：只在等值调用上下文命中——「仅连接 get 收窄」的细维度
        McpCredentialPolicy policy = policyWithOverrides(null, T0,
                contextOverride(matchOf("tool", "infra_connections", "action", "get"), "url"));
        // 命中：tool/action 全等值 → 该次出参按 override 收窄
        assertEquals(Collections.singletonList("url"),
                policy.applyTo(rowWith("MYSQL", "qa"), "infra_connections", "get")
                        .getObservedFieldNames(),
                "tool/action 全等值 → 收窄到 url");
        // 不命中：动作不同 / 工具不同 / 大小写不同（大小写敏感，与既有三键同判例）
        assertEquals(6, policy.applyTo(rowWith("MYSQL", "qa"), "infra_connections", "list")
                .getDetailFields().size(), "action 不等值 → 基线口径");
        assertEquals(6, policy.applyTo(rowWith("MYSQL", "qa"), "infra_config", "get")
                .getDetailFields().size(), "tool 不等值 → 基线口径");
        assertEquals(6, policy.applyTo(rowWith("MYSQL", "qa"), "Infra_Connections", "get")
                .getDetailFields().size(), "tool 匹配大小写敏感");
        // 旧出口（单参 applyTo = null 上下文）：带 tool/action 键的条目不命中，行为兼容
        assertEquals(6, policy.applyTo(rowWith("MYSQL", "qa")).getDetailFields().size(),
                "单参 applyTo 传 null 上下文：带 tool 键的 override 不命中（既有调用点零变化）");
        assertEquals(6, policy.applyTo(rowWith("MYSQL", "qa"), null, null).getDetailFields().size());
    }

    @Test
    void toolOnlyOverrideIgnoresActionDimension() {
        // 只带 tool（缺省 action 键不参与判定）：同工具任意动作都命中
        McpCredentialPolicy byTool = policyWithOverrides(null, T0,
                contextOverride(matchOf("tool", "infra_connections"), "url"));
        assertEquals(Collections.singletonList("url"),
                byTool.applyTo(rowWith("MYSQL", "qa"), "infra_connections", "anything")
                        .getObservedFieldNames(), "缺省键（action）不参与判定");
        assertEquals(6, byTool.applyTo(rowWith("MYSQL", "qa"), "infra_config", "anything")
                .getDetailFields().size(), "tool 不等值 → 不命中");
        // 行上下文键与调用上下文键可叠加：productType + action 全等值才命中
        McpCredentialPolicy mixed = policyWithOverrides(null, T0,
                contextOverride(matchOf("productType", "MYSQL", "action", "get"), "url"));
        assertEquals(Collections.singletonList("url"),
                mixed.applyTo(rowWith("MYSQL", "qa"), "infra_connections", "get")
                        .getObservedFieldNames(), "行键+调用键全部等值才命中");
        assertEquals(6, mixed.applyTo(rowWith("REDIS", "qa"), "infra_connections", "get")
                .getDetailFields().size(), "行键（productType）不等值 → 不命中");
        assertEquals(6, mixed.applyTo(rowWith("MYSQL", "qa"), "infra_connections", "list")
                .getDetailFields().size(), "调用键（action）不等值 → 不命中");
    }

    // ───────────── ⑩ 试算同源（scope-preview 复用 applyTo/fieldVisible，自动跟进） ─────────────

    @Test
    void scopePreviewReflectsInScopeDetailSemantics() {
        // 试算走 policy.applyTo/fieldVisible（同一份裁剪代码）：EA 档无 allowlist
        // → connectionAfter 的明细 = 坐标∪账号族（20/23 键），其他族收掉
        Map<String, Object> preview = McpKeyScopePreview.simulate(
                McpCredentialScope.ENDPOINT_ACCOUNT, null, null, null).toMap();
        Map<?, ?> after = (Map<?, ?>) preview.get("connectionAfter");
        Map<?, ?> details = (Map<?, ?>) after.get("detailFields");
        assertEquals(21, details.size(), "EA 档：24 键合成样例按坐标∪账号族（含 endpoint 真实键）裁剪 → 21 键");
        assertTrue(details.containsKey("url"));
        assertTrue(details.containsKey("username"));
        assertFalse(details.containsKey("database"), "其他族（database）档外不可见");
        assertFalse(details.containsKey("credentialMode"));
        assertFalse(details.containsKey("integrationType"));
        assertEquals("sample-username", details.get("username"), "明细给字段值（合成样例词汇）");
        // fieldVerdicts 同源反映新语义：EA 档无 allowlist → 坐标∪账号族全可见、其他族不可见
        for (Object item : (List<?>) preview.get("fieldVerdicts")) {
            Map<?, ?> verdict = (Map<?, ?>) item;
            String field = String.valueOf(verdict.get("field"));
            boolean expected = McpKeyFieldCatalog.ENDPOINT_FIELDS.contains(field)
                    || McpKeyFieldCatalog.PRINCIPAL_FIELDS.contains(field);
            assertEquals(expected, ((Boolean) verdict.get("visible")).booleanValue(),
                    "EA 档无 allowlist 的逐字段裁决：" + field);
        }
        // EA 档勾 url：试算 after 只剩 url（档允许族 ∩ allowlist）
        Map<String, Object> narrowed = McpKeyScopePreview.simulate(
                McpCredentialScope.ENDPOINT_ACCOUNT, Arrays.asList("url"), null, null).toMap();
        Map<?, ?> narrowedDetails = (Map<?, ?>) ((Map<?, ?>) narrowed.get("connectionAfter"))
                .get("detailFields");
        assertEquals(Collections.singleton("url"), narrowedDetails.keySet(),
                "试算反映「档允许族 ∩ allowlist」（所见即所得）");
        // notes 钉住档内明细语义
        assertTrue(String.valueOf(preview.get("notes")).contains("档内明细"),
                "notes 说明档内明细新语义");
    }
}
