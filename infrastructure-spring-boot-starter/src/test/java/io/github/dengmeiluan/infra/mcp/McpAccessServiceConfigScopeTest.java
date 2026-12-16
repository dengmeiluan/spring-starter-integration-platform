package io.github.dengmeiluan.infra.mcp;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-20 G2：yml 静态 key（bootstrap）的 credentialScope 装配行为锁；
 * 2026-11-22 细粒度三件套（credentialScope + fieldAllowlist + namespaces）随迁补齐。
 *
 * <p>四档口径与字段级白名单此前只随**面板签发**的 store key 走，yml key 一律 full——
 * 宿主用 bootstrap key 接外包/排障工单时没有第二层可收。补的是
 * {@code infrastructure.mcp.keys[].credential-scope / field-allowlist / namespaces}：
 * 装配进 {@link McpPrincipal} 的 {@code McpCredentialPolicy} 随 key 走，MCP 连接面
 * （含裁剪、命名空间判定）自动跟随——与 store key 的 {@code McpCredentialPolicy.fromKey}
 * 同一条装配链，出口零分叉。
 *
 * <p>判例（前三条与 store 侧 {@code McpCredentialScope.ofStored} 同判）：
 * <ol>
 *   <li>合法 wire 名 / 合法字段清单 → 严格命中（trim 容忍、去空去重）；</li>
 *   <li><b>未配置 = full 零变化</b>：存量 yml key 的行为一个字节都不许动；</li>
 *   <li>非法（未知 scope / 未知字段 / 密码类字段 / namespaces 空白项）→ WARN（带 key
 *       名与原值）后**整把回落 meta 档**（2026-11-22 裁决，替代 G2 的「回落 full」：
 *       配错给 full 是静默放大，给 meta 是显式收窄——宿主第一次调用就会发现并来修）。
 *       bootstrap key 不能因配错进不了门（认证仍通过），但凭据面收到最严。
 *       <b>例外（2026-11-22 终审 P2）</b>：namespaces 维度在回落档保留合法子集——回落
 *       只该遮凭据，把「显式收窄」放大成全量可见（凭据遮了但目录/坐标放开）与「显式
 *       收窄」初衷自相矛盾；仅当原配置非空而合法子集为空时才 null 放开 + WARN。</li>
 * </ol>
 *
 * <p>日志捕获用仓内既有 ListAppender 基建（同 {@code McpCallAuditLogTest}），显式设
 * 级别——root 被别的测试抬走时只挂 appender 会捕获到空。
 */
class McpAccessServiceConfigScopeTest {

    private static final String TOKEN = "bootstrap-token-for-scope-test";

    private Logger logger;
    private Level previousLevel;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void attach() {
        logger = (Logger) LoggerFactory.getLogger(McpAccessService.class);
        logs = new ListAppender<ILoggingEvent>();
        logs.start();
        logger.addAppender(logs);
        previousLevel = logger.getLevel();
        logger.setLevel(Level.TRACE);
    }

    @AfterEach
    void detach() {
        logger.setLevel(previousLevel);
        logger.detachAppender(logs);
        logs.stop();
    }

    private static McpProperties propertiesWithKey(String credentialScope) {
        return propertiesWithKey(credentialScope, null, null);
    }

    private static McpProperties propertiesWithKey(String credentialScope,
                                                   List<String> fieldAllowlist,
                                                   List<String> namespaces) {
        McpProperties properties = new McpProperties();
        properties.setEnabled(true);
        McpProperties.Key key = new McpProperties.Key();
        key.setName("bootstrap");
        key.setToken(TOKEN);
        key.setPermissions(Arrays.asList("infra:connection:view"));
        if (credentialScope != null) {
            key.setCredentialScope(credentialScope);
        }
        if (fieldAllowlist != null) {
            key.setFieldAllowlist(fieldAllowlist);
        }
        if (namespaces != null) {
            key.setNamespaces(namespaces);
        }
        properties.setKeys(Arrays.asList(key));
        return properties;
    }

    private static McpPrincipal authenticate(McpProperties properties) {
        return new McpAccessService(properties, new NoOpInfrastructureAuditLogger())
                .authenticate("Bearer " + TOKEN);
    }

    private String firstWarnMessage() {
        for (ILoggingEvent event : logs.list) {
            if (event.getLevel() == Level.WARN) {
                return event.getFormattedMessage();
            }
        }
        return null;
    }

