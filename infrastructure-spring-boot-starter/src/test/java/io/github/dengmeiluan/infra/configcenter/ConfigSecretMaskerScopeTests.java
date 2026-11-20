package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 配置面脱敏的档位感知契约（2026-11-21 P0：配置面口径旁路封堵）。
 *
 * <p>背景：连接面按 {@link McpCredentialScope} 四档裁剪凭据坐标，但配置原文脱敏原本是
 * 一套与 scope 无关的固定正则——受限档（如 meta）的 key 只要带 {@code infra:config:view}
 * 就能从 {@code *_conn.properties} 读到连接串+账号原文，旁路了连接面裁剪。本组测试用
 * 「三份配置 × 四档」坐标化断言每档**打码/保留的键集合**：漏一个键=旁路，多打一个键=
 * 排障瞎眼，两头都要钉死（集合相等而不是 contains——contains 会放过「悄悄多打了一个」）。
 */
class ConfigSecretMaskerScopeTests {

    /** 行级 `key = value` / `key: value` / `"key": "value"`（与被测实现同形的取键器）。 */
    private static final Pattern KEY_LINE = Pattern.compile(
            "^(\\s*)(\"?)([A-Za-z0-9_.\\-]+)\\2(\\s*[:=]\\s*)(.*?)(\\s*,?\\s*)$");

    /** 单行多组 `"key": "value"` 的 JSON（与被测实现同形的逐对取键器）。 */
    private static final Pattern JSON_PAIR = Pattern.compile(
            "(\"([A-Za-z0-9_.\\-]+)\"\\s*:\\s*\")([^\"]*)(\")");

    /** 连接配置（properties 形态）：jdbc 坐标 + 账号 + 口令。 */
    private static final String PROPERTIES_BODY =
            "jdbc.url=jdbc:mysql://mysql.qa.internal:3306/app?useSSL=false\n"
                    + "jdbc.username=app_rw\n"
                    + "jdbc.password=plain-secret\n";

    /** 连接配置（yaml 形态）：host/port + AK/SK（值内嵌凭据的 url 场景另测）。 */
    private static final String YAML_BODY =
            "redis:\n"
                    + "  host: redis.qa.internal\n"
                    + "  port: 6379\n"
                    + "  accessKey: LTAI5tqa\n"
                    + "  secretKey: plain-sk\n";

    /** 非连接配置：四档都不得打码——档位裁的是连接坐标，不是整份内容。 */
    private static final String NON_CONN_BODY =
            "app.name=order-service\n"
                    + "app.timeout=3000\n"
                    + "logging.level.root=INFO\n";

    private static Set<String> set(String... keys) {
        return new LinkedHashSet<String>(Arrays.asList(keys));
    }

    /** 打码键集合（值恰为 MASK；无值的结构键如 `redis:` 不计入任何一侧）。 */
    private static Set<String> maskedKeys(String body) {
        return keysWithValueMasked(body, true);
    }

    /** 保留键集合（有值且未被 MASK 替换）。 */
    private static Set<String> keptKeys(String body) {
        return keysWithValueMasked(body, false);
    }

    private static Set<String> keysWithValueMasked(String body, boolean masked) {
        Set<String> out = new LinkedHashSet<String>();
        for (String line : body.split("\n", -1)) {
            Matcher lineMatch = KEY_LINE.matcher(line);
            if (lineMatch.matches()) {
                collectKey(out, lineMatch.group(3), lineMatch.group(5), masked);
                continue;
            }
            // 单行多组 `"key": "value"` 的 JSON：逐对解析（行级 KEY_LINE 盖不住它）
            Matcher pair = JSON_PAIR.matcher(line);
            while (pair.find()) {
                collectKey(out, pair.group(2), pair.group(3), masked);
            }
        }
        return out;
    }

    private static void collectKey(Set<String> out, String key, String rawValue, boolean masked) {
        String value = rawValue;
        if (value.endsWith(",")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
        }
        if (value.isEmpty()) {
            return;
        }
        if (ConfigSecretMasker.MASK.equals(value) == masked) {
            out.add(key);
        }
    }

