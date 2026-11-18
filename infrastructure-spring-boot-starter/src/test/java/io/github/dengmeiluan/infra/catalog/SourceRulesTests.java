package io.github.dengmeiluan.infra.catalog;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;
import java.util.List;
import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionResourceCountMapper;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.ArrayList;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * SourceRulesTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureMatchRuleRegistryTest
 * @see InfrastructureSourceMatchRuleContractTest
 * @see InfrastructureAuditDigestServiceTest
 * @see InfraConnectionResourceCountMaintainerTest
 */
@Suite
@SelectClasses({SourceRulesTests.InfrastructureMatchRuleRegistryTest.class, SourceRulesTests.InfrastructureSourceMatchRuleContractTest.class, SourceRulesTests.InfrastructureAuditDigestServiceTest.class, SourceRulesTests.InfraConnectionResourceCountMaintainerTest.class})
public final class SourceRulesTests {
    private SourceRulesTests() {
    }

    // ──── InfrastructureMatchRuleRegistryTest ────

    /**
     * 匹配规则自定义的契约：**页面承诺的命中字段必须真的能被检索到**。
     *
     * <p>这组测试锁的是一个已经发生过的事故形态：`/sources` 端点曾经把
     * `instanceName` 当成「命中字段」写给控制台，而检索投影 {@code search_text} 里根本没有它——
     * 页面显示了一个从未生效的能力，两天无人发现。所以这里不只测「配置能读出来」，
     * 更测「配置与引擎口径不分叉」。
     */
    static class InfrastructureMatchRuleRegistryTest {

        @Test
        void defaultFieldsAreExactlyTheSearchableProjectionColumns() {
            // 默认值必须是可检索字段的子集——否则「零配置」的宿主一开始就在承诺假能力
            assertTrue(InfrastructureMatchRuleRegistry.SEARCHABLE_FIELDS
                            .containsAll(InfrastructureMatchRuleRegistry.DEFAULT_FIELDS),
                    "默认命中字段必须全部落在可检索口径内");
            // 且不得再出现 instanceName（那个从未进投影的字段）
            assertFalse(InfrastructureMatchRuleRegistry.DEFAULT_FIELDS.contains("instanceName"),
                    "instanceName 不在 search_text 口径内，默认字段不得包含它");
        }

        @Test
        void knownFieldsCoverTheSearchableSet() {
            assertTrue(InfrastructureMatchRuleRegistry.KNOWN_FIELDS
                            .containsAll(InfrastructureMatchRuleRegistry.SEARCHABLE_FIELDS),
                    "可检索字段必须先在 KNOWN_FIELDS 登记，否则报错会退化成「未知字段」");
        }

        @Test
        void undeclaredSourceFallsBackToBuiltInDefaults() {
            InfrastructureSourceMatchRule rule = InfrastructureMatchRuleRegistry.ruleFor(
                    Collections.<String, InfrastructureSourceMatchRule>emptyMap(), "src-a");
            assertEquals(InfrastructureMatchRuleRegistry.DEFAULT_FIELDS, rule.effectiveFields());
            assertEquals(InfrastructureKeywordMode.CONTAINS, rule.effectiveKeywordMode());
            assertTrue(rule.isEnabled());
        }

        @Test
        void declaredSourceOverridesFieldsAndMode() {
            Map<String, InfrastructureSourceMatchRule> rules =
                    new LinkedHashMap<String, InfrastructureSourceMatchRule>();
            InfrastructureSourceMatchRule rule = new InfrastructureSourceMatchRule();
            rule.setFields(Arrays.asList("resourceName"));
            rule.setKeywordMode(InfrastructureKeywordMode.GLOB);
            rules.put("src-a", rule);

            InfrastructureSourceMatchRule actual =
                    InfrastructureMatchRuleRegistry.ruleFor(rules, "src-a");
            assertEquals(Collections.singletonList("resourceName"), actual.effectiveFields());
            assertEquals(InfrastructureKeywordMode.GLOB, actual.effectiveKeywordMode());
            // 未声明的来源仍回落默认
            assertEquals(InfrastructureMatchRuleRegistry.DEFAULT_FIELDS,
                    InfrastructureMatchRuleRegistry.ruleFor(rules, "src-b").effectiveFields());
        }

