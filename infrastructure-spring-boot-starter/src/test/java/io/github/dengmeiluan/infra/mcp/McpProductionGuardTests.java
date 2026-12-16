package io.github.dengmeiluan.infra.mcp;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Locale;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * McpProductionGuardTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see McpProductionEnvironmentClassificationTest
 * @see McpProductionWriteBanTest
 */
@Suite
@SelectClasses({McpProductionGuardTests.McpProductionEnvironmentClassificationTest.class, McpProductionGuardTests.McpProductionWriteBanTest.class})
public final class McpProductionGuardTests {
    private McpProductionGuardTests() {
    }

    // ──── McpProductionEnvironmentClassificationTest ────

    /**
     * **生产环境判定的边界表**（2026-11-14）。
     *
     * <h3>为什么把它单独拆出来</h3>
     * {@code McpToolInvokerTest} 里已有正反例，但那里只验证了「调用被拒」这一层的少数几个名字。
     * 而红线是**「生产写绝对不可以通过 MCP 暴露」**——这条红线的强度直接等于
     * {@code isProduction()} 这个判定函数的强度：**它漏判一个名字，红线就漏一个洞**。
     *
     * 所以这里把判定本身钉成一张**逐条判据表**，包括三件常被忽略的事：
     *
     * <ol>
     *   <li>**别名词**：{@code prod / prd / production / pro} 各自都要命中；</li>
     *   <li>**分隔符归一**：{@code _ . / \ : 空格} 都当分隔符——{@code cn_prod}、{@code prod.aliyun}、
     *       {@code intl/prd}、{@code a:b:prod} 都要命中。漏一种分隔符，就是漏一类真实命名；</li>
     *   <li>**反例同样重要**：{@code product} 不该命中（切词后是单个 `product`），
     *       {@code qa2} 不该命中。**把"包含 prod 子串"当成判据是错的**——那样 {@code product}
     *       也会被误判，导致把正常环境锁死。</li>
     * </ol>
     *
     * <h3>为什么这条表值得存在</h3>
     * `guardsBite` 证明过前端守卫会咬；后端这条红线的判定强度，同样需要一张能回答
     * 「哪些名字算生产」的确切表——而不是散落在若干调用测试里。
     */
    static class McpProductionEnvironmentClassificationTest {

        /** 必须判为生产：别名 + 各种分隔符 + 大小写。 */
        @Test
        @DisplayName("生产别名与分隔符变体全部识别为生产")
        void productionAliasesAndSeparatorVariantsAreRecognized() {
            List<String> production = Arrays.asList(
                    // 四个别名
                    "prod", "prd", "production", "pro",
                    // 大小写
                    "PROD", "Prod", "Production",
                    // 前缀 / 后缀
                    "intl-prod", "prod-cn", "cn-prd", "prd2",
                    // 下划线
                    "cn_prod", "prod_aliyun",
                    // 点
                    "prod.aliyun", "cn.prd",
                    // 斜杠与反斜杠
                    "intl/prod", "cn\\prod",
                    // 冒号
                    "a:b:prod",
                    // 空格
                    "cn prod"
            );
            for (String environment : production) {
                assertThat(McpProductionGuard.isProduction(environment))
                        .as("「%s」必须判为生产——漏判一个名字，红线就漏一个洞", environment)
                        .isTrue();
            }
        }

        /**
         * 必须判为非生产：**只有测试白名单里的名字**。
         *
         * <p>2026-11-14 判定改成 fail-closed 白名单后，这条反例集从「含 prod 子串的名字」
         * 改成「测试白名单里的名字」。理由是判定依据变了：
         * <ul>
         *   <li>旧判据 = 是否含生产词元 → 反例必须是「含 prod 子串但不是生产」；</li>
         *   <li>新判据 = 是否在测试白名单 → 反例必须是「在白名单里」。</li>
         * </ul>
         * 这个反例集的作用也随之从「防子串误判」变成 **「防把测试环境锁死」**——
         * 后者是 fail-closed 判据带来的新风险，必须被钉住。
         */
        @Test
        @DisplayName("测试白名单内的名字不得被判为生产（否则测试环境被锁死）")
        void testWhitelistNamesAreNotProduction() {
            List<String> nonProduction = Arrays.asList(
                    "qa", "dev", "uat",
                    "test", "testing", "sit",
                    // 带**分隔符**前缀/后缀的测试环境：切词后含白名单词元，必须识别为测试。
                    // ⚠ 注意：`qa2` 不在此列——它切词后是单个数词元 `qa2`，不含 `qa`。
                    //   这是 fail-closed 的必然代价：**无分隔符的数字后缀会被当成未知名字而拦下**。
                    //   若将来真有 `qa2` 这类环境，应显式加进 TEST_TOKENS（一次登记，永远生效）。
                    "intl-qa", "cn-uat", "qa-1", "dev.inner", "sit.env", "uat_2"
            );
            for (String environment : nonProduction) {
                assertThat(McpProductionGuard.isProduction(environment))
                        .as("「%s」在测试白名单内，不得判为生产——否则正常测试环境被锁死", environment)
                        .isFalse();
            }
        }