    // ───────────────────────── 三份配置 × 四档：坐标化断言 ─────────────────────────

    @Test
    void propertiesBodyAcrossAllScopes() {
        // full 与 endpoint-account 同集：后者在连接面能看到 endpoint+principal，
        // 配置面相应保留 url/username（秘钥类照打——password 本就在 full 词汇表里）
        for (McpCredentialScope scope : Arrays.asList(McpCredentialScope.FULL,
                McpCredentialScope.ENDPOINT_ACCOUNT)) {
            String masked = ConfigSecretMasker.mask(PROPERTIES_BODY, scope);
            assertEquals(set("jdbc.password"), maskedKeys(masked), scope + " 档打码键集合");
            assertEquals(set("jdbc.url", "jdbc.username"), keptKeys(masked), scope + " 档保留键集合");
        }
        // endpoint：账号遮蔽（连接面 principalSummary=null），只留连接坐标
        String endpoint = ConfigSecretMasker.mask(PROPERTIES_BODY, McpCredentialScope.ENDPOINT);
        assertEquals(set("jdbc.username", "jdbc.password"), maskedKeys(endpoint), "endpoint 档打码键集合");
        assertEquals(set("jdbc.url"), keptKeys(endpoint), "endpoint 档保留键集合");
        // meta：连接信息全遮蔽（连接面 endpointSummary 也=null）
        String meta = ConfigSecretMasker.mask(PROPERTIES_BODY, McpCredentialScope.META);
        assertEquals(set("jdbc.url", "jdbc.username", "jdbc.password"), maskedKeys(meta), "meta 档打码键集合");
        assertEquals(set(), keptKeys(meta), "meta 档不得残留任何连接坐标");
    }

    @Test
    void yamlBodyAcrossAllScopes() {
        for (McpCredentialScope scope : Arrays.asList(McpCredentialScope.FULL,
                McpCredentialScope.ENDPOINT_ACCOUNT)) {
            String masked = ConfigSecretMasker.mask(YAML_BODY, scope);
            assertEquals(set("accessKey", "secretKey"), maskedKeys(masked), scope + " 档打码键集合");
            assertEquals(set("host", "port"), keptKeys(masked), scope + " 档保留键集合");
        }
        // endpoint：无账号类键，行为与 endpoint-account 同集（host/port 保留）
        String endpoint = ConfigSecretMasker.mask(YAML_BODY, McpCredentialScope.ENDPOINT);
        assertEquals(set("accessKey", "secretKey"), maskedKeys(endpoint), "endpoint 档打码键集合");
        assertEquals(set("host", "port"), keptKeys(endpoint), "endpoint 档保留键集合");
        String meta = ConfigSecretMasker.mask(YAML_BODY, McpCredentialScope.META);
        assertEquals(set("host", "port", "accessKey", "secretKey"), maskedKeys(meta), "meta 档打码键集合");
        assertEquals(set(), keptKeys(meta));
    }

    @Test
    void nonConnectionBodyUntouchedAcrossAllScopes() {
        for (McpCredentialScope scope : McpCredentialScope.values()) {
            assertEquals(NON_CONN_BODY, ConfigSecretMasker.mask(NON_CONN_BODY, scope),
                    scope + " 档不得误伤非连接配置——档位裁的是连接坐标，不是全部内容");
        }
    }

    // ───────────────────────── 值内嵌凭据的 URL：保留档的兜底 ─────────────────────────