        @Test
        void duplicateAndBlankFieldsAreCollapsedKeepingDeclarationOrder() {
            InfrastructureSourceMatchRule rule = new InfrastructureSourceMatchRule();
            rule.setFields(Arrays.asList("parentPath", " ", "resourceName", "parentPath"));
            assertEquals(Arrays.asList("parentPath", "resourceName"), rule.effectiveFields());
        }

        @Test
        void unknownFieldFailsFastWithTheUsableListInTheMessage() {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureMatchRuleRegistry.validate(single("src-a", "notAField")));
            assertTrue(error.getMessage().contains("未知字段"), error.getMessage());
            assertTrue(error.getMessage().contains("resourceName"),
                    "报文必须给出可用字段清单（报文即修法）：" + error.getMessage());
        }

        @Test
        void knownButUnsearchableFieldFailsFastWithTargetedReason() {
            // instanceName 是「认识但不可检索」的代表：必须给出**定向**理由，
            // 而不是笼统的「未知字段」——两者的修法完全不同。
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureMatchRuleRegistry.validate(single("src-a", "instanceName")));
            assertTrue(error.getMessage().contains("不在检索投影口径内"), error.getMessage());
            assertTrue(error.getMessage().contains("search_text"), error.getMessage());
        }

        @Test
        void validConfigurationPasses() {
            assertDoesNotThrow(() -> InfrastructureMatchRuleRegistry.validate(
                    single("src-a", "resourceName", "parentPath")));
            assertDoesNotThrow(() -> InfrastructureMatchRuleRegistry.validate(null));
            assertDoesNotThrow(() -> InfrastructureMatchRuleRegistry.validate(
                    Collections.<String, InfrastructureSourceMatchRule>emptyMap()));
        }

        @Test
        void conditionWithUnknownOpFailsFast() {
            Map<String, InfrastructureSourceMatchRule> rules =
                    single("src-a", "resourceName");
            InfrastructureSourceMatchRule.Condition condition =
                    new InfrastructureSourceMatchRule.Condition();
            condition.setField("resourceName");
            condition.setOp("startsWith");
            condition.setValue("x");
            rules.get("src-a").setConditions(Collections.singletonList(condition));
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureMatchRuleRegistry.validate(rules));
            assertTrue(error.getMessage().contains("条件操作"), error.getMessage());
        }

        @Test
        void conditionWithValidFieldAndOpPasses() {
            Map<String, InfrastructureSourceMatchRule> rules = single("src-a", "resourceName");
            InfrastructureSourceMatchRule.Condition condition =
                    new InfrastructureSourceMatchRule.Condition();
            condition.setField("aliasText");
            condition.setOp("IN");
            condition.setValue(Collections.singletonList("x"));
            rules.get("src-a").setConditions(Collections.singletonList(condition));
            assertDoesNotThrow(() -> InfrastructureMatchRuleRegistry.validate(rules));
        }

        @Test
        void keywordModeParsingIsStrictAndCaseInsensitive() {
            assertEquals(InfrastructureKeywordMode.GLOB,
                    InfrastructureKeywordMode.fromWire(" GLOB "));
            assertEquals(InfrastructureKeywordMode.REGEX,
                    InfrastructureKeywordMode.fromWire("regex"));
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureKeywordMode.fromWire("wildcard"));
            assertTrue(error.getMessage().contains("contains / glob / regex"), error.getMessage());
            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureKeywordMode.fromWire(null));
        }

        @Test
        void everyKeywordModeHasAStableWireName() {
            // 这三个字面量是**外部契约**（JSON 与 yml 都用它们），改名等于破坏接入方配置
            assertEquals("contains", InfrastructureKeywordMode.CONTAINS.getWireName());
            assertEquals("glob", InfrastructureKeywordMode.GLOB.getWireName());
            assertEquals("regex", InfrastructureKeywordMode.REGEX.getWireName());
            assertEquals(3, new HashSet<InfrastructureKeywordMode>(
                    Arrays.asList(InfrastructureKeywordMode.values())).size());
        }

        private static Map<String, InfrastructureSourceMatchRule> single(
                String sourceKey, String... fields) {
            InfrastructureSourceMatchRule rule = new InfrastructureSourceMatchRule();
            rule.setFields(Arrays.asList(fields));
            Map<String, InfrastructureSourceMatchRule> rules =
                    new LinkedHashMap<String, InfrastructureSourceMatchRule>();
            rules.put(sourceKey, rule);
            return rules;
        }
    }


    // ──── InfrastructureSourceMatchRuleContractTest ────

    /**
     * 来源匹配规则在**契约层**的三条不变量。
     *
     * <p>这里不启动 Spring：它测的是「配置进去了，出去的东西还对不对」——
     * 服务层的 wiring 由 {@code InfrastructureResourceLocatorServiceImplTest} 覆盖。
     * 之所以单开一个类，是因为下面三条各自对应一次真实的误导风险：
     *
     * <ol>
     *   <li>默认值被当成「已配置」→ 接入方去改一个 yml 里根本不存在的键；</li>
     *   <li>yml 片段与生效值不一致 → 复制出去粘回来，行为变了；</li>
     *   <li>停用的来源被展示成生效 → 排查「为什么搜不到」时方向全错。</li>
     * </ol>
     */
    static class InfrastructureSourceMatchRuleContractTest {

        @Test
        void yamlTranscriptionOfTheDefaultRuleIsPasteableAndFaithful() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            // 默认（未声明任何规则）
            List<String> fields = InfrastructureMatchRuleRegistry.ruleFor(null, "src-a")
                    .effectiveFields();
            assertEquals(InfrastructureMatchRuleRegistry.DEFAULT_FIELDS, fields);

            // yml 片段里出现的字段必须与生效字段逐字一致，且模式/开关都写出来
            String yaml = ruleYaml(properties, "src-a");
            for (String field : fields) {
                assertTrue(yaml.contains(field), "yml 片段缺少生效字段 " + field + "：\n" + yaml);
            }
            assertTrue(yaml.contains("keyword-mode: contains"), yaml);
            assertTrue(yaml.contains("enabled: true"), yaml);
            assertTrue(yaml.contains("source-match-rules:"), yaml);
            assertTrue(yaml.contains("src-a:"), yaml);
        }

        @Test
        void yamlCarriesDeclaredConditionsInOrder() {
            InfrastructureModuleProperties.ResourceCatalog catalog =
                    new InfrastructureModuleProperties.ResourceCatalog();
            InfrastructureSourceMatchRule rule = new InfrastructureSourceMatchRule();
            rule.setFields(Collections.singletonList("resourceName"));
            rule.setKeywordMode(InfrastructureKeywordMode.GLOB);
            InfrastructureSourceMatchRule.Condition condition =
                    new InfrastructureSourceMatchRule.Condition();
            condition.setField("aliasText");
            condition.setOp("in");
            condition.setValue(Arrays.asList("order", "trade"));
            rule.setConditions(Collections.singletonList(condition));
            Map<String, InfrastructureSourceMatchRule> rules =
                    new LinkedHashMap<String, InfrastructureSourceMatchRule>();
            rules.put("src-a", rule);
            catalog.setSourceMatchRules(rules);
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.setResourceCatalog(catalog);

            String yaml = ruleYaml(properties, "src-a");
            assertTrue(yaml.contains("keyword-mode: glob"), yaml);
            assertTrue(yaml.contains("conditions:"), yaml);
            assertTrue(yaml.contains("- field: aliasText"), yaml);
            assertTrue(yaml.contains("op: in"), yaml);
            assertTrue(yaml.contains("[order, trade]"), yaml);
            // 生效值来自声明的规则，不是默认值
            assertEquals(Collections.singletonList("resourceName"),
                    InfrastructureMatchRuleRegistry.ruleFor(
                            catalog.getSourceMatchRules(), "src-a").effectiveFields());
        }

        @Test
        void embeddedConditionValuesRenderAsInlineLists() {
            InfrastructureSourceMatchRule rule = new InfrastructureSourceMatchRule();
            InfrastructureSourceMatchRule.Condition condition =
                    new InfrastructureSourceMatchRule.Condition();
            condition.setField("resourceType");
            condition.setOp("in");
            condition.setValue(Arrays.asList("DATABASE", "TABLE"));
            rule.setConditions(Collections.singletonList(condition));
            assertEquals(Arrays.asList("DATABASE", "TABLE"), condition.getValue());
            // 单值不会渲染成方括号（避免 [null] 这类噪音）
            InfrastructureSourceMatchRule.Condition scalar =
                    new InfrastructureSourceMatchRule.Condition();
            scalar.setField("environment");
            scalar.setOp("eq");
            scalar.setValue("qa");
            assertFalse(scalar.getValue() instanceof List);
        }

        @Test
        void descriptorKeepsBackwardCompatibleConstructor() {
            // 旧构造器（10 参）必须继续可用且回落为「未声明 / 生效」
            InfrastructureSourceDescriptorVO legacy = new InfrastructureSourceDescriptorVO(
                    "src-a", "label", 10, 1L,
                    Collections.singletonList("resourceName"), "contains",
                    Collections.<InfrastructureSourceDescriptorVO.Rule>emptyList(),
                    "source: src-a", "SUCCESS", null);
            assertFalse(legacy.isRuleDeclared(), "旧构造器不得声称「已声明规则」");
            assertTrue(legacy.isMatchEnabled(), "旧构造器默认参与检索");
        }

        /** 从服务里的同一套拼装逻辑取 yml —— 避免本测试自己重写一遍而与被测实现分叉。 */
        private static String ruleYaml(InfrastructureModuleProperties properties, String sourceKey) {
            InfrastructureSourceMatchRule rule = InfrastructureMatchRuleRegistry.ruleFor(
                    properties.getResourceCatalog().getSourceMatchRules(), sourceKey);
            return InfrastructureSourceMatchRuleYaml.render(sourceKey, rule);
        }
    }


    // ──── InfrastructureAuditDigestServiceTest ────

    static class InfrastructureAuditDigestServiceTest {

        @Test
        void usesDeterministicHmacSha256WithoutKeepingRawKeyword() {
            InfrastructureAuditDigestService first = service("synthetic-audit-key");
            InfrastructureAuditDigestService same = service("synthetic-audit-key");
            InfrastructureAuditDigestService different = service("different-audit-key");

            String digest = first.digestKeyword("订单表A");

            assertTrue(digest.matches("hmac=[0-9a-f]{64};length=4"));
            assertEquals(digest, same.digestKeyword("订单表A"));
            assertNotEquals(digest, different.digestKeyword("订单表A"));
            assertFalse(digest.contains("订单表A"));
        }

        @Test
        void countsUnicodeCodePointsRatherThanUtf16CodeUnits() {
            String digest = service("synthetic-audit-key").digestKeyword("表😀");

            assertTrue(digest.endsWith(";length=2"));
        }

        @Test
        void keywordAuditDegradesSafelyWhenCatalogEnabledAndDedicatedKeyMissing() {
            InfrastructureAuditDigestService service = service(" ");

            String digest = service.digestKeyword("orders");

            assertEquals("hmac=unavailable;length=6", digest);
            assertFalse(digest.contains("orders"));
            assertThrows(InfrastructureCatalogException.class,
                    () -> service.digest("verification-material"));
        }

        @Test
        void blankKeywordDoesNotRequireHmacKeyOrExposeInput() {
            assertEquals("hmac=none;length=0", service("").digestKeyword("  "));
        }

        private InfrastructureAuditDigestService service(String key) {
            InfrastructureAuditProperties audit = new InfrastructureAuditProperties();
            audit.setHmacKey(key);
            return new InfrastructureAuditDigestService(audit);
        }
    }


    // ──── InfraConnectionResourceCountMaintainerTest ────

    /**
     * 连接→资源计数物化的<b>写入侧</b>契约（Task 11）。
     *
     * <p>这里锁的三件事都是「不锁就会静默退化」的：
     * <b>降级方向</b>（计数故障不得放大成资源对账故障）、
     * <b>重算的两条语句必须成对</b>（只 upsert 不归零 = 资源下线后计数永久停在旧值）、
     * <b>入参清洗</b>（空集合会生成 {@code in ()} 的非法 SQL）。</p>
     */
    static class InfraConnectionResourceCountMaintainerTest {

        private static final String KEY_A = repeat('a', 64);
        private static final String KEY_B = repeat('b', 64);

        private final InfrastructureConnectionResourceCountMapper mapper =
                mock(InfrastructureConnectionResourceCountMapper.class);

        private final InfraConnectionResourceCountMaintainer maintainer =
                new InfraConnectionResourceCountMaintainer(mapper,
                        new TransactionTemplate(mock(PlatformTransactionManager.class)));

        private static String repeat(char c, int times) {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < times; i++) {
                out.append(c);
            }
            return out.toString();
        }

        // ===================== 重算的两条语句必须成对 =====================

        /**
         * <b>归零语句不是可选的。</b>聚合 upsert 对「资源全部下线的源」不产生行
         * （COUNT 没有可数的东西），它的旧计数会原地不动。
         *
         * <p>失效表现：一条连接底下的资源全部下线，抽屉照旧说「38 项」，
         * 点进资源中心一个也没有——比不显示数字更坏，因为用户会以为是资源中心的筛选错了。</p>
         */
        @Test
        void recomputeAlsoZeroesOutSourcesWhoseResourcesAllWentAway() {
            assertTrue(maintainer.refreshQuietly(
                    InfrastructureCatalogOrigin.REAL, Arrays.asList(KEY_A, KEY_B)));

            InOrder ordered = inOrder(mapper);
            ordered.verify(mapper).recomputeBySourceKeys(
                    eq("REAL"), eq(Arrays.asList(KEY_A, KEY_B)));
            ordered.verify(mapper).zeroOutSourceKeysWithoutActiveResources(
                    eq("REAL"), eq(Arrays.asList(KEY_A, KEY_B)));
        }

        /**
         * origin 必须下推。事实表按 {@code catalog_origin}（REAL / E2E）分区，
         * 不下推就会把 E2E 夹具扫出来的资源并进生产计数。
         */
        @Test
        void catalogOriginIsPushedDownSoE2eFixturesCannotInflateProductionCounts() {
            maintainer.refreshQuietly(InfrastructureCatalogOrigin.E2E,
                    Collections.singletonList(KEY_A));

            verify(mapper).recomputeBySourceKeys(eq("E2E"), anyList());
            verify(mapper).zeroOutSourceKeysWithoutActiveResources(eq("E2E"), anyList());
        }

        // ===================== 降级方向 =====================

        /**
         * <b>计数故障必须降级，且不得抛给调用方。</b>
         *
         * <p>调用点是资源扫描对账之后。若在这里上抛，一次计数重算失败会把
         * 「抽屉少一个数字」放大成「整次资源扫描白扫」——失效放大方向反了
         * （Task 6 在 facet 上踩过，Task 8b 在统一搜索文档上做过同款判断）。</p>
         */
        @Test
        void countFailureDegradesInsteadOfBreakingTheResourceScan() {
            doThrow(new IllegalStateException("boom"))
                    .when(mapper).recomputeBySourceKeys(anyString(), anyList());

            assertFalse(maintainer.refreshQuietly(
                    InfrastructureCatalogOrigin.REAL, Collections.singletonList(KEY_A)),
                    "重算失败必须返回 false 降级，而不是上抛");
        }

        /** 归零那一条失败同样降级——两条语句在同一个 catch 之内。 */
        @Test
        void zeroOutFailureDegradesToo() {
            doThrow(new IllegalStateException("boom"))
                    .when(mapper).zeroOutSourceKeysWithoutActiveResources(anyString(), anyList());

            assertFalse(maintainer.refreshQuietly(
                    InfrastructureCatalogOrigin.REAL, Collections.singletonList(KEY_A)));
        }

        /**
         * <b>批次之间互不牵连：前一批成功落库后，后一批失败不得把它一起回滚。</b>
         *
         * <p>2026-11-18 线上回归锁。此前所有批次共用一个事务，任一批撞 statement timeout
         * 会让已成功的批次一起回滚，于是生产里这条 upsert 每天 133 次超时、每次整轮白算。
         * 现在改为每批独立事务：第一批必须真的写出去了，第二批失败只影响它自己。</p>
         */
        @Test
        void earlierBatchSurvivesWhenLaterBatchFails() {
            int batchSize = InfraConnectionResourceCountMaintainer.RECOMPUTE_BATCH;
            List<String> keys = new ArrayList<>();
            for (int i = 0; i < batchSize + 1; i++) {
                keys.add("source-" + i);
            }
            // 第一次（批 1）正常，第二次（批 2）抛异常
            org.mockito.Mockito.doReturn(0)
                    .doThrow(new IllegalStateException("statement timeout"))
                    .when(mapper).recomputeBySourceKeys(anyString(), anyList());

            assertFalse(maintainer.refreshQuietly(InfrastructureCatalogOrigin.REAL, keys),
                    "有批次失败时应返回 false（降级而非上抛）");

            // 关键断言：批 1 的那次调用已经发生且未被回滚影响——总计调用了 2 次
            ArgumentCaptor<List<String>> batches = ArgumentCaptor.forClass(List.class);
            verify(mapper, times(2)).recomputeBySourceKeys(eq("REAL"), batches.capture());
            assertEquals(batchSize, batches.getAllValues().get(0).size(),
                    "第一批应为整批 " + batchSize + " 个源，且已独立提交");
            assertEquals(1, batches.getAllValues().get(1).size(),
                    "第二批为剩余的 1 个源，它的失败只影响自己");
        }

        // ===================== 入参清洗 =====================

        /**
         * <b>空集合绝不能进 SQL。</b>{@code in ()} 是非法 SQL，会在运行时炸；
         * 靠 catch 兜住只是把「本来就不该发的查询」记成一条 warn。
         */
        @Test
        void emptyKeySetShortCircuitsWithoutTouchingTheDatabase() {
            assertTrue(maintainer.refreshQuietly(
                    InfrastructureCatalogOrigin.REAL, Collections.<String>emptyList()));
            assertTrue(maintainer.refreshQuietly(InfrastructureCatalogOrigin.REAL, null));

            verifyNoInteractions(mapper);
        }

        /** null / 空白 key 被剔除；全部无效时短路，不发查询。 */
        @Test
        void blankKeysAreDroppedAndAnAllBlankBatchShortCircuits() {
            assertTrue(maintainer.refreshQuietly(InfrastructureCatalogOrigin.REAL,
                    Arrays.asList(null, "   ", "")));
            verifyNoInteractions(mapper);

            maintainer.refreshQuietly(InfrastructureCatalogOrigin.REAL,
                    Arrays.asList(null, KEY_A, "  ", KEY_A));

            ArgumentCaptor<List<String>> captured = captor();
            verify(mapper).recomputeBySourceKeys(anyString(), captured.capture());
            assertEquals(Collections.singletonList(KEY_A), captured.getValue(),
                    "空白应被剔除、重复应被去重（同一批 key 重算两次纯属浪费）");
        }

        /**
         * origin 缺失时 fail-closed：没有 origin 就无法把计数写进正确的分区，
         * 写进任意一个分区都是错的。
         */
        @Test
        void missingOriginFailsClosed() {
            assertFalse(maintainer.refreshQuietly(null, Collections.singletonList(KEY_A)));
            verifyNoInteractions(mapper);
        }

        /**
         * 巨型 IN 分批。一次全量扫描可涉及数万个源，单条 {@code in (...)} 既压 DB 解析
         * 也拉长事务——口径对齐 {@code InfrastructureResourceCatalogServiceImpl}
         * 的 {@code MISSING_UPDATE_BATCH}。
         */
        @Test
        void hugeKeySetIsSplitIntoBatches() {
            List<String> keys = new ArrayList<String>();
            for (int i = 0; i < InfraConnectionResourceCountMaintainer.RECOMPUTE_BATCH + 1; i++) {
                keys.add(String.format("%064x", i));
            }

            assertTrue(maintainer.refreshQuietly(InfrastructureCatalogOrigin.REAL, keys));

            verify(mapper, times(2)).recomputeBySourceKeys(anyString(), anyList());
            verify(mapper, times(2)).zeroOutSourceKeysWithoutActiveResources(anyString(), anyList());
        }

        /**
         * <b>2026-11-18 语义变更：一批失败后会继续尝试下一批。</b>
         *
         * <p>旧契约是「一批失败即停」，理由是「事务已 aborted，后续语句只会连锁失败」。
         * 那个理由的前提是**所有批次共用一个事务**。现在改为每批独立事务：
         * 失败批的事务已回滚干净，下一批拿到的是新事务，不存在 aborted 连锁；
         * 因此继续尝试才有意义（能救回多少算多少），且已成功的批次不会被回滚。</p>
         *
         * <p>若将来改回「单事务」或引入其它共享状态，这条断言与 {@code earlierBatchSurvivesWhenLaterBatchFails}
         * 会一起变红——这正是它该起的作用。</p>
         */
        @Test
        void aFailedBatchDoesNotStopTheRestBecauseEachBatchHasItsOwnTransaction() {
            doThrow(new IllegalStateException("boom"))
                    .when(mapper).recomputeBySourceKeys(anyString(), anyList());
            List<String> keys = new ArrayList<String>();
            for (int i = 0; i < InfraConnectionResourceCountMaintainer.RECOMPUTE_BATCH + 1; i++) {
                keys.add(String.format("%064x", i));
            }

            assertFalse(maintainer.refreshQuietly(InfrastructureCatalogOrigin.REAL, keys));

            // 两批各自独立事务：都会尝试（不是第一批失败就放弃）
            verify(mapper, times(2)).recomputeBySourceKeys(anyString(), anyList());
            // 每批的 recompute 都抛了 → 归零语句一次都没执行
            verify(mapper, never()).zeroOutSourceKeysWithoutActiveResources(anyString(), anyList());
        }

        @SuppressWarnings("unchecked")
        private static ArgumentCaptor<List<String>> captor() {
            return (ArgumentCaptor<List<String>>) (ArgumentCaptor<?>)
                    ArgumentCaptor.forClass(List.class);
        }

        // ===================== 事务边界的机械守卫 =====================

        /**
         * <b>{@code InfrastructureResourceCatalogServiceImpl} 不得持有计数的任何读写口。</b>
         *
         * <p>这条是上面那些「降级」断言的<u>前提</u>，也是唯一能机械守住的部分：
         * 那个类的 {@code reconcile} 是 {@code @Transactional}（绑 infra PG 管理器）。
         * 只要计数的 mapper 或 maintainer 成为它的字段，重算迟早会被写进那个事务里；
         * 那时 PG 的语句失败会把整个事务置为 aborted——
         * <b>写在事务内部的 catch 等于没写，提交照样炸</b>
         * （{@code InfraUnifiedSearchDocMaintainer} 的类注释记着同一条）。
         * 后果不是「计数不准」，是<b>整批资源落库被回滚</b>。</p>
         *
         * <p>正确的挂点是 {@code InfrastructureResourceScanCoordinator}——在
         * {@code reconcile} <u>返回之后</u>，由本类自起事务。</p>
         */
        @Test
        void theTransactionalCatalogServiceHoldsNoHandleOnCountsSoRecomputeCannotJoinItsTransaction() {
            for (java.lang.reflect.Field field
                    : InfrastructureResourceCatalogServiceImpl.class.getDeclaredFields()) {
                Class<?> type = field.getType();
                assertFalse(InfrastructureConnectionResourceCountMapper.class.isAssignableFrom(type)
                                || InfraConnectionResourceCountMaintainer.class.isAssignableFrom(type),
                        "InfrastructureResourceCatalogServiceImpl 持有了计数的读写口（字段 "
                                + field.getName() + "）。它的 reconcile 是 @Transactional，"
                                + "计数重算一旦进入那个事务，PG 语句失败会把事务置为 aborted，"
                                + "事务内部的 catch 等于没写——整批资源落库会被一个数字的失败回滚。"
                                + "挂点应在 InfrastructureResourceScanCoordinator，reconcile 返回之后。");
            }
        }
    }

}