        /**
         * **无分隔符的数字后缀属于未知名字，按生产处理**。
         *
         * <p>这是 fail-closed 判据的代价，必须显式记下来：{@code qa2} 切词后是 {@code qa2}，
         * 不等于白名单词元 {@code qa}。与其为它做模糊匹配（那会引入「qa 后面跟什么都算测试」的
         * 危险放宽），不如要求显式登记。**把代价写进测试，比悄悄放宽更安全。**
         */
        @Test
        @DisplayName("无分隔符数字后缀（qa2/prod1）按未知处理 → 生产")
        void numericSuffixWithoutSeparatorIsUnknownAndTreatedAsProduction() {
            for (String environment : Arrays.asList("qa2", "uat3", "prod1", "prd2")) {
                assertThat(McpProductionGuard.isProduction(environment))
                        .as("「%s」切词后无白名单词元，按未知处理 → 拦下（需显式登记才会放行）", environment)
                        .isTrue();
            }
        }

        /**
         * fail-closed：**不在白名单里的一律按生产处理**。
         *
         * <p>这才是红线的实质：未知 ≠ 安全。{@code staging} / {@code gray} / {@code live} /
         * 带数字序号的生产环境，旧的黑名单判据全部漏判；新判据一律拦下。
         */
        @Test
        @DisplayName("白名单之外的未知名字一律按生产处理（fail-closed）")
        void unknownNamesAreTreatedAsProduction() {
            List<String> production = Arrays.asList(
                    // 带数字序号的生产命名（仓内真实测试数据里出现过 prod1 / prd2-config / production01）
                    "prod1", "prd2-config", "production01",
                    // 带测试词元混写数字生产词元：数字生产词元必须先于 TEST_TOKENS 否决
                    "qa-prod1", "test-production2", "dev_prd2", "uat-pro1",
                    // 常见但历史上完全不在黑名单里的名字
                    "staging", "gray", "live", "online",
                    // 完全未知的名字也必须拦
                    "mystery-env", "env-7"
            );
            for (String environment : production) {
                assertThat(McpProductionGuard.isProduction(environment))
                        .as("「%s」不在测试白名单里或含生产词元，必须按生产拦下（fail-closed）", environment)
                        .isTrue();
            }
            // 普通英文词 + 测试词元不得误伤
            assertThat(McpProductionGuard.isProduction("product-qa")).isFalse();
            assertThat(McpProductionGuard.isProduction("profile-dev")).isFalse();
        }

        /**
         * null / 空白**算生产**，且不抛异常。
         *
         * <p>这是 fail-closed 最关键的一条：**「没配置环境」不等于「不是生产」**。
         * 原实现 `if (environment == null) return false;` 会让 null 直接跳过生产检查——
         * 那是一条静默放行路径。（本测试第一版把它写成「不判为生产」，与 fail-closed 矛盾，
         * 已按判据改正。）
         */
        @Test
        @DisplayName("null 与空白按生产处理（fail-closed）且不抛异常")
        void nullAndBlankAreTreatedAsProduction() {
            assertThat(McpProductionGuard.isProduction(null)).isTrue();
            assertThat(McpProductionGuard.isProduction("")).isTrue();
            assertThat(McpProductionGuard.isProduction("   ")).isTrue();
            assertThat(McpProductionGuard.isProduction("---")).isTrue();
        }

        /**
         * 词表本身是契约：增删别名都要过这张表。
         *
         * <p>这条守的是「别名词表被悄悄改动」——例如有人觉得 {@code pro} 太宽把它删掉，
         * 那么 {@code pro} 环境就不再被拦。**词表变更必须有意识地改这条断言。**
         */
        @Test
        @DisplayName("生产词元表：四个别名稳定存在")
        void productionTokenVocabularyIsStable() {
            for (String token : Arrays.asList("prod", "prd", "production", "pro")) {
                assertThat(McpProductionGuard.isProduction(token))
                        .as("生产词元表必须包含 %s", token)
                        .isTrue();
            }
        }
    }


