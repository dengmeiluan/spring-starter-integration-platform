package io.github.dengmeiluan.infra.mcp.key;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-21 波8：按连接粒度口径覆盖（scopeOverrides）的密钥链行为锁——
 * 用户原话「获取连接的时候，我希望做到更细维度的权限和口径」的完整答案。
 *
 * <p>钉四组性质：
 * <ol>
 *   <li><b>签发收参与归一</b>：match 键 trim、清单去重序稳、合法形状落库并回显计数；</li>
 *   <li><b>拒绝链</b>：match 三键全缺（永真覆盖）/ 空白 match 值 / 未知 match 键
 *       （R168：与 fieldAllowlist 同纪律）/ 密码类字段
 *       （<b>红线：密码任何口径/覆盖不可见</b>）/ 未知字段 / 非法 expiresAt 全部当场 400
 *       ——静默容忍「打错时间戳的临时口径永不过期」比拒绝危险；</li>
 *   <li><b>原地改与清空</b>：null = 不改、空清单 = 清空，审计快照带 overrides 前后计数；</li>
 *   <li><b>试算同源</b>：preview 与签发共用同一组校验，且 override 命中合成样例
 *       （productType=MYSQL）时 connectionAfter 即收窄后口径（所见即所得）。</li>
 * </ol>
 */
class McpKeyScopeOverrideTest {

    private static McpKeyService service() {
        return KeyFixtures.service(new InMemoryMcpKeyStore(), new KeyFixtures.TestClock(1_700_000_000_000L));
    }

    private static McpKeySpec spec(String name) {
        McpKeySpec spec = new McpKeySpec();
        spec.setName(name);
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        return spec;
    }

    /** wire 形状条目：match 单键 + 可选清单/到期。 */
    private static Map<String, Object> override(String matchKey, String matchValue,
                                                String... fields) {
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        match.put(matchKey, matchValue);
        entry.put("match", match);
        if (fields.length > 0) {
            entry.put("fieldAllowlist", Arrays.asList(fields));
        }
        return entry;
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

    // ───────────── 签发收参与归一 ─────────────

    @Test
    void issueStoresNormalizedOverridesAndAuditSnapshotCarriesCount() {
        McpKeySpec spec = spec("row-scoped");
        spec.setCredentialScope("full");
        Map<String, Object> mysqlOnly = override("productType", " MYSQL ", "url", "url");
        Map<String, Object> temporary = override("environment", "prod", "url", "username");
        temporary.put("expiresAt", "2999-01-01T00:00:00Z");
        spec.setScopeOverrides(Arrays.asList(mysqlOnly, temporary));
        McpKeyService.Issued issued = service().issue(KeyFixtures.admin(), spec);

        List<Map<String, Object>> stored = issued.getRecord().getScopeOverrides();
        assertEquals(2, stored.size());
        // match 值 trim（面板脏值不进匹配判定，否则「 MYSQL 」永远命不中）
        assertEquals("MYSQL", ((Map<?, ?>) stored.get(0).get("match")).get("productType"));
        // 条目清单与基线 allowlist 同一归一（trim、去重、序稳——重复的 url 合并）
        List<?> allowlist = (List<?>) stored.get(0).get("fieldAllowlist");
        assertEquals(Arrays.asList("url"), allowlist, "条目清单走 requireFieldAllowlist 同款归一");
        assertEquals("2999-01-01T00:00:00Z", stored.get(1).get("expiresAt"), "ISO 到期串原样落库（运行期判定）");
        // redacted 白名单式回显：面板读计数与明细都在
        List<?> echoed = (List<?>) issued.getRecord().redacted().get("scopeOverrides");
        assertEquals(2, echoed.size(), "redacted 回显覆盖条目（null 归一为空清单，非 null 原样）");
        // 审计快照只记计数不展开（条目带 match 坐标，展开会把快照串胀成账本）
        String snapshot = String.valueOf(lastAuditEntry(issued.getRecord(), "create").get("credentialScope"));
        assertTrue(snapshot.contains("overrides=2"), "create 快照带覆盖计数：" + snapshot);
    }

    @Test
    void issueWithoutOverridesLeavesNullAndRedactsEmpty() {
        McpKeyService.Issued issued = service().issue(KeyFixtures.admin(), spec("legacy"));
        assertNull(issued.getRecord().getScopeOverrides(), "不传 = 不启用（null，非空清单）");
        assertEquals(Arrays.asList(), issued.getRecord().redacted().get("scopeOverrides"),
                "redacted 对 null 回显空清单（不启用在面板上的形态）");
    }

    // ───────────── 拒绝链（400 当场报，不静默降级） ─────────────

    @Test
    void issueRejectsOverrideWithoutAnyMatchKey() {
        // 三键全缺 = 永真覆盖（命中一切行）——静默落库等于给全部连接偷偷收窄
        McpKeySpec spec = spec("always-true");
        spec.setScopeOverrides(Arrays.asList(noMatchOverride("url")));
        McpKeyException ex = assertThrows(McpKeyException.class, () ->
                service().issue(KeyFixtures.admin(), spec));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("match"), "报错指明缺 match：" + ex.getMessage());
    }