    @Test
    void urlWithEmbeddedCredentialIsMaskedWhenEndpointKept() {
        // endpoint-account/endpoint 保留 url 键，但值内嵌凭据段（user:pass@ 与 ?password=）
        // 必须整值打码——保留的本意是「连接坐标可见」，不是「凭据借 url 之身透出」
        String body = "jdbc.url=jdbc:mysql://app:secret@mysql.qa.internal:3306/app\n"
                + "url=mysql://h?user=u&password=inline-secret&db=app\n";
        for (McpCredentialScope scope : Arrays.asList(McpCredentialScope.ENDPOINT_ACCOUNT,
                McpCredentialScope.ENDPOINT)) {
            String masked = ConfigSecretMasker.mask(body, scope);
            assertEquals(set("jdbc.url", "url"), maskedKeys(masked), scope + " 档：内嵌凭据的 url 整值打码");
            assertFalse(masked.contains("secret@mysql"), scope + " 档不得透出 user:pass@ 凭据段");
            assertFalse(masked.contains("inline-secret"), scope + " 档不得透出 ?password= 查询参数");
        }
        // meta：url 键本身就打（ENDPOINT_KEY），无需值检测
        String meta = ConfigSecretMasker.mask(body, McpCredentialScope.META);
        assertEquals(set("jdbc.url", "url"), maskedKeys(meta));
        // full：现行为不变（只按键名打码，不做值检测——2026-11-17 起的既定取舍，REST 面共用）
        assertEquals(body, ConfigSecretMasker.mask(body), "full 档零变化：值检测只属于受限档");
    }

    @Test
    void plainUrlWithoutCredentialSegmentStaysVisible() {
        // 无凭据段的纯连接串在 endpoint-account/endpoint 必须保留——排障要知道「连哪儿」；
        // 多打这份就等于把 endpoint 档降级成 meta 档
        String body = "jdbc.url=jdbc:mysql://mysql.qa.internal:3306/app?useSSL=false\n";
        for (McpCredentialScope scope : Arrays.asList(McpCredentialScope.ENDPOINT_ACCOUNT,
                McpCredentialScope.ENDPOINT)) {
            assertEquals(body, ConfigSecretMasker.mask(body, scope),
                    scope + " 档保留无凭据段的纯连接串");
        }
    }

    @Test
    void urlWithEmptyUsernameCredentialIsMasked() {
        // 2026-11-21 P2：Redis 常见空用户名带密码形态 redis://:password@host——用户名段
        // 为空但密码照样透出，与 user:pass@ 同罪，保留 url 键的档位必须整值打码
        String body = "redis.url=redis://:secret123@host:6379\n";
        for (McpCredentialScope scope : Arrays.asList(McpCredentialScope.ENDPOINT_ACCOUNT,
                McpCredentialScope.ENDPOINT)) {
            String masked = ConfigSecretMasker.mask(body, scope);
            assertEquals(set("redis.url"), maskedKeys(masked), scope + " 档：空用户名凭据 URL 整值打码");
            assertFalse(masked.contains("secret123"), scope + " 档不得透出空用户名形态的密码");
        }
        // meta：url 键本身已按 ENDPOINT_KEY 打码，无需值检测
        assertEquals(set("redis.url"), maskedKeys(ConfigSecretMasker.mask(body, McpCredentialScope.META)));
        // full：现行为不变（只按键名打码，不做值检测）
        assertEquals(body, ConfigSecretMasker.mask(body), "full 档零变化：值检测只属于受限档");
        // 空用户名+空密码（scheme://@host，无凭据段）与普通 redis://host:6379 不算凭据，
        // 保留档不得误伤——多打这份就把 endpoint 档降级成 meta 档
        String noCredential = "bare.url=scheme://@host\n"
                + "plain.url=redis://host:6379\n";
        for (McpCredentialScope scope : Arrays.asList(McpCredentialScope.ENDPOINT_ACCOUNT,
                McpCredentialScope.ENDPOINT)) {
            assertEquals(noCredential, ConfigSecretMasker.mask(noCredential, scope),
                    scope + " 档保留无凭据段形态（含空 @ 与普通 host:port）");
        }
    }

    // ───────────────────────── ro_ 豁免、JSON、幂等 ─────────────────────────

    @Test
    void readOnlyExemptionOnlyHoldsAtFullScope() {
        String body = "ro_passwd=ro-only\n";
        assertTrue(ConfigSecretMasker.mask(body).contains("ro_passwd=ro-only"),
                "full 档维持 ro_ 豁免（连接中心 READ_ONLY_PREFIX 通道放行，两处同口径）");
        // 受限档连接面连 allowedRevealFields 都清空了（applyTo），只读口令同样不可揭示——
        // 配置面若继续豁免 ro_ 就是那道封堵的旁路
        for (McpCredentialScope scope : Arrays.asList(McpCredentialScope.ENDPOINT_ACCOUNT,
                McpCredentialScope.ENDPOINT, McpCredentialScope.META)) {
            assertTrue(ConfigSecretMasker.mask(body, scope).contains("ro_passwd=" + ConfigSecretMasker.MASK),
                    scope + " 档：受限口径下 ro_ 豁免必须失效");
        }
    }

