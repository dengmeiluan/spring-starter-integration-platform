package io.github.dengmeiluan.infra.mcp.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.mcp.McpAccessService;
import io.github.dengmeiluan.infra.mcp.McpJsonRpcHandler;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.McpToolDispatcher;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-20：{@code tools/call} 参数留档（argsDigest）的行为锁。
 *
 * <p>此前留档只有 method/tool，排障答不了「这次到底传了什么参」——keyword 拼错、
 * confirm 漏传、id 写错都是**参数现场**。本测试钉四件事：
 * <ol>
 *   <li><b>递归脱敏</b>：键名命中 password/secret/token/apikey/authorization（不区分
 *       大小写与 {@code - _ . 空格} 分隔符）的值整值打码 {@code ***}，嵌套 Map/List
 *       逐层下钻不豁免；非敏感键原样；脱敏不改调用方入参（参数是 invoker 的执行输入）；</li>
 *   <li><b>截断</b>：总长（含尾标）≤ 512，超长以 {@code …(truncated)} 结尾；</li>
 *   <li><b>落档完整</b>：成功、派发失败、参数层校验失败（拼错 action 的 -32602）
 *       三条出口同一份 digest；confirm 写确认位照记（审计要完整）；</li>
 *   <li><b>存量诚实</b>：非 tools/call 调用与升级前的存量留档 argsDigest 为 null
 *       （null 是「没记」，不是「空参数」）。</li>
 * </ol>
 */
class McpArgsDigestTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String AUTH = "Bearer s3cret";

    // ───────────────────────── ① 脱敏（递归） ─────────────────────────

    @Test
    void masksSensitiveKeysRecursivelyAcrossMapsAndLists() {
        Map<String, Object> nested = new LinkedHashMap<String, Object>();
        nested.put("password", "plain-text-pw");
        nested.put("apiKey", "ak-123");
        Map<String, Object> inner = new LinkedHashMap<String, Object>();
        inner.put("db_password", "nested-pw");
        inner.put("Authorization", "Bearer xyz");
        inner.put("my-token", "tok-1");
        nested.put("connection", inner);
        nested.put("accounts", new ArrayList<Object>(Arrays.asList(
                Collections.singletonMap("secretKey", "s-1"),
                Collections.singletonMap("userName", "app_rw"))));
        nested.put("keyword", "orders");

        String digest = McpCallAuditRecorder.argsDigest(nested, JSON);

        assertFalse(digest.contains("plain-text-pw"), "顶层 password 必须打码");
        assertFalse(digest.contains("nested-pw"), "嵌套 Map 的 db_password 必须打码");
        assertFalse(digest.contains("Bearer xyz"), "Authorization（大小写不敏感）必须打码");
        assertFalse(digest.contains("tok-1"), "分隔符形态 my-token 必须打码");
        assertFalse(digest.contains("ak-123"), "apiKey 必须打码");
        assertFalse(digest.contains("s-1"), "List 内 Map 的 secretKey 必须打码");
        assertTrue(digest.contains("\"keyword\":\"orders\""), "非敏感键原样保留");
        assertTrue(digest.contains("\"userName\":\"app_rw\""), "List 内非敏感键原样保留");
        // 打码形态是整值 ***（不是逐字符），json 可解析回来看结构
        assertTrue(digest.contains("\"password\":\"***\""), "整值打码（实际=" + digest + "）");
        // 入参不被污染：脱敏是副本，参数 Map 是 invoker 的执行输入
        assertEquals("plain-text-pw", nested.get("password"), "脱敏不得改调用方入参");
        assertEquals("nested-pw", inner.get("db_password"), "嵌套层同样不得被改");
    }

    @Test
    void masksCredentialShapedKeysAlignedWithConfigSecretMasker() {
        // 2026-11-21 波9：词表对齐 ConfigSecretMasker.SECRET_KEY——accessKey/privateKey/
        // pwd/passwd 这类键在配置面被打码，argsDigest 若不认识就是明文留档的旁路
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("accessKey", "LTAI5tNoLeak");
        args.put("privateKey", "-----NoLeak-----");
        args.put("pwd", "no-leak-pwd");
        args.put("ro_passwd", "ro-no-leak");
        args.put("credential", "no-leak-cred");
        args.put("access key", "space-separated-no-leak");
        args.put("keyword", "orders");

        String digest = McpCallAuditRecorder.argsDigest(args, JSON);

        assertFalse(digest.contains("LTAI5tNoLeak"), "accessKey 必须打码（基线词表对齐）");
        assertFalse(digest.contains("-----NoLeak-----"), "privateKey 必须打码（基线词表对齐）");
        assertFalse(digest.contains("no-leak-pwd"), "pwd 必须打码（基线词表对齐）");
        assertFalse(digest.contains("ro-no-leak"), "ro_passwd 必须打码——基线 full 档的 ro_ 只读豁免"
                + "是「经授权的显示」语义，审计串没有该动作，同样整码");
        assertFalse(digest.contains("no-leak-cred"), "credential 必须打码（基线词表对齐）");
        assertFalse(digest.contains("space-separated-no-leak"),
                "空格分隔的 access key 形态必须打码（去分隔符归一兜底）");
        assertTrue(digest.contains("\"keyword\":\"orders\""), "非敏感键原样保留");
        assertTrue(digest.contains("\"accessKey\":\"***\""), "键保留、值整码（实际=" + digest + "）");
    }

    // ───────────────────────── ①b 值形态兜底（2026-11-21 波10 R182） ─────────────────────────

    /**
     * 键名判定之外的值形态双保险：live-search keyword / 统一搜索 q / redis-key-probe key
     * 等非敏感键名，值本身呈凭据形态（用户把 {@code passwd=xxx} 当关键词传入）时同样整值
     * 打码——判定复用 {@code InfrastructureSafeText.isCredentialShaped}（与 G1 判例同构）。
     */
    @Test
    void credentialShapedValueUnderNonSensitiveKeyIsMasked() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("keyword", "passwd=TopSecret123");
        args.put("q", "password: Hunter2");
        args.put("key", "token=abcd-efgh");
        args.put("normalKeyword", "orders-db");

        String digest = McpCallAuditRecorder.argsDigest(args, JSON);

        assertFalse(digest.contains("TopSecret123"), "keyword 值呈 passwd= 形态必须整值打码");
        assertFalse(digest.contains("Hunter2"), "q 值呈 password: 形态必须整值打码");
        assertFalse(digest.contains("abcd-efgh"), "key 值呈 token= 形态必须整值打码");
        assertTrue(digest.contains("\"keyword\":\"***\""), "键保留、值整码（实际=" + digest + "）");
        assertTrue(digest.contains("\"normalKeyword\":\"orders-db\""),
                "非凭据形态的值原样保留（不误伤检索词）");
    }

    @Test
    void credentialShapedValueIsMaskedInsideListsToo() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("keywords", new ArrayList<Object>(Arrays.asList(
                "orders", "secret=InnerLeak9", "users")));

        String digest = McpCallAuditRecorder.argsDigest(args, JSON);

        assertFalse(digest.contains("InnerLeak9"), "List 内 String 值的凭据形态同样打码");
        assertTrue(digest.contains("orders"), "正常词不受影响");
        assertTrue(digest.contains("users"), "普通词（无键值形态）不受影响");
    }

    @Test
    void liveSearchKeywordWithCredentialShapedValueLandsMaskedInAuditStore() {
        // 端到端：经 handler 的 tools/call 落档，argsDigest 里的 keyword 已是 ***
        Map<String, Object> response = call(echo(),
                "{\"action\":\"list\",\"keyword\":\"passwd=EndToEndLeak\"}");
        assertNull(response.get("error"), "调用本身成功：" + response);
        String digest = lastAudit().getArgsDigest();
        assertNotNull(digest, "参数留档必须存在");
        assertFalse(digest.contains("EndToEndLeak"),
                "端到端：凭据形态关键词不得明文落审计库（实际=" + digest + "）");
        assertTrue(digest.contains("***"), "落档值为整码（实际=" + digest + "）");
    }

    @Test
    void nullOrEmptyArgumentsRecordAsEmptyJsonObject() {
        assertEquals("{}", McpCallAuditRecorder.argsDigest(null, JSON));
        assertEquals("{}", McpCallAuditRecorder.argsDigest(
                new LinkedHashMap<String, Object>(), JSON), "空参数与没传参数同记 {}");
    }

    // ───────────────────────── ② 截断 ─────────────────────────

    @Test
    void overlongArgumentsAreTruncatedToAtMost512CharsWithTail() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("keyword", repeat('k', 4000));
        args.put("note", repeat('n', 2000));

        String digest = McpCallAuditRecorder.argsDigest(args, JSON);

        assertTrue(digest.length() > 0);
        assertTrue(digest.length() <= McpCallAuditRecorder.ARGS_DIGEST_MAX_LENGTH,
                "总长（含尾标）必须 ≤ 512（实际=" + digest.length() + "）");
        assertTrue(digest.endsWith("…(truncated)"), "截断必须带尾标，读者才不会把残串当完整 JSON");
    }

    @Test
    void exactlyAtLimitIsKeptVerbatimWithoutTail() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("keyword", repeat('k', 490));
        String digest = McpCallAuditRecorder.argsDigest(args, JSON);
        assertTrue(digest.length() <= McpCallAuditRecorder.ARGS_DIGEST_MAX_LENGTH);
        assertFalse(digest.endsWith("…(truncated)"), "未超长不加尾标（加了对读者是新噪声）");
    }

    // ───────────────────────── ③ 落档完整（handler 三条出口） ─────────────────────────

    private final InMemoryMcpCallAuditStore store = new InMemoryMcpCallAuditStore();
    private final McpProperties properties = new McpProperties();

    private McpJsonRpcHandler handler(McpToolDispatcher dispatcher) {
        McpProperties.Key key = new McpProperties.Key();
        key.setName("digest-key");
        key.setToken("s3cret");
        key.setPermissions(Collections.singletonList("infra:resource-locator:view"));
        properties.setKeys(Collections.singletonList(key));
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(store, properties);
        return new McpJsonRpcHandler(new McpToolRegistry(),
                new McpAccessService(properties, new NoOpInfrastructureAuditLogger()),
                dispatcher, JSON, recorder, null, properties, "/mcp");
    }

    private static McpToolDispatcher echo() {
        return new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 Map<String, Object> arguments) {
                return Collections.singletonMap("echo", "ok");
            }
        };
    }

    private Map<String, Object> call(McpToolDispatcher dispatcher, String argumentsJson) {
        return (Map<String, Object>) handler(dispatcher).handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":"
                        + "{\"name\":\"infra_platform_links\",\"arguments\":" + argumentsJson + "}}",
                AUTH);
    }

    private McpCallAudit lastAudit() {
        List<McpCallAudit> rows = store.list(null, 1);
        assertTrue(!rows.isEmpty(), "必须已落档");
        return rows.get(0);
    }

    @Test
    void successfulCallRecordsMaskedArgsDigest() {
        call(echo(), "{\"action\":\"list\",\"keyword\":\"hermes\",\"password\":\"no-leak\"}");
        McpCallAudit audit = lastAudit();
        assertEquals("tools/call", audit.getMethod());
        assertTrue(audit.isOk());
        assertNotNull(audit.getArgsDigest(), "成功调用必须留参数档");
        assertTrue(audit.getArgsDigest().contains("\"action\":\"list\""), "action 全记");
        assertTrue(audit.getArgsDigest().contains("\"keyword\":\"hermes\""), "非敏感参数原样");
        assertFalse(audit.getArgsDigest().contains("no-leak"), "敏感值不得出现在留档");
        assertTrue(audit.getArgsDigest().contains("\"password\":\"***\""));
    }

    @Test
    void confirmFlagIsRecordedForWriteStyleCalls() {
        // confirm 是写动作的确认位：审计要完整——「没确认就尝试写」恰是排障要找的现场
        call(echo(), "{\"action\":\"update\",\"confirm\":true,\"id\":3}");
        assertTrue(lastAudit().getArgsDigest().contains("\"confirm\":true"),
                "confirm 必须照记（实际=" + lastAudit().getArgsDigest() + "）");
    }

    @Test
    void dispatcherFailureRecordsSameArgsDigest() {
        McpToolDispatcher failing = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 Map<String, Object> arguments) {
                throw new io.github.dengmeiluan.infra.mcp.McpException(-32603, "boom");
            }
        };
        call(failing, "{\"action\":\"list\",\"keyword\":\"boom-key\"}");
        McpCallAudit audit = lastAudit();
        assertFalse(audit.isOk(), "失败调用必须留档");
        assertNotNull(audit.getArgsDigest(), "派发失败同样带参数现场");
        assertTrue(audit.getArgsDigest().contains("boom-key"));
    }

    @Test
    void paramLevelRejectionStillCarriesArgsDigest() {
        // 拼错 action 的 -32602：没进到 invoker，但参数现场价值最高（它就是失败原因）
        Map<String, Object> response = call(echo(),
                "{\"action\":\"frobnicate\",\"keyword\":\"typo-here\"}");
        Map<?, ?> result = (Map<?, ?>) response.get("result");
        assertEquals(Boolean.TRUE, result.get("isError"));
        assertTrue(String.valueOf(result.get("content")).contains("ACTION_UNSUPPORTED"));
        McpCallAudit audit = lastAudit();
        assertFalse(audit.isOk());
        assertNotNull(audit.getArgsDigest(), "参数层校验失败也必须带 argsDigest");
        assertTrue(audit.getArgsDigest().contains("typo-here"),
                "拼错的参数值留在档里（实际=" + audit.getArgsDigest() + "）");
    }

    // ───────────────────────── ④ 存量 / 非 tools/call：null 诚实 ─────────────────────────

    @Test
    void nonToolCallsKeepNullArgsDigest() {
        handler(echo()).handle(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"initialize\",\"params\":"
                        + "{\"protocolVersion\":\"2024-11-05\"}}", null);
        McpCallAudit audit = lastAudit();
        assertEquals("initialize", audit.getMethod());
        assertNull(audit.getArgsDigest(), "非 tools/call 调用没有工具参数，argsDigest=null");
    }

    @Test
    void legacyRowsExposeNullArgsDigestInsteadOfFabricating() {
        // 升级前的存量留档（没有 argsDigest setter 调用）读面必须透出 null，不伪造空串
        McpCallAudit legacy = new McpCallAudit();
        legacy.setMethod("tools/call");
        legacy.setTool("infra_connections");
        legacy.setAt(1L);
        legacy.setOk(true);
        legacy.setMs(5L);
        legacy.setBillable(true);
        store.append(legacy);

        Map<String, Object> row = lastAudit().toMap();
        assertTrue(row.containsKey("argsDigest"), "读面必须带 argsDigest 键（REST /keys/calls 同源）");
        assertNull(row.get("argsDigest"), "存量记录诚实透 null（实际=" + row.get("argsDigest") + "）");
    }

    // ───────────────────────── 小工具 ─────────────────────────

    private static String repeat(char c, int count) {
        StringBuilder builder = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            builder.append(c);
        }
        return builder.toString();
    }
}