    @Test
    void ymlKeyWithLegalScopeIsAssembledOntoPrincipal() {
        McpPrincipal principal = authenticate(propertiesWithKey("meta"));
        assertEquals(McpPrincipal.SOURCE_CONFIG, principal.getSource());
        assertEquals(McpCredentialScope.META, principal.getCredentialScope(),
                "yml key 配了 meta 档 → 装配进 principal（连接面按它裁剪，与 store key 同构）");
        assertEquals("meta", principal.getCredentialScope().wireName());
    }

    @Test
    void ymlKeyScopeToleratesSurroundingWhitespace() {
        assertEquals(McpCredentialScope.ENDPOINT_ACCOUNT,
                authenticate(propertiesWithKey("  endpoint-account  ")).getCredentialScope(),
                "严格解析 trim 后命中（与 McpCredentialScope.parseStrict 同判）");
    }

    @Test
    void ymlKeyWithoutScopeDefaultsToEndpointSecureByDefault() {
        assertEquals(McpCredentialScope.ENDPOINT,
                authenticate(propertiesWithKey(null)).getCredentialScope(),
                "未配口径的 yml key 默认 endpoint（不默认暴露明文口令）");
        assertNull(firstWarnMessage(), "未配置不打 WARN");
    }

    @Test
    void ymlKeyWithBlankScopeDefaultsToEndpoint() {
        assertEquals(McpCredentialScope.ENDPOINT,
                authenticate(propertiesWithKey("   ")).getCredentialScope(),
                "空白视为未配置，按 endpoint 安全默认处理");
    }

    @Test
    void ymlKeyWithUnknownScopeWarnsAndFallsBackToMeta() {
        // WARN 走日志（带 key 名与原值），行为断言钉回落：bootstrap key 不能因配错进不了门
        assertEquals(McpCredentialScope.META,
                authenticate(propertiesWithKey("read-everything")).getCredentialScope(),
                "2026-11-22 裁决：未知口径回落 meta 最严档（G2 曾回落 full）——配错给 full"
                        + " 是静默放大，给 meta 是显式收窄，宿主第一次调用就会发现来修");
        String warn = firstWarnMessage();
        assertNotNull(warn, "非法必须 WARN 喊话，不许静默回落");
        assertTrue(warn.contains("bootstrap") && warn.contains("read-everything"),
                "WARN 带 key 名与原值（排障锚点）：" + warn);
    }

    // ───────── 2026-11-22 细粒度三件套：装配矩阵 ─────────

    @Test
    void legalThreePiecePolicyIsAssembledWithAllowlistAndNamespaces() {
        McpPrincipal principal = authenticate(propertiesWithKey("endpoint",
                Arrays.asList(" url ", "host", "url"), Arrays.asList("ns-a", "ns-b")));
        assertEquals(McpCredentialScope.ENDPOINT, principal.getCredentialScope());
        assertEquals(new java.util.LinkedHashSet<>(Arrays.asList("url", "host")),
                principal.getCredentialPolicy().getFieldAllowlist(),
                "字段清单 trim + 去空去重后装配（与 McpKeySpec.normalize 同语义）");
        assertEquals(new java.util.LinkedHashSet<>(Arrays.asList("ns-a", "ns-b")),
                principal.getCredentialPolicy().getNamespaces());
        assertNull(firstWarnMessage(), "合法三件套不打 WARN");
    }

    @Test
    void emptyListsMeanUnrestricted() {
        McpPrincipal principal = authenticate(propertiesWithKey("endpoint",
                Collections.<String>emptyList(), Collections.<String>emptyList()));
        assertEquals(McpCredentialScope.ENDPOINT, principal.getCredentialScope());
        assertNull(principal.getCredentialPolicy().getFieldAllowlist(),
                "空清单归一为 null（不限制）——与 policy 构造的 normalize 同判");
        assertNull(principal.getCredentialPolicy().getNamespaces());
    }

