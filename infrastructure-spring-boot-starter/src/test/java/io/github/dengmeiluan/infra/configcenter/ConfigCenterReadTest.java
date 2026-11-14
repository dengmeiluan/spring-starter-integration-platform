package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConfigCenterReadTest {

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
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), isNull(), isNull(), anyInt(), anyInt()))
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
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), isNull(), isNull(), anyInt(), anyInt()))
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
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), isNull(),
                eq("ORDER"), anyInt(), anyInt()))
                .thenReturn(page(Collections.singletonList(
                        new NacosConfigMetadata("order-service.properties", "DEFAULT_GROUP", "PROPERTIES"))));

        List<InfrastructureConfigEntryVO> records =
                service.listConfigs("n-qa", null, "ORDER", 1, 50).getRecords();

        assertEquals(1, records.size());
        assertEquals("order-service.properties", records.get(0).getDataId());
        org.mockito.Mockito.verify(client).browseConfigPage(any(), anyString(), anyString(),
                eq("n-qa"), isNull(), eq("ORDER"), anyInt(), anyInt());
    }

    @Test
    void groupsWhitelistHidesNonListedGroupsFromTheList() {
        // README 承诺「groups 可限制可见分组」——这条必须真的生效（此前是死代码）
        props.setGroups(Collections.singletonList("DEFAULT_GROUP"));
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), isNull(), isNull(), anyInt(), anyInt()))
                .thenReturn(page(Arrays.asList(
                        new NacosConfigMetadata("a.properties", "DEFAULT_GROUP", "PROPERTIES"),
                        new NacosConfigMetadata("b.properties", "ORDER_GROUP", "PROPERTIES"))));

        List<InfrastructureConfigEntryVO> records =
                service.listConfigs("n-qa", null, null, 1, 50).getRecords();

        assertEquals(1, records.size());
        assertEquals("DEFAULT_GROUP", records.get(0).getGroup());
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
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), isNull(), isNull(), anyInt(), anyInt()))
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
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), isNull(), isNull(), eq(1), eq(200)))
                .thenReturn(page(Collections.<NacosConfigMetadata>emptyList()));

        service.listConfigs("n-qa", null, null, 0, 9999);
        org.mockito.Mockito.verify(client).browseConfigPage(any(), anyString(), anyString(),
                eq("n-qa"), isNull(), isNull(), eq(1), eq(200));
        // 连接语义的方法不得被配置中心调用——它与浏览语义的检索词/过筛规则不同
        org.mockito.Mockito.verify(client, org.mockito.Mockito.never())
                .listConfigs(any(), anyString(), anyString(), eq("n-qa"), isNull(), anyInt(), anyInt());
    }

    @Test
    void totalComesFromTheDataPlaneInsteadOfThePageLength() {
        // 数据面声明 137 条、本页只回 2 条：total 必须是 137，否则调用方会在第一页就停
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), isNull(),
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
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"), isNull(),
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
