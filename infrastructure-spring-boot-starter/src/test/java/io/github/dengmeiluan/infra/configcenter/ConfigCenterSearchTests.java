package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配置内容全文搜索（search-content，2026-11-20 REST 化下沉）的服务层行为锁：
 * 命中只回坐标+行号+前后 40 字符片段、密钥行（key 名**或整行**含标记词）只回坐标、
 * 大小写不敏感子串、单份失败计 errors 不连坐、扫描上限 500 份如实 scanLimited、
 * 命名空间缺省=可见全部。走真实 {@link DefaultInfrastructureConfigCenterService}
 * （default 方法 → {@link ConfigContentSearcher}），只 mock 数据面——编排与取数
 * 原语（listConfigs/getConfig 的可见性、白名单、脱敏守卫）全链真实。
 */
class ConfigCenterSearchTests {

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
        props.setNamespaces(Collections.singletonList(ns("n-qa")));
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(instances("qa"));
        service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client);
    }

    @Test
    void searchContentMatchesCoordinatesLineNumbersAndBoundedPreview() {
        givenCatalog("n-qa", Collections.singletonList(
                new NacosConfigMetadata("app.yaml", "DEFAULT_GROUP", "YAML")));
        givenContent("n-qa", "DEFAULT_GROUP", "app.yaml",
                "server.port=8080\n"
                        + "spring.datasource.url=jdbc:mysql://old-host:3306/orders\n"
                        + "app.name=orders-service");

        ConfigContentSearchResult result =
                service.searchContent("old-host", "n-qa", null);

        assertEquals(1, result.getScannedConfigs());
        assertEquals(1, result.getMatches().size());
        ConfigContentSearchResult.Match match = result.getMatches().get(0);
        assertEquals("n-qa", match.getNamespaceId());
        assertEquals("DEFAULT_GROUP", match.getGroup());
        assertEquals("app.yaml", match.getDataId());
        assertEquals(2, match.getLineNumber(), "命中行号从 1 起");
        assertFalse(match.isSecretLine());
        assertFalse(match.isMasked());
        assertTrue(match.getPreview().contains("old-host"), "片段必须含命中点");
        assertTrue(match.getPreview().length() <= "old-host".length() + 80,
                "片段=命中点前后各 40 字符，实际=" + match.getPreview());
        assertFalse(match.getPreview().contains("\n"), "片段是行内的，不带跨行内容");
        assertTrue(result.getErrors().isEmpty());
        assertFalse(result.isScanLimited());
        assertTrue(result.getDurationMs() >= 0);
    }

    @Test
    void searchContentRedactsSecretLinesToCoordinatesOnly() {
        // 显式关闭服务层全环境脱敏，专测 ConfigContentSearcher 自身的纵深密钥行防泄漏逻辑
        props.setMaskAllSecrets(false);
        givenCatalog("n-qa", Collections.singletonList(
                new NacosConfigMetadata("secret.yaml", "DEFAULT_GROUP", "YAML")));
        givenContent("n-qa", "DEFAULT_GROUP", "secret.yaml",
                "db.password=S3cret-Value-99\napp.name=orders");

        ConfigContentSearchResult result =
                service.searchContent("S3cret-Value-99", "n-qa", null);

        ConfigContentSearchResult.Match match = result.getMatches().get(0);
        assertTrue(match.isSecretLine(), "password 行命中只报坐标");
        assertNull(match.getPreview(), "密钥行绝不回片段（会流进模型上下文/审计）");
        assertEquals(1, match.getLineNumber(), "行号仍要给——定位靠它");

        // 大小写变体同样脱敏；冒号分隔（yaml）也按 key 判定
        givenContent("n-qa", "DEFAULT_GROUP", "secret.yaml",
                "auth:\n  apiToken: abc-findme-here\n");
        ConfigContentSearchResult second =
                service.searchContent("findme", "n-qa", null);
        assertTrue(second.getMatches().get(0).isSecretLine(),
                "token 命中行同样脱敏（不区分大小写）");
        assertNull(second.getMatches().get(0).getPreview());
    }

    @Test
    void searchContentRedactsInlinePasswordLinesToo() {
        // 显式关闭服务层全环境脱敏，专测 ConfigContentSearcher 自身的纵深密钥行防泄漏逻辑
        // key 名（url）不含密钥标记，但行内嵌 password=——40 字符片段窗口会把凭据带出，
        // 整行连坐（2026-11-20 G1 复核后的判定口径，与 MCP 面行为锁同源）
        props.setMaskAllSecrets(false);
        givenCatalog("n-qa", Collections.singletonList(
                new NacosConfigMetadata("a.properties", "DEFAULT_GROUP", "PROPERTIES")));
        givenContent("n-qa", "DEFAULT_GROUP", "a.properties",
                "url=mysql://h?user=u&password=inline-secret&db=app\n");

        ConfigContentSearchResult result = service.searchContent("mysql", "n-qa", null);

        assertTrue(result.getMatches().get(0).isSecretLine(),
                "行内嵌凭据的命中行必须只回坐标，实际=" + result.getMatches().get(0));
        assertNull(result.getMatches().get(0).getPreview());
    }

    @Test
    void searchContentIsCaseInsensitiveSubstringMatch() {
        givenCatalog("n-qa", Collections.singletonList(
                new NacosConfigMetadata("app.yaml", "DEFAULT_GROUP", "YAML")));
        givenContent("n-qa", "DEFAULT_GROUP", "app.yaml",
                "endpoint=http://OLD-Host:8080/api");

        ConfigContentSearchResult result = service.searchContent("old-host", "n-qa", null);

        assertEquals(1, result.getMatches().size(),
                "大小写不敏感：漏报比误报危险（改域名场景漏一份=事故）");
    }

    @Test
    void searchContentCountsPerItemErrorsWithoutGuiltyByAssociation() {
        // group=g1 收窄：目录请求带的是具体分组（不是全分组通配 *）
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"),
                eq("g1"), isNull(), eq(1), eq(200)))
                .thenReturn(page(Arrays.asList(
                        new NacosConfigMetadata("a.yaml", "g1", "YAML"),
                        new NacosConfigMetadata("broken.yaml", "g1", "YAML"),
                        new NacosConfigMetadata("c.yaml", "g1", "YAML")), 3));
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("g1"), org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(invocation -> {
                    String dataId = (String) invocation.getArgument(5);
                    if ("broken.yaml".equals(dataId)) {
                        throw new InfrastructureConfigCenterException(
                                InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
                    }
                    return "app.name=orders url=old-host";
                });

        ConfigContentSearchResult result = service.searchContent("old-host", "n-qa", "g1");

        assertEquals(1, result.getErrors().size());
        assertEquals("broken.yaml", result.getErrors().get(0).getDataId());
        assertEquals("CONFIG_NOT_FOUND", result.getErrors().get(0).getError(),
                "错误短码与 get-configs 逐项隔离同判例");
        assertEquals(2, result.getMatches().size(), "失败份不连坐其余命中");
    }

    @Test
    void searchContentCapsScanAtFiveHundredAndFlagsIt() {
        // 501 条候选（200+200+101 三页）：只扫前 500 份，scanLimited 如实标注
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"),
                anyString(), isNull(), anyInt(), anyInt()))
                .thenAnswer(invocation -> {
                    int pageNum = invocation.getArgument(6);
                    int from = (pageNum - 1) * 200;
                    int total = 501;
                    if (from >= total) {
                        return page(Collections.<NacosConfigMetadata>emptyList(), total);
                    }
                    int to = Math.min(from + 200, total);
                    List<NacosConfigMetadata> entries = new ArrayList<NacosConfigMetadata>();
                    for (int i = from; i < to; i++) {
                        entries.add(new NacosConfigMetadata("f" + i + ".yaml", "DEFAULT_GROUP", "YAML"));
                    }
                    return page(entries, total);
                });
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                anyString(), anyString())).thenReturn("app.name=nothing-to-see");

        ConfigContentSearchResult result = service.searchContent("old-host", "n-qa", null);

        verify(client, times(500)).readConfig(any(), anyString(), anyString(),
                eq("n-qa"), anyString(), anyString());
        assertEquals(500, result.getScannedConfigs());
        assertTrue(result.isScanLimited(), "候选超上限要如实标注（matches 不是全集口径）");
    }

    @Test
    void searchContentWalksAllVisibleNamespacesWhenOmitted() {
        props.setNamespaces(Arrays.asList(ns("n-qa"), ns("n-qa2")));
        when(client.browseConfigPage(any(), anyString(), anyString(), anyString(),
                anyString(), isNull(), anyInt(), anyInt()))
                .thenReturn(page(Collections.<NacosConfigMetadata>emptyList(), 0));

        service.searchContent("old-host", null, null);

        verify(client).browseConfigPage(any(), anyString(), anyString(), eq("n-qa"),
                eq("*"), isNull(), eq(1), eq(200));
        verify(client).browseConfigPage(any(), anyString(), anyString(), eq("n-qa2"),
                eq("*"), isNull(), eq(1), eq(200));
    }

    @Test
    void searchContentRejectsBlankKeyword() {
        assertThrows(IllegalArgumentException.class,
                () -> service.searchContent("   ", "n-qa", null));
    }

    // ── 替身 ──────────────────────────────────────────────────────────────

    private void givenCatalog(String namespaceId, List<NacosConfigMetadata> entries) {
        when(client.browseConfigPage(any(), anyString(), anyString(), eq(namespaceId),
                eq("*"), isNull(), eq(1), eq(200)))
                .thenReturn(page(entries, entries.size()));
    }

    private void givenContent(
            String namespaceId, String group, String dataId, String content) {
        when(client.readConfig(any(), anyString(), anyString(), eq(namespaceId),
                eq(group), eq(dataId))).thenReturn(content);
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

    private static InfrastructureConfigCenterProperties.Namespace ns(String namespaceId) {
        InfrastructureConfigCenterProperties.Namespace namespace =
                new InfrastructureConfigCenterProperties.Namespace();
        namespace.setNamespaceId(namespaceId);
        namespace.setNamespaceName(namespaceId);
        namespace.setEnvironment("qa");
        return namespace;
    }

    private static Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances(
            String environment) {
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        instance.setEnabled(true);
        instance.setEnvironment(environment);
        instance.setInstanceId("mse-1");
        instance.setRegionId("cn-hangzhou");
        instance.setServerAddress("mse-qa.example.com:8848");
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> map =
                new LinkedHashMap<String, InfrastructureModuleProperties.NacosDataPlaneInstance>();
        map.put(environment, instance);
        return map;
    }
}