    @Test
    void jsonPairsRespectScope() {
        String json = "{\"host\": \"h.db\", \"username\": \"app\", \"password\": \"p\", \"accessKey\": \"ak\"}";
        // full / endpoint-account：秘钥类打，host/username 保留
        for (McpCredentialScope scope : Arrays.asList(McpCredentialScope.FULL,
                McpCredentialScope.ENDPOINT_ACCOUNT)) {
            String masked = ConfigSecretMasker.mask(json, scope);
            assertEquals(set("password", "accessKey"), maskedKeys(masked), scope + " 档打码键集合");
            assertEquals(set("host", "username"), keptKeys(masked), scope + " 档保留键集合");
        }
        String endpoint = ConfigSecretMasker.mask(json, McpCredentialScope.ENDPOINT);
        assertEquals(set("username", "password", "accessKey"), maskedKeys(endpoint), "endpoint 档加打账号键");
        assertEquals(set("host"), keptKeys(endpoint));
        String meta = ConfigSecretMasker.mask(json, McpCredentialScope.META);
        assertEquals(set("host", "username", "password", "accessKey"), maskedKeys(meta), "meta 档全遮蔽");
        assertEquals(set(), keptKeys(meta));
    }

    @Test
    void scopedMaskingIsIdempotent() {
        String body = PROPERTIES_BODY + YAML_BODY + "ro_passwd=ro-only\n";
        for (McpCredentialScope scope : McpCredentialScope.values()) {
            String once = ConfigSecretMasker.mask(body, scope);
            assertEquals(once, ConfigSecretMasker.mask(once, scope),
                    scope + " 档：已打码内容再过同档不得二次变化（生产内容叠加受限档的场景）");
        }
    }

    @Test
    void nullScopeFallsBackToFull() {
        // 与 McpCredentialScope.ofStored 的存量回落同口径：null 不炸、按 full 解释
        assertEquals(ConfigSecretMasker.mask(PROPERTIES_BODY),
                ConfigSecretMasker.mask(PROPERTIES_BODY, null));
    }

    @Test
    void isMaskedKeyCoversConnectionVocabulary() {
        // 账号类键：endpoint 档起打（endpoint-account 保留——连接面该档 principalSummary 仍在）
        for (String key : new String[]{"username", "user", "jdbc.username", "principal",
                "db.principal", "account", "app_account"}) {
            assertFalse(ConfigSecretMasker.isMaskedKey(key, McpCredentialScope.ENDPOINT_ACCOUNT),
                    key + " 在 endpoint-account 档应保留");
            assertTrue(ConfigSecretMasker.isMaskedKey(key, McpCredentialScope.ENDPOINT),
                    key + " 在 endpoint 档必须打码");
        }
        // 连接坐标键：meta 档起打（endpoint 档保留——该档还看得到 endpointSummary）
        for (String key : new String[]{"url", "jdbc.url", "host", "port", "redis.host",
                "server.port", "endpoint", "address"}) {
            assertFalse(ConfigSecretMasker.isMaskedKey(key, McpCredentialScope.ENDPOINT),
                    key + " 在 endpoint 档应保留");
            assertTrue(ConfigSecretMasker.isMaskedKey(key, McpCredentialScope.META),
                    key + " 在 meta 档必须打码");
        }
        // 秘钥类恒打（与档位无关），full 的 ro_ 豁免在受限档失效
        for (McpCredentialScope scope : McpCredentialScope.values()) {
            assertTrue(ConfigSecretMasker.isMaskedKey("password", scope));
        }
        assertFalse(ConfigSecretMasker.isMaskedKey("ro_passwd", McpCredentialScope.FULL));
        assertTrue(ConfigSecretMasker.isMaskedKey("ro_passwd", McpCredentialScope.META));
    }
}
