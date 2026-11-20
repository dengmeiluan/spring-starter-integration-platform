package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 2026-11-20 G2：yml 静态 key（bootstrap）的 credentialScope 装配行为锁。
 *
 * <p>四档口径此前只随**面板签发**的 store key 走，yml key 一律 full——宿主用 bootstrap key
 * 接外包/排障工单时没有第二层可收。补的是 {@code infrastructure.mcp.keys[].credential-scope}：
 * 装配进 {@link McpPrincipal} 的口径随 key 走，MCP 连接面（含裁剪）自动跟随。
 *
 * <p>三条判例（与 store 侧 {@code McpCredentialScope.ofStored} 同判）：
 * <ol>
 *   <li>合法 wire 名 → 严格命中（trim 容忍）；</li>
 *   <li><b>未配置 = full 零变化</b>：存量 yml key 的行为一个字节都不许动；</li>
 *   <li>非空但未知 → WARN（带 key 名与原值）后回落 full：bootstrap key 的职责是
 *       「总有一把能进门的钥匙」，配错口径不能变成进门失败，但必须喊出来。</li>
 * </ol>
 */
class McpAccessServiceConfigScopeTest {

    private static final String TOKEN = "bootstrap-token-for-scope-test";

    private static McpProperties propertiesWithKey(String credentialScope) {
        McpProperties properties = new McpProperties();
        properties.setEnabled(true);
        McpProperties.Key key = new McpProperties.Key();
        key.setName("bootstrap");
        key.setToken(TOKEN);
        key.setPermissions(Arrays.asList("infra:connection:view"));
        if (credentialScope != null) {
            key.setCredentialScope(credentialScope);
        }
        properties.setKeys(Arrays.asList(key));
        return properties;
    }

    private static McpPrincipal authenticate(McpProperties properties) {
        return new McpAccessService(properties, new NoOpInfrastructureAuditLogger())
                .authenticate("Bearer " + TOKEN);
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
    void ymlKeyWithoutScopeStaysFullZeroChange() {
        assertEquals(McpCredentialScope.FULL,
                authenticate(propertiesWithKey(null)).getCredentialScope(),
                "存量 yml key（未配口径）= full：升级不破门");
    }

    @Test
    void ymlKeyWithBlankScopeStaysFull() {
        assertEquals(McpCredentialScope.FULL,
                authenticate(propertiesWithKey("   ")).getCredentialScope(),
                "空白视为未配置（与 ofStored 同判），不是报错");
    }

    @Test
    void ymlKeyWithUnknownScopeWarnsAndFallsBackToFull() {
        // WARN 走日志（带 key 名与原值），行为断言只钉回落：bootstrap key 不能因配错进不了门
        assertEquals(McpCredentialScope.FULL,
                authenticate(propertiesWithKey("read-everything")).getCredentialScope(),
                "未知口径回落 full——拒绝进门等于「配错一把锁把自己锁外面」");
    }
}