    /** 只有 fieldAllowlist、没有 match 的条目（永真覆盖形状）。 */
    private static Map<String, Object> noMatchOverride(String... fields) {
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        entry.put("fieldAllowlist", Arrays.asList(fields));
        return entry;
    }

    @Test
    void issueRejectsBlankMatchValue() {
        McpKeySpec spec = spec("blank-match");
        spec.setScopeOverrides(Arrays.asList(override("productType", "   ", "url")));
        McpKeyException ex = assertThrows(McpKeyException.class, () ->
                service().issue(KeyFixtures.admin(), spec));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("productType"), "空白 match 值 400 而非静默剔除（用户以为圈定了范围）");
    }

    @Test
    void issueRejectsSecretFieldInOverrideAllowlist() {
        // 密码红线：override 的清单与基线 allowlist 走同一条拒绝链——
        // 密码类字段任何口径/覆盖都不可见
        for (String secret : Arrays.asList("password", "secretKey", "ro_passwd")) {
            McpKeySpec spec = spec("sneaky-override-" + secret);
            spec.setScopeOverrides(Arrays.asList(override("productType", "MYSQL", "url", secret)));
            McpKeyException ex = assertThrows(McpKeyException.class, () ->
                    service().issue(KeyFixtures.admin(), spec));
            assertEquals(400, ex.getStatus().value(), secret + " 必须被拒");
            assertTrue(ex.getMessage().contains("密码类字段"),
                    "报错说明是密码类拒绝（红线不动）：" + ex.getMessage());
        }
    }

    @Test
    void issueRejectsUnknownFieldInOverrideAllowlist() {
        McpKeySpec spec = spec("typo-override");
        spec.setScopeOverrides(Arrays.asList(override("productType", "MYSQL", "url", "urls")));
        McpKeyException ex = assertThrows(McpKeyException.class, () ->
                service().issue(KeyFixtures.admin(), spec));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("urls"), "报错回显拼错的键名：" + ex.getMessage());
        assertTrue(ex.getMessage().contains(McpKeyFieldCatalog.describeAllFields()),
                "报错带合法字段全集（与基线 allowlist 同一词汇表）");
    }

    @Test
    void issueRejectsMalformedExpiresAt() {
        // 打错时间戳的「临时口径」会永不过期或立即失效——静默容忍比拒绝危险
        McpKeySpec spec = spec("bad-time");
        Map<String, Object> bad = override("productType", "MYSQL", "url");
        bad.put("expiresAt", "2026-12-01（笔误）");
        spec.setScopeOverrides(Arrays.asList(bad));
        McpKeyException ex = assertThrows(McpKeyException.class, () ->
                service().issue(KeyFixtures.admin(), spec));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("ISO-8601"), "报错给出可解析的格式示例：" + ex.getMessage());
    }

    @Test
    void issueRejectsUnknownMatchKey() {
        // R168：未知 match 键当场 400、不静默忽略——与 fieldAllowlist「未知字段 400」
        // 同一纪律；静默忽略会落一条「以为圈了 tenant、实际圈了个寂寞」的作用域错觉
        McpKeySpec spec = spec("typo-match-key");
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        match.put("tenant", "t-1");
        entry.put("match", match);
        spec.setScopeOverrides(Arrays.asList(entry));
        McpKeyException ex = assertThrows(McpKeyException.class, () ->
                service().issue(KeyFixtures.admin(), spec));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("tenant"), "报错回显未知键名：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("productType")
                        && ex.getMessage().contains("environment")
                        && ex.getMessage().contains("connectionId")
                        && ex.getMessage().contains("tool")
                        && ex.getMessage().contains("action"),
                "报错误写明合法五键全集：" + ex.getMessage());
    }

    @Test
    void issueAcceptsToolActionMatchKeysAndRejectsBlankOnes() {
        // 2026-11-22：match 增 tool/action 调用上下文键——合法非空字符串即可
        // （是否真实存在的工具是调用方语义，校验层不查工具表）
        McpKeySpec spec = spec("tool-scoped");
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        match.put("tool", " infra_connections ");
        match.put("action", "get");
        entry.put("match", match);
        entry.put("fieldAllowlist", Arrays.asList("url"));
        spec.setScopeOverrides(Arrays.asList(entry));
        McpKeyService.Issued issued = service().issue(KeyFixtures.admin(), spec);
        Map<?, ?> storedMatch = (Map<?, ?>) issued.getRecord().getScopeOverrides()
                .get(0).get("match");
        assertEquals("infra_connections", storedMatch.get("tool"), "tool 键 trim 后归一落库");
        assertEquals("get", storedMatch.get("action"));
        // 空白 tool 值 400（与既有三键同纪律：空白按缺省会让「以为圈了工具」落空）
        McpKeySpec blank = spec("blank-tool");
        Map<String, Object> blankEntry = new LinkedHashMap<String, Object>();
        Map<String, Object> blankMatch = new LinkedHashMap<String, Object>();
        blankMatch.put("tool", "  ");
        blankEntry.put("match", blankMatch);
        blank.setScopeOverrides(Arrays.asList(blankEntry));
        McpKeyException ex = assertThrows(McpKeyException.class, () ->
                service().issue(KeyFixtures.admin(), blank));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("tool"), "空白 tool 值 400 并回显键名：" + ex.getMessage());
    }

    // ───────────── 原地改 / 清空 / 审计 ─────────────

    @Test
    void updateNullKeepsAndEmptyListClearsWithAuditCountTransition() {
        McpKeyService keyService = service();
        McpKeySpec spec = spec("mutable-overrides");
        spec.setScopeOverrides(Arrays.asList(
                override("productType", "MYSQL", "url"),
                override("environment", "prod", "url", "host")));
        McpKeyRecord record = keyService.issue(KeyFixtures.admin(), spec).getRecord();

        // null = 不改（改名字不该顺带清掉边界）
        McpKeySpec untouched = new McpKeySpec();
        untouched.setName("mutable-renamed");
        McpKeyRecord renamed = keyService.update(KeyFixtures.admin(), record.getId(), untouched);
        assertEquals(2, renamed.getScopeOverrides().size(), "不传 = 不改");

        // 空清单 = 清空（回到无覆盖基线）
        McpKeySpec clear = new McpKeySpec();
        clear.setName("mutable-renamed");
        clear.setScopeOverrides(new ArrayList<Map<String, Object>>());
        McpKeyRecord cleared = keyService.update(KeyFixtures.admin(), renamed.getId(), clear);
        assertNull(cleared.getScopeOverrides(), "空清单 = 清空（归一 null，不启用）");
        String snapshot = String.valueOf(lastAuditEntry(cleared, "update").get("credentialScope"));
        // 快照串语义：计数 0 不拼 overrides 段（判例同「未设置的字段不拼」），「->full」无段即 0
        assertTrue(snapshot.contains("overrides=2->endpoint"),
                "update 快照带前计数，改后无 overrides 段即清零：" + snapshot);
    }

    // ───────────── 试算同源（preview 与签发共用校验 + 所见即所得） ─────────────

    @Test
    @SuppressWarnings("unchecked")
    void previewAppliesOverrideToSyntheticSampleAndReportsCount() {
        McpKeySpec spec = spec("preview-override");
        spec.setCredentialScope("full");
        // 合成样例的坐标是 productType=MYSQL / environment=qa / connectionId=sample-conn——
        // 这条 override 命中它：before 全字段 → after 只剩 url（基线 null=不限制 → override 即有效口径）
        spec.setScopeOverrides(Arrays.asList(override("productType", "MYSQL", "url")));
        Map<String, Object> preview = service().previewScope(spec).toMap();

        assertEquals(Integer.valueOf(1), preview.get("scopeOverrideCount"), "试算面板回显覆盖计数");
        // connectionBefore/After 是 view(row) 的 Map 形（detailFields 为键值 Map，非数组）
        Map<String, Object> before = (Map<String, Object>) preview.get("connectionBefore");
        Map<String, Object> after = (Map<String, Object>) preview.get("connectionAfter");
        Map<String, Object> beforeDetails = (Map<String, Object>) before.get("detailFields");
        Map<String, Object> afterDetails = (Map<String, Object>) after.get("detailFields");
        assertTrue(beforeDetails.size() > 1, "收窄前是全字段样例");
        assertEquals(Collections.singleton("url"), afterDetails.keySet(),
                "命中样例连接按 override 收窄：只剩命中口径的字段，实际=" + afterDetails.keySet());
        String notes = String.valueOf(preview.get("notes"));
        assertTrue(notes.contains("只收不放"), "notes 钉住交集语义：" + notes);
        assertTrue(notes.contains("MYSQL"), "notes 给出样例坐标（match 命中与否一目了然）");
        // expiresAt 已过的条目在试算里同样忽略（计数不含）
        McpKeySpec expiredSpec = spec("preview-expired");
        Map<String, Object> expired = override("productType", "MYSQL", "url");
        expired.put("expiresAt", "2000-01-01T00:00:00Z");
        expiredSpec.setScopeOverrides(Arrays.asList(expired));
        assertEquals(Integer.valueOf(0), service().previewScope(expiredSpec).toMap()
                .get("scopeOverrideCount"), "过期条目试算即忽略（到期=回基线）");
    }

    @Test
    void previewRejectsTheSameShapesAsIssue() {
        McpKeySpec spec = spec("preview-bad");
        spec.setScopeOverrides(Arrays.asList(noMatchOverride("url")));
        McpKeyException ex = assertThrows(McpKeyException.class, () ->
                service().previewScope(spec));
        assertEquals(400, ex.getStatus().value(), "试算与签发同一套校验（否则试算通过、签发被拒互相打脸）");
    }

    // ───────────── 认证装配（authenticate → policy 持覆盖条目） ─────────────

    @Test
    void authenticateAssemblesPolicyWithOverrides() {
        McpKeyService keyService = service();
        McpKeySpec spec = spec("auth-override");
        spec.setScopeOverrides(Arrays.asList(override("connectionId", "c-42", "url")));
        McpKeyService.Issued issued = keyService.issue(KeyFixtures.admin(), spec);

        McpKeyRecord authenticated = keyService.authenticate(issued.getSecret());
        McpCredentialPolicy policy = McpCredentialPolicy.fromKey(authenticated);
        assertEquals(1, policy.getScopeOverrideCount(), "认证链装配 policy 时覆盖条目在场");
        assertNull(policy.getFieldAllowlist(), "基线 allowlist 未设 = 不限制（override 才是收窄来源）");
    }
}
