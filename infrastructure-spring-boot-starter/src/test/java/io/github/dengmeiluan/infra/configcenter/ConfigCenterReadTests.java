package io.github.dengmeiluan.infra.configcenter;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.model.NacosConfigHistoryItem;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryVO;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import static org.mockito.Mockito.verifyNoInteractions;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * ConfigCenterReadTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see ConfigCenterReadTest
 * @see ConfigCenterNamespaceResolutionTest
 * @see ConfigCenterPageSizeContractTest
 */
@Suite
@SelectClasses({ConfigCenterReadTests.ConfigCenterReadTest.class, ConfigCenterReadTests.ConfigCenterNamespaceResolutionTest.class, ConfigCenterReadTests.ConfigCenterPageSizeContractTest.class, ConfigCenterReadTests.ConfigCenterHistoryTest.class})
public final class ConfigCenterReadTests {
    private ConfigCenterReadTests() {
    }

    // ──── ConfigCenterReadTest ────

    static class ConfigCenterReadTest {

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
            props.setNamespaces(Collections.singletonList(ns()));
            InfrastructureModuleProperties module = new InfrastructureModuleProperties();
            module.setNacosDataPlaneInstances(instances());
            service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client);
        }

        @Test
        void everyDataIdOnTheServerIsListedEvenIfNoParserUnderstandsIt() {
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(), isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Collections.singletonList(
                            new NacosConfigMetadata("weird.bin", "DEFAULT_GROUP", "UNKNOWN"))));

            PageResult<InfrastructureConfigEntryVO> page =
                    service.listConfigs("n-qa", null, null, 1, 50);

            assertEquals(1, page.getRecords().size());
            assertEquals("weird.bin", page.getRecords().get(0).getDataId());
            assertNull(page.getRecords().get(0).getSizeBytes(), "未知大小必须是 null");
        }

        @Test
        void publicGroupIsFlaggedSoThePageCanLabelVisibility() {
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(), isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Arrays.asList(
                            new NacosConfigMetadata("a.properties", "DEFAULT_GROUP", "PROPERTIES"),
                            new NacosConfigMetadata("b.properties", "ORDER_GROUP", "PROPERTIES"))));

            List<InfrastructureConfigEntryVO> records =
                    service.listConfigs("n-qa", null, null, 1, 50).getRecords();

            assertTrue(records.get(0).isPublicGroup());
            assertFalse(records.get(1).isPublicGroup());
        }

        @Test
        void keywordIsPushedDownToTheDataPlaneInsteadOfFilteringAfterPaging() {
            // 2026-11-13 审查修复：keyword 曾在「取页后」在内存里过滤，导致
            // 「第一页没有但后面有」的命中项永远看不到。现在必须下推给数据面。
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(),
                    eq("ORDER"), anyInt(), anyInt()))
                    .thenReturn(page(Collections.singletonList(
                            new NacosConfigMetadata("order-service.properties", "DEFAULT_GROUP", "PROPERTIES"))));

            List<InfrastructureConfigEntryVO> records =
                    service.listConfigs("n-qa", null, "ORDER", 1, 50).getRecords();

            assertEquals(1, records.size());
            assertEquals("order-service.properties", records.get(0).getDataId());
            org.mockito.Mockito.verify(client).browseConfigPage(any(), anyString(), anyString(),
                    eq("n-qa"), anyString(), eq("ORDER"), anyInt(), anyInt());
        }

        @Test
        void groupsWhitelistHidesNonListedGroupsFromTheList() {
            // README 承诺「groups 可限制可见分组」——这条必须真的生效（此前是死代码）
            props.setGroups(Collections.singletonList("DEFAULT_GROUP"));
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(), isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Arrays.asList(
                            new NacosConfigMetadata("a.properties", "DEFAULT_GROUP", "PROPERTIES"),
                            new NacosConfigMetadata("b.properties", "ORDER_GROUP", "PROPERTIES"))));

            List<InfrastructureConfigEntryVO> records =
                    service.listConfigs("n-qa", null, null, 1, 50).getRecords();

            assertEquals(1, records.size());
            assertEquals("DEFAULT_GROUP", records.get(0).getGroup());
        }

        // ──── 跨命名空间分组索引（2026-11-18 新增 /config-center/groups）────

        @Test
        void groupIndexAggregatesCountsAndReportsFreshness() {
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(),
                    isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Arrays.asList(
                            new NacosConfigMetadata("a.properties", "GROUP_A", "PROPERTIES"),
                            new NacosConfigMetadata("b.properties", "GROUP_A", "PROPERTIES"),
                            new NacosConfigMetadata("c.properties", "GROUP_B", "PROPERTIES"))));

            List<InfrastructureConfigGroupVO> groups = service.listGroups(null);

            assertEquals(2, groups.size());
            assertEquals("GROUP_A", groups.get(0).getGroup());
            assertEquals(2, groups.get(0).getConfigCount());
            assertEquals("GROUP_B", groups.get(1).getGroup());
            assertEquals(1, groups.get(1).getConfigCount());
            assertTrue(groups.get(0).getStaleAfterMillis() >= 0, "索引必须自报新鲜度，不能假装实时");
            assertEquals("n-qa", groups.get(0).getNamespaceId());
        }

        @Test
        void groupIndexKeywordIsCaseInsensitiveSubstringMatch() {
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(),
                    isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Arrays.asList(
                            new NacosConfigMetadata("a.properties", "ORDER_GROUP", "PROPERTIES"),
                            new NacosConfigMetadata("b.properties", "USER_GROUP", "PROPERTIES"))));

            List<InfrastructureConfigGroupVO> hits = service.listGroups("order");

            assertEquals(1, hits.size());
            assertEquals("ORDER_GROUP", hits.get(0).getGroup());
        }

        @Test
        void groupIndexIsCachedWithinTtlSoRepeatedSearchesDoNotTouchTheDataPlane() {
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(),
                    isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Collections.singletonList(
                            new NacosConfigMetadata("a.properties", "GROUP_A", "PROPERTIES"))));

            service.listGroups(null);
            service.listGroups("group");
            service.listGroups("GROUP");

            org.mockito.Mockito.verify(client, org.mockito.Mockito.times(1))
                    .browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(),
                            isNull(), anyInt(), anyInt());
        }

        @Test
        void groupIndexParallelPagingAggregatesMultiPageNamespaceCleanly() {
            java.util.List<NacosConfigMetadata> page1Items = new java.util.ArrayList<NacosConfigMetadata>();
            for (int i = 0; i < 200; i++) {
                page1Items.add(new NacosConfigMetadata("p1-" + i + ".properties",
                        i % 2 == 0 ? "GROUP_A" : "GROUP_B", "PROPERTIES"));
            }
            java.util.List<NacosConfigMetadata> page2Items = Arrays.asList(
                    new NacosConfigMetadata("p2-1.properties", "GROUP_A", "PROPERTIES"),
                    new NacosConfigMetadata("p2-2.properties", "GROUP_C", "PROPERTIES"));
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(),
                    isNull(), eq(1), eq(200)))
                    .thenReturn(page(page1Items, 202L));
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(),
                    isNull(), eq(2), eq(200)))
                    .thenReturn(page(page2Items, 202L));

            List<InfrastructureConfigGroupVO> groups = service.listGroups(null, true);

            assertEquals(3, groups.size());
            assertEquals("GROUP_A", groups.get(0).getGroup());
            assertEquals(101, groups.get(0).getConfigCount());
            assertEquals("GROUP_B", groups.get(1).getGroup());
            assertEquals(100, groups.get(1).getConfigCount());
            assertEquals("GROUP_C", groups.get(2).getGroup());
            assertEquals(1, groups.get(2).getConfigCount());
        }

        @Test
        void groupIndexRespectsGroupWhitelist() {
            props.setGroups(Collections.singletonList("DEFAULT_GROUP"));
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(),
                    isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Arrays.asList(
                            new NacosConfigMetadata("a.properties", "DEFAULT_GROUP", "PROPERTIES"),
                            new NacosConfigMetadata("b.properties", "ORDER_GROUP", "PROPERTIES"))));

            List<InfrastructureConfigGroupVO> groups = service.listGroups(null);

            assertEquals(1, groups.size());
            assertEquals("DEFAULT_GROUP", groups.get(0).getGroup());
        }

        @Test
        void groupsWhitelistAlsoBlocksReadingContentOfHiddenGroups() {
            props.setGroups(Collections.singletonList("DEFAULT_GROUP"));

            InfrastructureConfigCenterException ex = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.getConfig("n-qa", "ORDER_GROUP", "secret.properties"));
            assertEquals("CONFIG_NOT_FOUND", ex.getCode());
        }

        @Test
        void oversizedContentIsTruncatedAndSaysSo() {
            char[] big = new char[600 * 1024];
            Arrays.fill(big, 'x');
            when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                    eq("DEFAULT_GROUP"), eq("big.yml"))).thenReturn(new String(big));

            InfrastructureConfigContentVO vo = service.getConfig("n-qa", "DEFAULT_GROUP", "big.yml");

            assertTrue(vo.isTruncated());
            assertEquals(512 * 1024, vo.getContent().length());
            assertEquals(600 * 1024, vo.getSizeBytes());
        }

        @Test
        void smallContentIsReturnedWholeAndNotMarkedTruncated() {
            when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                    eq("DEFAULT_GROUP"), eq("a.properties"))).thenReturn("k=v");

            InfrastructureConfigContentVO vo = service.getConfig("n-qa", "DEFAULT_GROUP", "a.properties");

            assertFalse(vo.isTruncated());
            assertEquals("k=v", vo.getContent());
            assertEquals("PROPERTIES", vo.getFormat());
        }

        @Test
        void dataPlaneTimeoutSurfacesAsTimeoutNotEmptyList() {
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(), isNull(), anyInt(), anyInt()))
                    .thenThrow(new RuntimeException("Read timed out"));

            InfrastructureConfigCenterException ex = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.listConfigs("n-qa", null, null, 1, 50));

            assertEquals(InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT, ex.getErrorCode());
        }

        @Test
        void missingConfigSurfacesAsConfigNotFound() {
            when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                    eq("DEFAULT_GROUP"), eq("gone.properties"))).thenReturn(null);

            InfrastructureConfigCenterException ex = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.getConfig("n-qa", "DEFAULT_GROUP", "gone.properties"));

            assertEquals("CONFIG_NOT_FOUND", ex.getCode());
        }

        @Test
        void pageSizeIsClampedAndInvalidPageFallsBackToFirst() {
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(), isNull(), eq(1), eq(200)))
                    .thenReturn(page(Collections.<NacosConfigMetadata>emptyList()));

            service.listConfigs("n-qa", null, null, 0, 9999);
            org.mockito.Mockito.verify(client).browseConfigPage(any(), anyString(), anyString(),
                    eq("n-qa"), anyString(), isNull(), eq(1), eq(200));
            // 连接语义的方法不得被配置中心调用——它与浏览语义的检索词/过筛规则不同
            org.mockito.Mockito.verify(client, org.mockito.Mockito.never())
                    .listConfigs(any(), anyString(), anyString(), eq("n-qa"), isNull(), anyInt(), anyInt());
        }

        @Test
        void totalComesFromTheDataPlaneInsteadOfThePageLength() {
            // 数据面声明 137 条、本页只回 2 条：total 必须是 137，否则调用方会在第一页就停
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(),
                    isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Arrays.asList(
                            new NacosConfigMetadata("a.properties", "DEFAULT_GROUP", "PROPERTIES"),
                            new NacosConfigMetadata("b.properties", "DEFAULT_GROUP", "PROPERTIES")), 137L));

            PageResult<InfrastructureConfigEntryVO> result =
                    service.listConfigs("n-qa", null, null, 1, 2);

            assertEquals(137L, result.getTotal(), "total 必须是数据面的真实总数，不是本页长度");
            assertTrue(result.isTotalReliable(), "数据面给了总数 → totalReliable=true");
            assertEquals(2, result.getRecords().size());
        }

        @Test
        void missingTotalFallsBackToPageLengthButSaysItIsUnreliable() {
            // 数据面没给 totalCount：回退本页长度，但必须显式标记不可信
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(),
                    isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Collections.singletonList(
                            new NacosConfigMetadata("a.properties", "DEFAULT_GROUP", "PROPERTIES")), -1L));

            PageResult<InfrastructureConfigEntryVO> result =
                    service.listConfigs("n-qa", null, null, 1, 50);

            assertEquals(1L, result.getTotal());
            assertFalse(result.isTotalReliable(), "数据面没给总数 → 必须标记不可信，不得冒充真值");
        }

        private static InfrastructureConfigCenterProperties.Namespace ns() {
            InfrastructureConfigCenterProperties.Namespace namespace =
                    new InfrastructureConfigCenterProperties.Namespace();
            namespace.setNamespaceId("n-qa");
            namespace.setNamespaceName("qa");
            namespace.setEnvironment("qa");
            return namespace;
        }

        private static Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances() {
            InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            instance.setEnabled(true);
            instance.setEnvironment("qa");
            instance.setInstanceId("mse-1");
            instance.setRegionId("cn-hangzhou");
            instance.setServerAddress("mse-qa.example.com:8848");
            Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> map = new LinkedHashMap<>();
            map.put("default", instance);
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


    // ──── ConfigCenterNamespaceResolutionTest ────

    static class ConfigCenterNamespaceResolutionTest {

        private MseNacosGateway gateway;
        private NacosDataPlaneClient client;
        private InfrastructureConfigCenterProperties props;
        private InfrastructureModuleProperties module;
        private DefaultInfrastructureConfigCenterService service;

        @BeforeEach
        void setUp() {
            gateway = mock(MseNacosGateway.class);
            client = mock(NacosDataPlaneClient.class);
            props = new InfrastructureConfigCenterProperties();
            module = new InfrastructureModuleProperties();
            module.setNacosDataPlaneInstances(singleInstance("qa", "mse-1", "cn-hangzhou"));
            service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client);
        }

        @Test
        void registeredScopeOnlyReturnsRegisteredNamespaces() {
            props.setEnabled(true);
            props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
            props.setNamespaces(Collections.singletonList(ns("n-qa", "qa", "qa")));

            List<InfrastructureConfigNamespaceVO> result = service.listNamespaces();

            assertEquals(1, result.size());
            assertEquals("n-qa", result.get(0).getNamespaceId());
            assertEquals("REGISTERED", result.get(0).getScope());
            verifyNoInteractions(gateway);
        }

        @Test
        void allScopeDiscoversFromGatewayAndMarksResponseAsAll() {
            props.setEnabled(true);
            props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.ALL);
            when(gateway.listNamespaces(any(), anyString(), anyString()))
                    .thenReturn(Arrays.asList(new MseNamespace("n1", "qa"), new MseNamespace("n2", "prd")));

            List<InfrastructureConfigNamespaceVO> result = service.listNamespaces();

            assertEquals(2, result.size());
            assertEquals("ALL", result.get(0).getScope());
            assertEquals("n1", result.get(0).getNamespaceId());
            assertEquals("n2", result.get(1).getNamespaceId());

            // 60s 短缓存：重复调用 listNamespaces 不应重复打 MSE OpenAPI
            List<InfrastructureConfigNamespaceVO> second = service.listNamespaces();
            assertEquals(2, second.size());
            verify(gateway, org.mockito.Mockito.times(1)).listNamespaces(any(), anyString(), anyString());
        }

        @Test
        void configCountsFillRealTotalsAndKeepUnknownAsMinusOne() {
            props.setEnabled(true);
            props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
            props.setNamespaces(Arrays.asList(ns("n-qa", "qa", "qa"), ns("n-prd", "prd", "prd")));
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), anyString(), isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Collections.<NacosConfigMetadata>emptyList(), 23));
            when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-prd"), anyString(), isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Collections.<NacosConfigMetadata>emptyList(), -1));

            java.util.Map<String, Integer> counts = service.configCounts();

            assertEquals(Integer.valueOf(23), counts.get("n-qa"));
            // 数据面没给总数时保持 -1（未知），绝不伪造成 0 条。
            assertEquals(Integer.valueOf(-1), counts.get("n-prd"));
        }

        @Test
        void refreshFlagBypassesCountCacheWhileNormalReadReusesIt() {
            // 2026-11-24「配置中心刷新不出最新结果」回归：条数有 60s 缓存，
            // 页面刷新按钮走 refresh=true 必须穿透；普通读继续吃缓存。
            props.setEnabled(true);
            props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
            props.setNamespaces(Collections.singletonList(ns("n-qa", "qa", "qa")));
            when(client.browseConfigPage(any(), anyString(), anyString(),
                    eq("n-qa"), anyString(), isNull(), anyInt(), anyInt()))
                    .thenReturn(page(Collections.<NacosConfigMetadata>emptyList(), 23),
                            page(Collections.<NacosConfigMetadata>emptyList(), 24));

            assertEquals(Integer.valueOf(23), service.configCounts().get("n-qa"));
            assertEquals(Integer.valueOf(23), service.configCounts().get("n-qa"));
            org.mockito.Mockito.verify(client, org.mockito.Mockito.times(1))
                    .browseConfigPage(any(), anyString(), anyString(),
                            eq("n-qa"), anyString(), isNull(), anyInt(), anyInt());

            assertEquals(Integer.valueOf(24), service.configCounts(true).get("n-qa"));
            org.mockito.Mockito.verify(client, org.mockito.Mockito.times(2))
                    .browseConfigPage(any(), anyString(), anyString(),
                            eq("n-qa"), anyString(), isNull(), anyInt(), anyInt());
        }

        @Test
        void unregisteredNamespaceIdIsRejectedWithNamespaceNotVisible() {
            props.setEnabled(true);
            props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
            props.setNamespaces(Collections.singletonList(ns("n-qa", "qa", "qa")));

            InfrastructureConfigCenterException ex = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.listConfigs("n-not-registered", null, null, 1, 50));
            assertEquals("NAMESPACE_NOT_VISIBLE", ex.getCode());
            verifyNoInteractions(client);
        }

        @Test
        void blankNamespaceIdIsAlsoNotVisible() {
            props.setEnabled(true);
            props.setNamespaces(Collections.singletonList(ns("n-qa", "qa", "qa")));
            InfrastructureConfigCenterException ex = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.getConfig("  ", null, "a.properties"));
            assertEquals("NAMESPACE_NOT_VISIBLE", ex.getCode());
        }

        private static InfrastructureConfigCenterProperties.Namespace ns(
                String id, String name, String environment) {
            InfrastructureConfigCenterProperties.Namespace namespace =
                    new InfrastructureConfigCenterProperties.Namespace();
            namespace.setNamespaceId(id);
            namespace.setNamespaceName(name);
            namespace.setEnvironment(environment);
            return namespace;
        }

        /** 测试替身：把「条目列表」包成一页（totalCount 由调用方给，模拟数据面 total）。 */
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

        private static Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> singleInstance(
                String environment, String instanceId, String regionId) {
            InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            instance.setEnabled(true);
            instance.setEnvironment(environment);
            instance.setInstanceId(instanceId);
            instance.setRegionId(regionId);
            instance.setServerAddress("mse-qa.example.com:8848");
            Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> map =
                    new LinkedHashMap<>();
            map.put("default", instance);
            return map;
        }
    }


    // ──── ConfigCenterPageSizeContractTest ────

    /**
     * 上限一致性护栏（2026-11-13 审查事故的回归锁）。
     *
     * <p><b>事故形态</b>：service 认为单页上限 200、client 硬上限 100，页面按 service 的
     * 上限发 200 —— client 每次都抛，列表永远加载不出来。它不表现为「某个值错了」，
     * 而表现为<b>两个模块各自定义同一件事、谁也管不到谁</b>。
     *
     * <p>本测试直接读生产常量的值，把这条缝钉死：谁把任一侧的上限改小到另一侧之下，
     * 这里立刻红。这不是「测实现细节」，是测一条跨模块契约。
     */
    static class ConfigCenterPageSizeContractTest {

        private static int constantOf(Class<?> owner, String name) {
            try {
                Field field = owner.getDeclaredField(name);
                field.setAccessible(true);
                return field.getInt(null);
            } catch (ReflectiveOperationException ex) {
                throw new AssertionError("找不到常量 " + owner.getSimpleName() + "." + name
                        + "——上限契约失去锚点，请同步本测试", ex);
            }
        }

        @Test
        void serviceLimitNeverExceedsTheBrowsingChannelLimit() {
            int serviceLimit = constantOf(DefaultInfrastructureConfigCenterService.class, "MAX_PAGE_SIZE");
            int channelLimit = constantOf(
                    io.github.dengmeiluan.infra.core.DefaultInfrastructureNacosDataPlaneClient.class, "BROWSER_MAX_PAGE_SIZE");

            assertTrue(serviceLimit <= channelLimit,
                    "service 允许的页长(" + serviceLimit + ") 超过浏览通道上限(" + channelLimit
                            + ")——页面按 service 上限请求会被 client 硬拒绝，列表永远加载不出来");
        }

        @Test
        void everyLimitIsPositiveAndTheDefaultFitsUnderIt() {
            int serviceLimit = constantOf(DefaultInfrastructureConfigCenterService.class, "MAX_PAGE_SIZE");
            int defaultSize = constantOf(DefaultInfrastructureConfigCenterService.class, "DEFAULT_PAGE_SIZE");

            assertTrue(serviceLimit > 0);
            assertTrue(defaultSize > 0);
            assertTrue(defaultSize <= serviceLimit,
                    "默认页长(" + defaultSize + ") 超过 service 上限(" + serviceLimit + ")");
        }

        @Test
        void configCenterGoesThroughBrowsingSemanticsNotConnectionSemantics() throws Exception {
            // 上轮 Critical 的根因：配置中心误用连接语义（*_conn.* 硬过滤）。
            // 这条钉死「它调的是浏览方法」，而不只是「结果对」。
            Method browse = NacosDataPlaneClient.class.getMethod("browseConfigs",
                    io.github.dengmeiluan.infra.security.AliyunCredentialDomain.class,
                    String.class, String.class, String.class, String.class, String.class,
                    int.class, int.class);
            Method read = NacosDataPlaneClient.class.getMethod("readConfig",
                    io.github.dengmeiluan.infra.security.AliyunCredentialDomain.class,
                    String.class, String.class, String.class, String.class, String.class);
            assertTrue(browse.getDeclaringClass() == NacosDataPlaneClient.class);
            assertTrue(read.getDeclaringClass() == NacosDataPlaneClient.class);
            // 服务契约的方法集不在此处钉死（加 diff 是合法的功能扩展）；
            // 真正要钉的是「这三个方法存在」，见下方断言。
            assertTrue(java.util.Arrays.stream(
                            InfrastructureConfigCenterService.class.getDeclaredMethods())
                            .anyMatch(method -> "listNamespaces".equals(method.getName())));
            assertTrue(java.util.Arrays.stream(
                            InfrastructureConfigCenterService.class.getDeclaredMethods())
                            .anyMatch(method -> "listConfigs".equals(method.getName())));
            assertTrue(java.util.Arrays.stream(
                            InfrastructureConfigCenterService.class.getDeclaredMethods())
                            .anyMatch(method -> "getConfig".equals(method.getName())));
        }
    }

    // ──── ConfigCenterHistoryTest ────

    /**
     * 配置历史（2026-11-20，Nacos v1 history 端点）：透传、诚实降级（HISTORY_NOT_AVAILABLE
     * 原样上抛）与生产脱敏链（与 getConfig 同一条 ConfigSecretMasker 链——历史版本里的
     * 旧口令同样是凭据）。
     */
    static class ConfigCenterHistoryTest {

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
            props.setNamespaces(Collections.singletonList(ns()));
            InfrastructureModuleProperties module = new InfrastructureModuleProperties();
            module.setNacosDataPlaneInstances(instances());
            service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client);
        }

        @Test
        void listHistoryResolvesNamespaceAndPassesCoordinatesThrough() {
            when(client.listConfigHistoryPage(any(), anyString(), anyString(), eq("n-qa"),
                    eq("DEFAULT_GROUP"), eq("app.properties"), eq(1), eq(10)))
                    .thenReturn(historyPage(Arrays.asList(
                            new NacosConfigHistoryItem(4021L, "2026-11-19 10:15:30", "a1b2c3"),
                            new NacosConfigHistoryItem(4018L, "2026-11-18 09:00:00", "d4e5f6")),
                            2L, 1));

            InfrastructureConfigHistoryVO vo =
                    service.listHistory("n-qa", null, "app.properties", 1, 10);

            assertTrue(vo.isAvailable());
            assertEquals(2, vo.getRecords().size());
            assertEquals(4021L, vo.getRecords().get(0).getNid());
            assertEquals("a1b2c3", vo.getRecords().get(0).getMd5());
            assertEquals(2L, vo.getTotalCount());
            assertEquals(Integer.valueOf(1), vo.getTotalPages());
            // 空分组归一为 DEFAULT_GROUP（与 getConfig 同口径）
            verify(client).listConfigHistoryPage(any(), anyString(), anyString(), eq("n-qa"),
                    eq("DEFAULT_GROUP"), eq("app.properties"), eq(1), eq(10));
        }

        @Test
        void listHistoryKeepsUnprovidedTotalsHonest() {
            when(client.listConfigHistoryPage(any(), anyString(), anyString(), eq("n-qa"),
                    anyString(), anyString(), anyInt(), anyInt()))
                    .thenReturn(historyPage(Collections.<NacosConfigHistoryItem>emptyList(), -1L, -1));

            InfrastructureConfigHistoryVO vo =
                    service.listHistory("n-qa", "DEFAULT_GROUP", "app.properties", 1, 10);

            // -1 / null 是「数据面没给」，不得被读成 0 / 1
            assertEquals(-1L, vo.getTotalCount());
            assertNull(vo.getTotalPages());
        }

        @Test
        void listHistoryPassesOperatorFieldsThroughWithNullsHonest() {
            // 2026-11-20 操作人三件：审计定位「这次改动谁做的、从哪台机器」；
            // 有值透传、缺失保留 null（没记录≠匿名），不伪造占位值
            when(client.listConfigHistoryPage(any(), anyString(), anyString(), eq("n-qa"),
                    eq("DEFAULT_GROUP"), eq("app.properties"), eq(1), eq(10)))
                    .thenReturn(historyPage(Arrays.asList(
                            new NacosConfigHistoryItem(4021L, "2026-11-19 10:15:30", "a1b2c3",
                                    "deploy-bot", "10.0.0.9", "U"),
                            new NacosConfigHistoryItem(4018L, "2026-11-18 09:00:00", "d4e5f6")),
                            2L, 1));

            InfrastructureConfigHistoryVO vo =
                    service.listHistory("n-qa", null, "app.properties", 1, 10);

            assertEquals("deploy-bot", vo.getRecords().get(0).getSrcUser());
            assertEquals("10.0.0.9", vo.getRecords().get(0).getSrcIp());
            assertEquals("U", vo.getRecords().get(0).getOpType(), "操作类型短码原样透传不翻译");
            assertNull(vo.getRecords().get(1).getSrcUser(),
                    "数据面没回填就是 null——不是「匿名」也不是空串");
        }

        @Test
        void listHistoryPropagatesHistoryNotAvailableInsteadOfEmptyList() {
            when(client.listConfigHistoryPage(any(), anyString(), anyString(), eq("n-qa"),
                    anyString(), anyString(), anyInt(), anyInt()))
                    .thenThrow(new InfrastructureConfigCenterException(
                            InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE));

            InfrastructureConfigCenterException exception = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.listHistory("n-qa", "DEFAULT_GROUP", "app.properties", 1, 10));

            assertEquals(InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE,
                    exception.getErrorCode());
        }

        @Test
        void invisibleNamespaceIsRejectedBeforeTouchingTheDataPlane() {
            InfrastructureConfigCenterException exception = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.listHistory("n-unknown", "DEFAULT_GROUP", "app.properties", 1, 10));

            assertEquals(InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE,
                    exception.getErrorCode());
            verifyNoInteractions(client);
        }

        @Test
        void getHistoryContentMasksProductionSecretsLikeGetConfig() {
            setUpProductionNamespace();
            when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-prd"),
                    eq("DEFAULT_GROUP"), eq("app.properties"), eq(4021L)))
                    .thenReturn("db.user=readonly\npassword=old-production-secret\n");

            InfrastructureConfigHistoryContentVO vo =
                    service.getHistoryContent("n-prd", null, "app.properties", 4021L);

            assertTrue(vo.isMasked(), "生产命名空间的历史原文必须脱敏");
            assertTrue(vo.getContent().contains("******"), "密钥值应被打码");
            assertFalse(vo.getContent().contains("old-production-secret"),
                    "历史版本里的旧口令同样是凭据，不得外泄");
            assertTrue(vo.getContent().contains("db.user=readonly"), "非密钥行保持原样");
        }

        @Test
        void getHistoryContentKeepsQaRawByDefaultAndMasksWhenMaskAllSecretsEnabled() {
            when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                    eq("DEFAULT_GROUP"), eq("app.properties"), eq(4021L)))
                    .thenReturn("password=qa-only-secret\n");

            // 2026-12-08（2.0.446）：默认仅生产脱敏（maskAllSecrets=false），qa 历史原文保持不脱敏
            InfrastructureConfigHistoryContentVO defaultRaw =
                    service.getHistoryContent("n-qa", null, "app.properties", 4021L);
            assertFalse(defaultRaw.isMasked(), "默认 maskAllSecrets=false 时非生产历史原文不脱敏");
            assertTrue(defaultRaw.getContent().contains("qa-only-secret"));

            // 显式开启 maskAllSecrets=true 时 qa 历史原文同样打码
            props.setMaskAllSecrets(true);
            InfrastructureConfigHistoryContentVO maskedWhenEnabled =
                    service.getHistoryContent("n-qa", null, "app.properties", 4021L);
            assertTrue(maskedWhenEnabled.isMasked(), "显式开启 maskAllSecrets=true 时 qa 历史原文必须打码");
            assertFalse(maskedWhenEnabled.getContent().contains("qa-only-secret"));
        }

        @Test
        void getHistoryContentPropagatesHistoryNotAvailable() {
            when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                    anyString(), anyString(), anyLong()))
                    .thenThrow(new InfrastructureConfigCenterException(
                            InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE));

            InfrastructureConfigCenterException exception = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.getHistoryContent("n-qa", "DEFAULT_GROUP", "app.properties", 4021L));

            assertEquals(InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE,
                    exception.getErrorCode());
        }

        private void setUpProductionNamespace() {
            props.setNamespaces(Collections.singletonList(newNs("n-prd", "prod")));
            InfrastructureModuleProperties module = new InfrastructureModuleProperties();
            module.setNacosDataPlaneInstances(newInstances("prod"));
            service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client);
        }

        private static InfrastructureConfigCenterProperties.Namespace ns() {
            return newNs("n-qa", "qa");
        }

        private static InfrastructureConfigCenterProperties.Namespace newNs(
                String namespaceId, String environment) {
            InfrastructureConfigCenterProperties.Namespace namespace =
                    new InfrastructureConfigCenterProperties.Namespace();
            namespace.setNamespaceId(namespaceId);
            namespace.setNamespaceName(environment);
            namespace.setEnvironment(environment);
            return namespace;
        }

        private static Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances() {
            return newInstances("qa");
        }

        private static Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> newInstances(
                String environment) {
            InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            instance.setEnabled(true);
            instance.setEnvironment(environment);
            instance.setInstanceId("mse-1");
            instance.setRegionId("cn-hangzhou");
            instance.setServerAddress("mse-" + environment + ".example.com:8848");
            Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> map = new LinkedHashMap<>();
            map.put(environment, instance);
            return map;
        }

        private static NacosDataPlaneClient.ConfigHistoryPage historyPage(
                final List<NacosConfigHistoryItem> items, final long totalCount,
                final int pagesAvailable) {
            return new NacosDataPlaneClient.ConfigHistoryPage() {
                @Override
                public List<NacosConfigHistoryItem> getItems() {
                    return items;
                }

                @Override
                public long getTotalCount() {
                    return totalCount;
                }

                @Override
                public int getPagesAvailable() {
                    return pagesAvailable;
                }
            };
        }
    }

}