    @Test
    void unknownFieldFallsWholePolicyBackToMetaWithWarn() {
        McpPrincipal principal = authenticate(propertiesWithKey("endpoint-account",
                Arrays.asList("url", "urls"), null));
        assertEquals(McpCredentialScope.META, principal.getCredentialScope(),
                "未知字段（拼错的 urls）→ 整把回落 meta");
        assertNull(principal.getCredentialPolicy().getFieldAllowlist(),
                "回落是整把三件套一起落 meta——不保留合法件造混合态（合法的 url 也不留）");
        assertNull(principal.getCredentialPolicy().getNamespaces(),
                "namespaces 原配置为 null = 本就不限制，回落档维持 null（收窄保留只作用于显式配置过的 key）");
        String warn = firstWarnMessage();
        assertNotNull(warn);
        assertTrue(warn.contains("urls") && warn.contains("无法识别"),
                "WARN 带拼错的字段名与合法全集指引：" + warn);
    }

    @Test
    void secretFieldFallsWholePolicyBackToMetaWithWarn() {
        McpPrincipal principal = authenticate(propertiesWithKey("endpoint",
                Arrays.asList("url", "password"), null));
        assertEquals(McpCredentialScope.META, principal.getCredentialScope(),
                "密码类字段进 yml allowlist → 整把回落 meta（REST 签发链同款拒绝判据，"
                        + "yml 侧不拒启动但收最严）");
        String warn = firstWarnMessage();
        assertNotNull(warn);
        assertTrue(warn.contains("password") && warn.contains("密码类字段"),
                "密码红线必须喊话：" + warn);
    }

    @Test
    void blankNamespaceItemFallsWholePolicyBackToMetaWithWarn() {
        McpPrincipal principal = authenticate(propertiesWithKey("endpoint",
                Arrays.asList("url"), Arrays.asList("ns-a", "  ")));
        assertEquals(McpCredentialScope.META, principal.getCredentialScope(),
                "namespaces 含空白项（与 McpKeyService.requireNamespaces 同判据）→ 整把回落 meta");
        assertNull(principal.getCredentialPolicy().getFieldAllowlist(),
                "合法的 fieldAllowlist 也不保留——三件是一条判定链，丢件保留其余件是难推理的混合态");
        assertEquals(new java.util.LinkedHashSet<>(Arrays.asList("ns-a")),
                principal.getCredentialPolicy().getNamespaces(),
                "2026-11-22 终审 P2：回落档 namespaces 保留合法子集——遮凭据不等于放大"
                        + "目录/坐标可见范围（显式收窄的配置在回落档仍然生效）");
        String warn = firstWarnMessage();
        assertNotNull(warn);
        assertTrue(warn.contains("空白项"), "WARN 说明空白项问题：" + warn);
    }

    @Test
    void allBlankNamespacesFallsBackOpenWithWarn() {
        McpPrincipal principal = authenticate(propertiesWithKey("endpoint",
                Arrays.asList("url"), Arrays.asList("  ", "")));
        assertEquals(McpCredentialScope.META, principal.getCredentialScope());
        assertNull(principal.getCredentialPolicy().getNamespaces(),
                "原配置非空但合法子集为空（全部项空白）——无从保留，维度只能放开（null）");
        // 放开的 WARN 在校验段 WARN（含空白项）之后——全量拼接后找
        String joined = logs.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + "\n" + right);
        assertTrue(joined.contains("无从保留"),
                "全部项非法的放开必须 WARN 喊话（这是唯一的放宽形态）：" + joined);
    }

    @Test
    void badScopePoisonsEvenLegalListsAndViceVersa() {
        // 交叉验证「整把回落」：scope 非法 + 清单合法 → 整把 meta；清单非法 + scope 合法 → 整把 meta。
        // 凭据口径（scope/allowlist）整把落 meta，但 namespaces 合法子集在两种形态下都保留。
        McpPrincipal badScope = authenticate(propertiesWithKey("no-such-scope",
                Arrays.asList("url"), Arrays.asList("ns-a")));
        assertEquals(McpCredentialScope.META, badScope.getCredentialScope());
        assertEquals(new java.util.LinkedHashSet<>(Arrays.asList("ns-a")),
                badScope.getCredentialPolicy().getNamespaces(),
                "scope 配错不放开 namespaces——回落只遮凭据");
        McpPrincipal badField = authenticate(propertiesWithKey("endpoint",
                Arrays.asList("no-such-field"), Arrays.asList("ns-a")));
        assertEquals(McpCredentialScope.META, badField.getCredentialScope());
        assertEquals(new java.util.LinkedHashSet<>(Arrays.asList("ns-a")),
                badField.getCredentialPolicy().getNamespaces(),
                "allowlist 配错同样不放开 namespaces");
    }
}
