package io.github.dengmeiluan.infra.configcenter;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import io.github.dengmeiluan.infra.configcenter.ConfigDiffEngine.DiffLine;
import io.github.dengmeiluan.infra.configcenter.ConfigDiffEngine.LineKind;
import io.github.dengmeiluan.infra.configcenter.ConfigDiffEngine.Summary;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * ConfigCenterDiffTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see ConfigCenterDiffTest
 * @see ConfigDiffEngineTest
 */
@Suite
@SelectClasses({ConfigCenterDiffTests.ConfigCenterDiffTest.class, ConfigCenterDiffTests.ConfigDiffEngineTest.class})
public final class ConfigCenterDiffTests {
    private ConfigCenterDiffTests() {
    }

    // ──── ConfigCenterDiffTest ────

    /**
     * 跨环境对比的 service 语义测试。
     *
     * <p>最要紧的一条：<b>配不上配对时，绝不能返回「无差异」</b>。
     * 那会让用户以为两边一样，而事实是根本没比。
     */
    static class ConfigCenterDiffTest {

        private MseNacosGateway gateway;
        private NacosDataPlaneClient client;
        private InfrastructureConfigCenterProperties props;
        private DefaultInfrastructureConfigCenterService service;

        @BeforeEach
        void setUp() {
            gateway = mock(MseNacosGateway.class);
            client = mock(NacosDataPlaneClient.class);
            props = new InfrastructureConfigCenterProperties();
            props.setEnabled(true);
            props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
            props.setNamespaces(Arrays.asList(ns("qa", "qa"), ns("uat", "uat")));
            InfrastructureModuleProperties module = new InfrastructureModuleProperties();
            module.setNacosDataPlaneInstances(instances());
            service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client);
        }