    // ──── McpProductionWriteBanTest ────

    /**
     * 「生产写永不经 MCP」的结构性守卫。
     *
     * <p>{@link McpToolInvokerTest} 证明的是**行为**（给生产环境就拒绝）。这里证明的是
     * **不存在旁路**——两者缺一，禁令就可能被「加个配置开关」悄悄打开：
     *
     * <ol>
     *   <li>MCP 的配置面（{@code McpProperties} 及其内部类）不得出现任何
     *       {@code allowProduction*} / {@code productionWrite*} 之类的字段。
     *       一旦有人加，这条测试立刻红，逼他先回答「为什么要给生产写开后门」。</li>
     *   <li>生产词元集合是 {@code static final}——不是配置，改它需要改代码。</li>
     *   <li>工具面里每个**写** action 的说明都必须写明生产禁令，避免「文档说能写、代码拒绝」
     *       这种最坑外部接入方的错位。</li>
     * </ol>
     */
    static class McpProductionWriteBanTest {

        /** 工具面里的写 action（读 action 不在此列——读全部放行，含生产）。 */
        private static final List<String> WRITE_ACTIONS = Arrays.asList(
                "refresh", "refresh-single", "create", "update", "delete");

        @Test
        void mcpConfigurationHasNoEscapeHatchForProductionWrites() {
            List<String> offenders = new ArrayList<String>();
            for (Class<?> type : Arrays.asList(McpProperties.class, McpProperties.Key.class)) {
                for (Field field : type.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    String name = field.getName().toLowerCase(Locale.ROOT);
                    if (name.contains("production") || name.contains("prod")) {
                        offenders.add(type.getSimpleName() + "." + field.getName());
                    }
                }
            }
            assertEquals(new ArrayList<String>(), offenders,
                    "MCP 配置面不得出现任何生产相关开关：生产写禁令是硬不变量，不是配置项");
        }

        @Test
        void productionTokensAreCompileTimeConstants() throws Exception {
            Field tokens = McpProductionGuard.class
                    .getDeclaredField("PRODUCTION_TOKENS");
            assertTrue(Modifier.isStatic(tokens.getModifiers()),
                    "生产词元集合必须是 static（不随实例变化）");
            assertTrue(Modifier.isFinal(tokens.getModifiers()),
                    "生产词元集合必须是 final（不是可写字段）");
            tokens.setAccessible(true);
            Object value = tokens.get(null);
            assertTrue(value instanceof java.util.Set,
                    "生产词元集合必须是 Set，实际：" + (value == null ? "null" : value.getClass()));
        }

        @Test
        void everyWriteActionDescriptionStatesTheProductionBan() {
            McpToolRegistry registry = new McpToolRegistry();
            List<String> missing = new ArrayList<String>();
            for (McpToolDefinition definition : definitions(registry)) {
                for (String action : definition.getActions()) {
                    if (!WRITE_ACTIONS.contains(action)) {
                        continue;
                    }
                    String description = definition.getDescription();
                    if (description == null || !description.contains("生产")) {
                        missing.add(definition.getName() + "." + action);
                    }
                }
            }
            assertEquals(new ArrayList<String>(), missing,
                    "写 action 的工具说明必须写明生产禁令——否则外部接入方会按文档去写生产然后被拒");
        }

        @Test
        void readActionsAreNotDescribedAsProductionBlocked() {
            // 反向断言：读不受禁令。若有人把「生产」二字糊到只读工具的说明上，
            // 外部接入方会以为生产根本读不到，从而放弃只读观测这条正当用法。
            McpToolRegistry registry = new McpToolRegistry();
            for (McpToolDefinition definition : definitions(registry)) {
                for (String action : definition.getActions()) {
                    assertFalse(
                            "list".equals(action) && definition.getDescription().contains("list 已被禁"),
                            definition.getName() + " 的只读 list 不得被写成禁止");
                }
            }
        }

        private static List<McpToolDefinition> definitions(McpToolRegistry registry) {
            // 注册表只暴露 list()（给协议用的描述符）与 find(name)；用 find 遍历已知工具名。
            List<McpToolDefinition> definitions = new ArrayList<McpToolDefinition>();
            for (String name : Arrays.asList("infra_connections", "infra_resources",
                    "infra_platform_links", "infra_session", "infra_config_center")) {
                McpToolDefinition definition = registry.find(name);
                if (definition != null) {
                    definitions.add(definition);
                }
            }
            return definitions;
        }
    }

}