        @Test
        void unpairedConfigIsNeverReportedAsIdentical() {
            // 右侧命名空间里根本没有可配对的候选
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("uat"),
                    anyString(), isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Collections.<NacosConfigMetadata>emptyList()));

            InfrastructureConfigDiffVO result = service.diffConfig(
                    "qa", "DEFAULT_GROUP", "order.properties",
                    "uat", "DEFAULT_GROUP", null);

            assertFalse(result.isPaired(), "配不上必须 paired=false");
            assertEquals("NONE", result.getPairingRule());
            assertFalse(result.isIdentical(), "配不上时 identical 必须为 false——否则就是「没比却说一样」");
            assertTrue(result.getLines().isEmpty());
            assertNull(result.getRightDataId());
        }

        @Test
        void autoPairingUsesTheCandidatesOwnGroupNotTheDefaultGroupFallback() {
            /*
             * 2026-11-18 线上事故回归锁：自动配对成功后，此前一律用 resolvedRightGroup
             * （未指定右侧分组时 = DEFAULT_GROUP）去取右侧原文，而数据面返回的真实分组
             * 是 `public` 这类名字 → getConfig 必然 CONFIG_NOT_FOUND，
             * 用户侧表现为「跨环境对比」几乎每次都失败（实测 111ms 快失败，不是超时）。
             * 正确行为：跟着候选自己的 group 走。
             */
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("uat"),
                    anyString(), isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Collections.singletonList(
                            new NacosConfigMetadata("kafka_conn.properties", "public", "PROPERTIES"))));
            when(client.readConfig(any(), anyString(), anyString(), eq("qa"),
                    eq("public"), eq("kafka_conn.properties"))).thenReturn("a=1");
            when(client.readConfig(any(), anyString(), anyString(), eq("uat"),
                    eq("public"), eq("kafka_conn.properties"))).thenReturn("a=2");

            InfrastructureConfigDiffVO result = service.diffConfig(
                    "qa", "public", "kafka_conn.properties",
                    "uat", null, null);

            assertTrue(result.isPaired(), "同名候选应配对成功");
            assertEquals("EXACT", result.getPairingRule());
            assertEquals("public", result.getRightGroup(),
                    "右侧分组必须取自候选自己的 group，而不是 DEFAULT_GROUP 兜底");
            assertEquals(1, result.getChangedLines());
        }

        @Test
        void exactSameDataIdPairsWithExactRule() {
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("uat"),
                    anyString(), isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Collections.singletonList(
                            new NacosConfigMetadata("order.properties", "DEFAULT_GROUP", "PROPERTIES"))));
            when(client.readConfig(any(), anyString(), anyString(), eq("qa"),
                    eq("DEFAULT_GROUP"), eq("order.properties"))).thenReturn("a=1");
            when(client.readConfig(any(), anyString(), anyString(), eq("uat"),
                    eq("DEFAULT_GROUP"), eq("order.properties"))).thenReturn("a=2");

            InfrastructureConfigDiffVO result = service.diffConfig(
                    "qa", "DEFAULT_GROUP", "order.properties",
                    "uat", "DEFAULT_GROUP", null);

            assertTrue(result.isPaired());
            assertEquals("EXACT", result.getPairingRule());
            assertEquals("order.properties", result.getRightDataId());
            assertEquals(1, result.getChangedLines());
        }

        @Test
        void environmentPrefixedDataIdPairsViaNormalization() {
            // qa 叫 qa-order.properties，uat 叫 uat-order.properties —— 应能配成一对
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("uat"),
                    anyString(), isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Collections.singletonList(
                            new NacosConfigMetadata("uat-order.properties", "DEFAULT_GROUP", "PROPERTIES"))));
            when(client.readConfig(any(), anyString(), anyString(), eq("qa"),
                    eq("DEFAULT_GROUP"), eq("qa-order.properties"))).thenReturn("a=1");
            when(client.readConfig(any(), anyString(), anyString(), eq("uat"),
                    eq("DEFAULT_GROUP"), eq("uat-order.properties"))).thenReturn("a=1");

            InfrastructureConfigDiffVO result = service.diffConfig(
                    "qa", "DEFAULT_GROUP", "qa-order.properties",
                    "uat", "DEFAULT_GROUP", null);

            assertTrue(result.isPaired());
            assertEquals("ENVIRONMENT_NORMALIZED", result.getPairingRule());
            assertEquals("uat-order.properties", result.getRightDataId());
            assertTrue(result.isIdentical(), "归一化配上的两份内容相同 → identical");
        }

        @Test
        void manualRightDataIdSkipsAutoPairing() {
            when(client.readConfig(any(), anyString(), anyString(), eq("qa"),
                    eq("DEFAULT_GROUP"), eq("a.properties"))).thenReturn("x=1");
            when(client.readConfig(any(), anyString(), anyString(), eq("uat"),
                    eq("DEFAULT_GROUP"), eq("totally-different.properties"))).thenReturn("x=1");

            InfrastructureConfigDiffVO result = service.diffConfig(
                    "qa", "DEFAULT_GROUP", "a.properties",
                    "uat", "DEFAULT_GROUP", "totally-different.properties");

            assertTrue(result.isPaired());
            assertEquals("MANUAL", result.getPairingRule());
            assertTrue(result.isIdentical());
        }

        @Test
        void truncatedSideMarksTheWholeDiffAsTruncated() {
            props.setMaxContentChars(4);
            when(client.readConfig(any(), anyString(), anyString(), eq("qa"),
                    eq("DEFAULT_GROUP"), eq("a.properties"))).thenReturn("0123456789");
            when(client.readConfig(any(), anyString(), anyString(), eq("uat"),
                    eq("DEFAULT_GROUP"), eq("a.properties"))).thenReturn("0123456789");

            InfrastructureConfigDiffVO result = service.diffConfig(
                    "qa", "DEFAULT_GROUP", "a.properties",
                    "uat", "DEFAULT_GROUP", "a.properties");

            assertTrue(result.isTruncated(), "任一侧被截断，对比只覆盖已取到的部分，必须声明");
        }

        // ── 2026-11-21 R149：ignoreWhitespace / ignoreComments 服务层透传 ──────────

        @Test
        void diffConfigPassesIgnoreWhitespaceThroughToEngine() {
            // 2026-11-21 判例：两份配置仅一行缩进不同。六参（默认口径）报差异，
            // 九参开 ignoreWhitespace 后 identical——透传断在「结果语义」上而非实现细节。
            when(client.readConfig(any(), anyString(), anyString(), eq("qa"),
                    eq("DEFAULT_GROUP"), eq("ws.properties"))).thenReturn("a=1\n\tb=2");
            when(client.readConfig(any(), anyString(), anyString(), eq("uat"),
                    eq("DEFAULT_GROUP"), eq("ws.properties"))).thenReturn("a=1\nb=2");

            InfrastructureConfigDiffVO byDefault = service.diffConfig(
                    "qa", "DEFAULT_GROUP", "ws.properties",
                    "uat", "DEFAULT_GROUP", "ws.properties");
            assertEquals(1, byDefault.getChangedLines(), "默认口径：仅缩进不同算差异");

            InfrastructureConfigDiffVO ignored = service.diffConfig(
                    "qa", "DEFAULT_GROUP", "ws.properties",
                    "uat", "DEFAULT_GROUP", "ws.properties", true, false);
            assertTrue(ignored.isIdentical(), "ignoreWhitespace=true 透传到引擎：缩进差异消解");
        }

        @Test
        void diffConfigPassesIgnoreCommentsThroughToEngine() {
            when(client.readConfig(any(), anyString(), anyString(), eq("qa"),
                    eq("DEFAULT_GROUP"), eq("cm.properties"))).thenReturn("a=1\n# 漂移注释");
            when(client.readConfig(any(), anyString(), anyString(), eq("uat"),
                    eq("DEFAULT_GROUP"), eq("cm.properties"))).thenReturn("a=1");

            InfrastructureConfigDiffVO byDefault = service.diffConfig(
                    "qa", "DEFAULT_GROUP", "cm.properties",
                    "uat", "DEFAULT_GROUP", "cm.properties");
            assertEquals(1, byDefault.getRemovedLines(), "默认口径：单侧注释行算差异");

            InfrastructureConfigDiffVO ignored = service.diffConfig(
                    "qa", "DEFAULT_GROUP", "cm.properties",
                    "uat", "DEFAULT_GROUP", "cm.properties", false, true);
            assertTrue(ignored.isIdentical(), "ignoreComments=true 透传到引擎：注释差异消解");
        }

        @Test
        void diffConfigComputesStructuredKeyDiffWithPreMaskSecretComparisonAndNeverLeaksSecrets() {
            props.setNamespaces(Arrays.asList(ns("qa", "qa"), ns("intl-prd", "intl-prd")));
            InfrastructureModuleProperties module = new InfrastructureModuleProperties();
            Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> insts = instances();
            InfrastructureModuleProperties.NacosDataPlaneInstance prd =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            prd.setEnabled(true);
            prd.setEnvironment("prod");
            prd.setInstanceId("mse-intl-prd");
            prd.setRegionId("cn-hangzhou");
            prd.setServerAddress("mse-prd.example.com:8848");
            insts.put("prod", prd);
            module.setNacosDataPlaneInstances(insts);
            service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client);

            when(client.readConfig(any(), anyString(), anyString(), eq("qa"),
                    eq("DEFAULT_GROUP"), eq("app.properties")))
                    .thenReturn("app.name=quote\napp.timeout=3000\ndb.password=qa-pass-1\n"
                            + "redis.url=redis://:qa-redis@10.0.0.1:6379/0\nonly.qa.token=qa-tok\n");
            when(client.readConfig(any(), anyString(), anyString(), eq("intl-prd"),
                    eq("DEFAULT_GROUP"), eq("app.properties")))
                    .thenReturn("app.name=quote\napp.timeout=5000\ndb.password=prd-pass-2\n"
                            + "redis.url=redis://:prd-redis@10.0.0.1:6379/0\nonly.prd.secret=prd-sec\n");

            InfrastructureConfigDiffVO result = service.diffConfig(
                    "qa", "DEFAULT_GROUP", "app.properties",
                    "intl-prd", "DEFAULT_GROUP", "app.properties");

            assertTrue(result.isPaired());
            // 生产域（intl-prd）触发两侧行级脱敏
            for (InfrastructureConfigDiffVO.DiffLineVO line : result.getLines()) {
                if (line.getLeft() != null) {
                    assertFalse(line.getLeft().contains("qa-pass-1"));
                    assertFalse(line.getLeft().contains("qa-redis"));
                }
                if (line.getRight() != null) {
                    assertFalse(line.getRight().contains("prd-pass-2"));
                    assertFalse(line.getRight().contains("prd-redis"));
                }
            }
            InfrastructureConfigDiffVO.KeyDiffVO keyDiff = result.getKeyDiff();
            org.junit.jupiter.api.Assertions.assertNotNull(keyDiff, "properties 必须提供结构化 keyDiff");
            assertEquals(1, keyDiff.getSameCount(), "仅 app.name 相同；不同密文绝不能误判 SAME");
            assertEquals(1, keyDiff.getOnlyInLeft().size());
            assertEquals("only.qa.token", keyDiff.getOnlyInLeft().get(0).getKey());
            assertEquals(ConfigSecretMasker.MASK, keyDiff.getOnlyInLeft().get(0).getValue());
            assertEquals(1, keyDiff.getOnlyInRight().size());
            assertEquals("only.prd.secret", keyDiff.getOnlyInRight().get(0).getKey());
            assertEquals(ConfigSecretMasker.MASK, keyDiff.getOnlyInRight().get(0).getValue());

            assertEquals(3, keyDiff.getChanged().size(), "timeout + db.password + redis.url 均为变更");
            Map<String, InfrastructureConfigDiffVO.ChangedKeyEntryVO> byKey =
                    new LinkedHashMap<String, InfrastructureConfigDiffVO.ChangedKeyEntryVO>();
            for (InfrastructureConfigDiffVO.ChangedKeyEntryVO item : keyDiff.getChanged()) {
                byKey.put(item.getKey(), item);
            }
            InfrastructureConfigDiffVO.ChangedKeyEntryVO timeout = byKey.get("app.timeout");
            assertEquals("3000", timeout.getLeftValue());
            assertEquals("5000", timeout.getRightValue());
            assertFalse(timeout.isValueDiffMasked());

            InfrastructureConfigDiffVO.ChangedKeyEntryVO pwd = byKey.get("db.password");
            assertEquals(ConfigSecretMasker.MASK, pwd.getLeftValue());
            assertEquals(ConfigSecretMasker.MASK, pwd.getRightValue());
            assertTrue(pwd.isValueDiffMasked(), "两侧不同口令同被打码为 ****** 时必须标 valueDiffMasked=true");

            InfrastructureConfigDiffVO.ChangedKeyEntryVO redis = byKey.get("redis.url");
            assertEquals(ConfigSecretMasker.MASK, redis.getLeftValue());
            assertEquals(ConfigSecretMasker.MASK, redis.getRightValue());
            assertTrue(redis.isValueDiffMasked(), "内嵌不同密码的 URL 必须标 valueDiffMasked=true");
        }

        @Test
        void diffConfigFetchesBothSidesInParallelWithinBudget() {
            when(client.readConfig(any(), anyString(), anyString(), eq("qa"),
                    eq("DEFAULT_GROUP"), eq("slow.properties"))).thenAnswer(inv -> {
                        Thread.sleep(220);
                        return "k=1";
                    });
            when(client.readConfig(any(), anyString(), anyString(), eq("uat"),
                    eq("DEFAULT_GROUP"), eq("slow.properties"))).thenAnswer(inv -> {
                        Thread.sleep(220);
                        return "k=2";
                    });

            long start = System.currentTimeMillis();
            InfrastructureConfigDiffVO result = service.diffConfig(
                    "qa", "DEFAULT_GROUP", "slow.properties",
                    "uat", "DEFAULT_GROUP", "slow.properties");
            long elapsed = System.currentTimeMillis() - start;

            assertTrue(result.isPaired());
            assertEquals(1, result.getChangedLines());
            assertTrue(elapsed < 400, "双侧应并发拉取（期望 <400ms 而非串行 >=440ms），实际=" + elapsed + "ms");
        }

        private static InfrastructureConfigCenterProperties.Namespace ns(String id, String env) {
            InfrastructureConfigCenterProperties.Namespace namespace =
                    new InfrastructureConfigCenterProperties.Namespace();
            namespace.setNamespaceId(id);
            namespace.setNamespaceName(env);
            namespace.setEnvironment(env);
            return namespace;
        }

        private static Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances() {
            Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> map = new LinkedHashMap<>();
            for (String env : new String[] {"qa", "uat"}) {
                InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                        new InfrastructureModuleProperties.NacosDataPlaneInstance();
                instance.setEnabled(true);
                instance.setEnvironment(env);
                instance.setInstanceId("mse-" + env);
                instance.setRegionId("cn-hangzhou");
                instance.setServerAddress("mse-" + env + ".example.com:8848");
                map.put(env, instance);
            }
            return map;
        }

        /** 测试替身：把「条目列表」包成一页（totalCount 默认取条目数，模拟数据面给了总数）。 */
        private static NacosDataPlaneClient.ConfigPage page(final List<NacosConfigMetadata> items) {
            return page(items, items.size());
        }

        private static NacosDataPlaneClient.ConfigPage page(
                final List<NacosConfigMetadata> items, final long totalCount) {
            return new NacosDataPlaneClient.ConfigPage() {
                @Override
                public List<NacosConfigMetadata> getItems() {
                    return items;
                }

                @Override
                public long getTotalCount() {
                    return totalCount;
                }
            };
        }
    }


    // ──── ConfigDiffEngineTest ────

    static class ConfigDiffEngineTest {

        @Test
        void identicalContentHasNoDifferences() {
            List<DiffLine> lines = ConfigDiffEngine.diff("a=1\nb=2", "a=1\nb=2");
            assertEquals(2, lines.size());
            assertTrue(ConfigDiffEngine.summarize(lines).identical());
        }

        @Test
        void crlfAndLfAreNotTreatedAsDifferentLines() {
            // 同一份配置在不同环境可能因编辑器不同而换行不同——那不是配置差异
            List<DiffLine> lines = ConfigDiffEngine.diff("a=1\r\nb=2", "a=1\nb=2");
            assertTrue(ConfigDiffEngine.summarize(lines).identical(),
                    "换行符差异不应产生 diff");
        }

        @Test
        void aChangedValueBecomesOneChangedLineNotRemovePlusAdd() {
            // 排障时「这行从 A 改成了 B」比「删一行加一行」好读得多
            List<DiffLine> lines = ConfigDiffEngine.diff("a=1\nb=2", "a=1\nb=3");
            Summary summary = ConfigDiffEngine.summarize(lines);
            assertEquals(1, summary.changed);
            assertEquals(0, summary.removed);
            assertEquals(0, summary.added);
            DiffLine changed = lines.stream()
                    .filter(line -> line.kind == LineKind.CHANGED).findFirst().orElseThrow(AssertionError::new);
            assertEquals("b=2", changed.left);
            assertEquals("b=3", changed.right);
        }

        @Test
        void addedAndRemovedLinesAreCountedSeparately() {
            List<DiffLine> lines = ConfigDiffEngine.diff("a=1", "a=1\nb=2\nc=3");
            Summary summary = ConfigDiffEngine.summarize(lines);
            assertEquals(2, summary.added);
            assertEquals(0, summary.removed);

            List<DiffLine> reversed = ConfigDiffEngine.diff("a=1\nb=2\nc=3", "a=1");
            assertEquals(2, ConfigDiffEngine.summarize(reversed).removed);
        }

        @Test
        void lineNumbersAlwaysPointAtRealLinesOnTheirOwnSide() {
            List<DiffLine> lines = ConfigDiffEngine.diff("a=1\nb=2", "a=1\nx=9\nb=2");
            for (DiffLine line : lines) {
                if (line.left != null) {
                    assertTrue(line.leftNumber >= 1, "左侧有内容就必须有行号");
                }
                if (line.right != null) {
                    assertTrue(line.rightNumber >= 1, "右侧有内容就必须有行号");
                }
            }
        }

        @Test
        void emptyVersusContentIsNotSilentlyIdentical() {
            assertNotEquals(0, ConfigDiffEngine.summarize(ConfigDiffEngine.diff("", "a=1")).added);
            assertNotEquals(0, ConfigDiffEngine.summarize(ConfigDiffEngine.diff("a=1", "")).removed);
        }

        // ── 2026-11-21 R149：diff 忽略空白/注释开关（默认行为零变化） ────────────

        @Test
        void whitespaceOnlyDifferenceCountsByDefaultAndDissolvesWithSwitch() {
            // 2026-11-21 判例：两行仅缩进不同（\t vs 无缩进）。默认口径它是差异——
            // 静默吞掉会把「看起来无差异」掩盖真实改动；开 ignoreWhitespace 后才消解。
            String left = "a=1\n\tb=2";
            String right = "a=1\nb=2";

            Summary byDefault = ConfigDiffEngine.summarize(ConfigDiffEngine.diff(left, right));
            assertEquals(1, byDefault.changed, "默认口径：仅缩进不同 = 一行 CHANGED");

            List<DiffLine> ignored = ConfigDiffEngine.diff(left, right, true, false);
            assertTrue(ConfigDiffEngine.summarize(ignored).identical(),
                    "开 ignoreWhitespace 后仅缩进差异应消解");
            DiffLine line = ignored.get(1);
            assertEquals(LineKind.SAME, line.kind);
            assertEquals("\tb=2", line.left, "开关只影响「算不算差异」，展示文本必须仍是原文");
            assertEquals("b=2", line.right);
        }

        @Test
        void commentOnlyDifferenceCountsByDefaultAndDissolvesWithSwitch() {
            // 2026-11-21 判例：一侧多一行 # 注释。默认算 REMOVED；开 ignoreComments 后不算
            String left = "a=1\n# 注释";
            String right = "a=1";

            Summary byDefault = ConfigDiffEngine.summarize(ConfigDiffEngine.diff(left, right));
            assertEquals(1, byDefault.removed, "默认口径：单侧注释行 = 一行 REMOVED");

            List<DiffLine> ignored = ConfigDiffEngine.diff(left, right, false, true);
            assertTrue(ConfigDiffEngine.summarize(ignored).identical(),
                    "开 ignoreComments 后注释行差异应消解");
            DiffLine dissolved = ignored.get(1);
            assertEquals(LineKind.SAME, dissolved.kind,
                    "被开关消解的差异行按 unchanged 处理（不进 +/- 列表）");
            assertEquals("# 注释", dissolved.left, "消解行仍携带原文");
        }

        @Test
        void indentedHashAndSlashSlashCommentsAreBothRecognized() {
            // 「# 前置空白也识别」：注释判定在 trim 后做，允许行首缩进
            assertTrue(ConfigDiffEngine.summarize(ConfigDiffEngine.diff(
                    "a=1\n   # 前置空白注释\nb=2", "a=1\nb=2", false, true)).identical(),
                    "# 前置空白也算注释行");
            assertTrue(ConfigDiffEngine.summarize(ConfigDiffEngine.diff(
                    "a=1\n// slash 注释\nb=2", "a=1\nb=2", false, true)).identical(),
                    "// 起头也算注释行");
        }

        @Test
        void twoSidedCommentLinesPairAsEqualUnderSwitch() {
            // 两侧同为注释行：按归一后相等处理——注释文案漂移不算差异，但两侧原文都展示
            List<DiffLine> lines = ConfigDiffEngine.diff("# 旧注释\nc=1", "// 新注释\nc=1",
                    false, true);
            assertTrue(ConfigDiffEngine.summarize(lines).identical(),
                    "注释文案漂移在 ignoreComments 下不算差异");
            assertEquals("# 旧注释", lines.get(0).left, "展示文本仍是各自原文");
            assertEquals("// 新注释", lines.get(0).right);
        }

        @Test
        void commentSwitchAloneDoesNotSwallowRealValueDifferences() {
            // 开关不能过宽：ignoreComments 只豁免注释行，真实键值差异必须仍然报出
            Summary summary = ConfigDiffEngine.summarize(
                    ConfigDiffEngine.diff("a=1", "a=2", false, true));
            assertEquals(1, summary.changed, "真实键值差异不受 ignoreComments 影响");
        }

        // ── 跨环境 Data ID 归一化 ────────────────────────────────────────────────

        @Test
        void environmentPrefixIsStrippedForPairing() {
            assertEquals("order-service.properties",
                    ConfigDiffEngine.normalizeDataId("qa-order-service.properties", "qa"));
            assertEquals("order-service.properties",
                    ConfigDiffEngine.normalizeDataId("prd-order-service.properties", "prd"));
        }

        @Test
        void environmentSuffixIsStrippedForPairing() {
            assertEquals("order-service.properties",
                    ConfigDiffEngine.normalizeDataId("order-service-qa.properties", "qa"));
        }

        @Test
        void environmentInsideAWordIsNotStripped() {
            // "prd" 出现在单词中间不能误伤——否则会把不相关的文件配成一对
            assertEquals("spreadsheet.properties",
                    ConfigDiffEngine.normalizeDataId("spreadsheet.properties", "prd"));
            assertEquals("approval.properties",
                    ConfigDiffEngine.normalizeDataId("approval.properties", "prd"));
        }

        @Test
        void normalizedNamesStillDifferWhenTheRealNameDiffers() {
            // 归一化不能把两个不同的文件合并成一个
            assertNotEquals(
                    ConfigDiffEngine.normalizeDataId("qa-order.properties", "qa"),
                    ConfigDiffEngine.normalizeDataId("qa-pay.properties", "qa"));
        }

        @Test
        void missingEnvironmentLeavesDataIdUntouched() {
            assertEquals("order.properties", ConfigDiffEngine.normalizeDataId("order.properties", null));
            assertEquals("order.properties", ConfigDiffEngine.normalizeDataId("order.properties", "  "));
        }

        @Test
        void myersDiffHandlesLargeConfigFastWithoutQuadraticBlowup() {
            StringBuilder left = new StringBuilder();
            StringBuilder right = new StringBuilder();
            for (int i = 0; i < 3000; i++) {
                left.append("key.").append(i).append('=').append(i).append('\n');
                if (i == 1500) {
                    right.append("key.1500=CHANGED\n");
                } else {
                    right.append("key.").append(i).append('=').append(i).append('\n');
                }
            }
            long start = System.currentTimeMillis();
            List<DiffLine> lines = ConfigDiffEngine.diff(left.toString(), right.toString());
            long elapsed = System.currentTimeMillis() - start;

            Summary summary = ConfigDiffEngine.summarize(lines);
            assertEquals(1, summary.changed);
            assertEquals(0, summary.added);
            assertEquals(0, summary.removed);
            assertTrue(elapsed < 500, "3000 行配置单点 diff 应在 500ms 内完成，实际=" + elapsed + "ms");
        }

        @Test
        void structuredKeyDiffSupportsYamlAndJsonWithMaskedSecretComparison() {
            String leftYaml = "spring:\n  datasource:\n    url: jdbc:mysql://u:qa-pw@h:3306/db\n    password: p1\n"
                    + "  threads: 8\n  onlyLeft: abc\n";
            String rightYaml = "spring:\n  datasource:\n    url: jdbc:mysql://u:prd-pw@h:3306/db\n    password: p1\n"
                    + "  threads: 16\n  onlyRight: xyz\n";

            InfrastructureConfigDiffVO.KeyDiffVO yamlDiff =
                    ConfigDiffEngine.diffKeys("YAML", leftYaml, "YML", rightYaml);
            org.junit.jupiter.api.Assertions.assertNotNull(yamlDiff);
            assertEquals(1, yamlDiff.getSameCount(), "相同 password（p1==p1）归入 sameCount");
            assertEquals(1, yamlDiff.getOnlyInLeft().size());
            assertEquals("spring.onlyLeft", yamlDiff.getOnlyInLeft().get(0).getKey());
            assertEquals(1, yamlDiff.getOnlyInRight().size());
            assertEquals("spring.onlyRight", yamlDiff.getOnlyInRight().get(0).getKey());
            assertEquals(2, yamlDiff.getChanged().size());
            assertTrue(yamlDiff.getChanged().stream().anyMatch(item ->
                    "spring.datasource.url".equals(item.getKey())
                            && ConfigSecretMasker.MASK.equals(item.getLeftValue())
                            && ConfigSecretMasker.MASK.equals(item.getRightValue())
                            && item.isValueDiffMasked()));

            String leftJson = "{\"apiKey\":\"k-left\",\"pool\":{\"size\":10}}";
            String rightJson = "{\"apiKey\":\"k-right\",\"pool\":{\"size\":10}}";
            InfrastructureConfigDiffVO.KeyDiffVO jsonDiff =
                    ConfigDiffEngine.diffKeys("JSON", leftJson, "JSON", rightJson);
            org.junit.jupiter.api.Assertions.assertNotNull(jsonDiff);
            assertEquals(1, jsonDiff.getSameCount());
            assertEquals(1, jsonDiff.getChanged().size());
            assertEquals("apiKey", jsonDiff.getChanged().get(0).getKey());
            assertEquals(ConfigSecretMasker.MASK, jsonDiff.getChanged().get(0).getLeftValue());
            assertEquals(ConfigSecretMasker.MASK, jsonDiff.getChanged().get(0).getRightValue());
            assertTrue(jsonDiff.getChanged().get(0).isValueDiffMasked());
        }
    }

}
