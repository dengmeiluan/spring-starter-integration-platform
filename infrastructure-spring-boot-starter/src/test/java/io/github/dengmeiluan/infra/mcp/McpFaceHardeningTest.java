package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.mcp.audit.InMemoryMcpCallAuditStore;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAudit;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-11-20 G1/G6/协议净化/审计 SCOPE 的红绿测试（工蚁 W-FACE）。
 *
 * <p>四组断言分别钉住：
 * <ol>
 *   <li><b>G1 密码旁路封堵</b>：服务层只对**生产命名空间**脱敏（2026-11-17 起的口径），
 *       非生产 {@code *_conn.properties} 的 {@code passwd=} 明文会原样出参——受限凭据档
 *       （{@link McpCredentialScope} 非 full）的 key 只要带 {@code infra:config:view} 就能
 *       读到。铁令「密码永不透出 MCP 面」落成纪律：**受限口径视一切命名空间按生产纪律**，
 *       工具面与资源面的配置内容出参一律过 {@code ConfigSecretMasker}（幂等：已打码的
 *       生产内容重复施加零变化）；full 档行为零变化（联调看真值是既定取舍）。
 *       2026-11-21 P0 深化：脱敏档位=key 的 credentialScope——meta 档连接坐标
 *       （host/port/url）也遮蔽，endpoint 档加打账号键，配置面不再旁路连接面裁剪。</li>
 *   <li><b>G6 口径回显补齐</b>：资源面 connections payload / 单连接资源与工具面
 *       infra_session 都要回显 credentialScope——agent 看到 endpointSummary=null 无法
 *       区分「无权看」与「没有」，回显口径是消歧的唯一手段。</li>
 *   <li><b>requestId 顶层去污染</b>：JSON-RPC 2.0 响应顶层只认 jsonrpc/id/result|error，
 *       非标键 requestId 让严格客户端（zcode 等 http transport）按 unrecognized key 拒收
 *       （实测 86 次连接失败全灭）。id 追踪走 X-Request-Id 响应头与审计。</li>
 *   <li><b>审计 SCOPE 快照</b>：McpCallAudit 的 credentialScope 列接通实时快照——
 *       受限档事故排查时「这把 key 当时是什么口径」不依赖再去密钥台账对时间线。</li>
 * </ol>
 */
class McpFaceHardeningTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 受限档（meta：目录元信息之外一律不可见）+ 配置查看权的 key。 */
    private static McpPrincipal restrictedPrincipal(String... permissions) {
        return scopedPrincipal(McpCredentialScope.META, permissions);
    }

    private static McpPrincipal scopedPrincipal(McpCredentialScope scope, String... permissions) {
        return new McpPrincipal("face-key", new HashSet<String>(Arrays.asList(permissions)),
                false, McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(),
                "kid-face", scope);
    }

    /** 策略构造（2026-11-21 出口策略化）：policy=null 走 FULL_POLICY，等价七参 scope 构造。 */
    private static McpPrincipal policyPrincipal(McpCredentialPolicy policy, String... permissions) {
        return new McpPrincipal("face-key", new HashSet<String>(Arrays.asList(permissions)),
                false, McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(),
                "kid-face", policy);
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new HashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    // ───────────────────────── G1：配置内容按口径脱敏（工具面） ─────────────────────────

    /** 非生产命名空间的连接配置原文：正是 G1 要堵的明文密码面。 */
    private static final String QA_BODY =
            "host=mysql.qa.internal\npasswd=plain-secret\nport=3306\n";

    private static InfrastructureConfigContentVO contentVo(String body, boolean masked) {
        return InfrastructureConfigContentVO.builder()
                .namespaceId("qa").group("DEFAULT_GROUP").dataId("app_conn.properties")
                .format("PROPERTIES").content(body).sizeBytes(body.length())
                .truncated(false).publicGroup(true).masked(masked).build();
    }

    private static McpToolInvoker configInvoker(InfrastructureConfigCenterService service) {
        return new McpToolInvoker(mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class), service);
    }

    @Test
    void restrictedScopeMasksNonProductionConfigContent() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.getConfig("qa", null, "app_conn.properties")).thenReturn(contentVo(QA_BODY, false));

        InfrastructureConfigContentVO vo = (InfrastructureConfigContentVO) configInvoker(service).invoke(
                restrictedPrincipal("infra:config:view"),
                "infra_config_center", "get-config",
                args("namespaceId", "qa", "dataId", "app_conn.properties"));

        assertTrue(vo.getContent().contains("passwd=******"), "受限档的凭据值必须打码，实际=" + vo.getContent());
        assertFalse(vo.getContent().contains("plain-secret"), "明文密码永不透出 MCP 面");
        assertTrue(vo.isMasked(), "invoker 侧打码后 masked 位必须如实置真，否则读者把打码值当原文");
        // 2026-11-21 P0：meta 档的连接坐标（host/port）同样遮蔽——配置面脱敏档位化后
        // 不再是固定正则，meta 档 key 不能再从配置原文读到「连哪儿」
        assertFalse(vo.getContent().contains("mysql.qa.internal"), "meta 档 host 必须打码");
        assertFalse(vo.getContent().contains("3306"), "meta 档 port 必须打码");
    }

    /**
     * 2026-11-21 P0：endpoint-account 档的口径语义端到端——连接坐标与账号保留
     * （连接面该档 endpointSummary/principalSummary 仍在），秘钥类照打。原来「非凭据行
     * 原样保留」的断言由本档接管（meta 档已升级为连接坐标全遮蔽）。
     */
    @Test
    void endpointAccountScopeKeepsCoordinatesButMasksSecrets() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.getConfig("qa", null, "app_conn.properties")).thenReturn(contentVo(
                QA_BODY + "username=app_rw\n", false));

        InfrastructureConfigContentVO vo = (InfrastructureConfigContentVO) configInvoker(service).invoke(
                scopedPrincipal(McpCredentialScope.ENDPOINT_ACCOUNT, "infra:config:view"),
                "infra_config_center", "get-config",
                args("namespaceId", "qa", "dataId", "app_conn.properties"));

        assertTrue(vo.getContent().contains("host=mysql.qa.internal"),
                "endpoint-account 档保留连接坐标（排障要知道连哪儿），实际=" + vo.getContent());
        assertTrue(vo.getContent().contains("username=app_rw"),
                "endpoint-account 档保留账号键（连接面该档 principalSummary 仍在）");
        assertTrue(vo.getContent().contains("passwd=******"), "秘钥类照打——档位不豁免口令");
        assertFalse(vo.getContent().contains("plain-secret"));
        assertTrue(vo.isMasked());
    }

    @Test
    void fullScopeKeepsNonProductionConfigVerbatim() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        InfrastructureConfigContentVO raw = contentVo(QA_BODY, false);
        when(service.getConfig("qa", null, "app_conn.properties")).thenReturn(raw);

        InfrastructureConfigContentVO vo = (InfrastructureConfigContentVO) configInvoker(service).invoke(
                scopedPrincipal(McpCredentialScope.FULL, "infra:config:view"),
                "infra_config_center", "get-config",
                args("namespaceId", "qa", "dataId", "app_conn.properties"));

        assertEquals(QA_BODY, vo.getContent(), "full 档零变化：非生产看真值是既定取舍");
        assertFalse(vo.isMasked());
        // 2026-11-21 随迁（publish-config 取码通道）：full 档出口会重建 VO 以填 md5
        // （与 REST ETag 同算法同值）——原「同实例不重建」断言随迁为「其余契约逐字段不变」。
        assertEquals(raw.getNamespaceId(), vo.getNamespaceId());
        assertEquals(raw.getGroup(), vo.getGroup());
        assertEquals(raw.getDataId(), vo.getDataId());
        assertEquals(raw.getFormat(), vo.getFormat());
        assertEquals(raw.getSizeBytes(), vo.getSizeBytes());
        assertEquals(raw.isTruncated(), vo.isTruncated());
        assertEquals(raw.isPublicGroup(), vo.isPublicGroup());
        assertEquals("6cfb807f7548354d3cda34f9c3dcddbe", vo.getMd5(),
                "md5=MD5(原文) hex 小写（与 REST GET /config 的 ETag 同值）——publish-config 的取码通道");
    }

    /**
     * 2026-11-21 P0 旁路封堵（波8 B1）：full 档 + 非空 fieldAllowlist 的 key——
     * restrictedConfigScope 原来只判 {@code scope != FULL}，allowlist 排除了 username
     * 的 key 在非生产 ns 的配置原文**完全不打码**（{@code username=...} 照样出参），
     * 连接面收窄了、配置面原样漏，同一把 key 两个面两个口径。判例修正后
     * 「full + 设了 allowlist」也按受限处理：allowlist 是打码的**收窄器**
     * （键可见 iff 档允许且叶段 ∈ allowlist），allowlist 内的字段保留真值。
     */
    @Test
    void fullScopeWithAllowlistMasksConfigFieldsOutsideAllowlist() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.getConfig("qa", null, "app_conn.properties")).thenReturn(contentVo(
                QA_BODY + "username=app_rw\n", false));

        // full 档 + allowlist 只放 url/host/port：username 被排除——配置面必须与连接面同口径
        McpPrincipal fullWithAllowlist = policyPrincipal(new McpCredentialPolicy(
                McpCredentialScope.FULL,
                new HashSet<String>(Arrays.asList("url", "host", "port")), null),
                "infra:config:view");
        InfrastructureConfigContentVO vo = (InfrastructureConfigContentVO) configInvoker(service).invoke(
                fullWithAllowlist, "infra_config_center", "get-config",
                args("namespaceId", "qa", "dataId", "app_conn.properties"));

        assertFalse(vo.getContent().contains("app_rw"),
                "allowlist 排除 username → 配置原文该键必须打码（P0 旁路封堵），实际=" + vo.getContent());
        assertTrue(vo.getContent().contains("username=******"),
                "被排除的键按「键可见、值打码」处理（与生产脱敏同形态），实际=" + vo.getContent());
        assertTrue(vo.getContent().contains("host=mysql.qa.internal"),
                "allowlist 内的 host 保留真值（收窄器只收不放，不额外遮蔽放行字段）");
        assertFalse(vo.getContent().contains("plain-secret"), "密码任何口径都不可见（红线不动）");
        assertTrue(vo.isMasked(), "确有打码时 masked 必须如实置真");
    }

    @Test
    void restrictedScopeMaskingIsIdempotentOnProductionContent() {
        // 生产命名空间：服务层已打码（既有行为），受限档再施加必须幂等零变化
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.getConfig("prod", null, "app_conn.properties"))
                .thenReturn(contentVo("passwd=******\n", true));

        InfrastructureConfigContentVO vo = (InfrastructureConfigContentVO) configInvoker(service).invoke(
                restrictedPrincipal("infra:config:view"),
                "infra_config_center", "get-config",
                args("namespaceId", "prod", "dataId", "app_conn.properties"));

        assertEquals("passwd=******\n", vo.getContent());
        assertTrue(vo.isMasked());
    }

    @Test
    void restrictedScopeMasksBatchConfigRecords() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.getConfig("qa", null, "a.properties")).thenReturn(contentVo(QA_BODY, false));
        when(service.getConfig("qa", null, "b.properties"))
                .thenReturn(contentVo("token=plain-token\n", false));

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) configInvoker(service).invoke(
                restrictedPrincipal("infra:config:view"),
                "infra_config_center", "get-configs",
                args("namespaceId", "qa", "dataIds", Arrays.asList("a.properties", "b.properties")));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = (List<Map<String, Object>>) result.get("records");
        assertEquals(2, records.size());
        for (Map<String, Object> record : records) {
            String content = String.valueOf(record.get("content"));
            assertFalse(content.contains("plain-"), "批量逐项同样封堵，实际=" + content);
            assertEquals(Boolean.TRUE, record.get("masked"), "每条 record 的 masked 位随打码如实置真");
        }
    }

    @Test
    void restrictedScopeMasksDiffLineTexts() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        InfrastructureConfigDiffVO diff = InfrastructureConfigDiffVO.builder()
                .paired(true).pairingRule("EXACT")
                .leftNamespaceId("qa").leftGroup("DEFAULT_GROUP").leftDataId("a.properties")
                .rightNamespaceId("qa2").rightGroup("DEFAULT_GROUP").rightDataId("a.properties")
                .addedLines(1).removedLines(0).changedLines(0).identical(false).truncated(false)
                .lines(Collections.singletonList(InfrastructureConfigDiffVO.DiffLineVO.builder()
                        .kind("ADDED").leftNumber(0).rightNumber(3)
                        .left(null).right("password=plain-secret").build()))
                .build();
        // 2026-11-21 R149：diff 分支改走带开关的九参重载（缺省 false, false），
        // stub 随之移到同一签名——脱敏语义零变化
        when(service.diffConfig("qa", null, "a.properties", "qa2", null, null, false, false))
                .thenReturn(diff);

        InfrastructureConfigDiffVO vo = (InfrastructureConfigDiffVO) configInvoker(service).invoke(
                restrictedPrincipal("infra:config:view"),
                "infra_config_center", "diff",
                args("leftNamespaceId", "qa", "leftDataId", "a.properties", "rightNamespaceId", "qa2"));

        assertEquals("password=******", vo.getLines().get(0).getRight(),
                "diff 的行文本是内容出参，与 get-config 同一条封堵线");
    }

    @Test
    void restrictedScopeMasksHistoryContent() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.getHistoryContent("qa", "DEFAULT_GROUP", "a.properties", 7))
                .thenReturn(InfrastructureConfigHistoryContentVO.builder()
                        .namespaceId("qa").group("DEFAULT_GROUP").dataId("a.properties").nid(7)
                        .content("passwd=old-but-live-secret\n").masked(false).truncated(false).build());

        InfrastructureConfigHistoryContentVO vo = (InfrastructureConfigHistoryContentVO)
                configInvoker(service).invoke(
                        restrictedPrincipal("infra:config:view"),
                        "infra_config_center", "get-history",
                        args("namespaceId", "qa", "group", "DEFAULT_GROUP",
                                "dataId", "a.properties", "nid", 7));

        assertTrue(vo.getContent().contains("******"), "历史版本里躺着旧口令（往往仍有效），同样封堵");
        assertFalse(vo.getContent().contains("old-but-live-secret"));
        assertTrue(vo.isMasked());
    }

    @Test
    void searchContentRedactsLinesWithInlinePassword() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.listNamespaces()).thenReturn(Collections.singletonList(
                InfrastructureConfigNamespaceVO.builder().namespaceId("qa").namespaceName("qa")
                        .environment("qa").configCount(1).scope("ALL").build()));
        when(service.listConfigs(any(), any(), any(), org.mockito.ArgumentMatchers.eq(1),
                org.mockito.ArgumentMatchers.eq(200)))
                .thenReturn(new PageResult<InfrastructureConfigEntryVO>(1,
                        Collections.singletonList(InfrastructureConfigEntryVO.builder()
                                .dataId("a.properties").group("DEFAULT_GROUP")
                                .format("PROPERTIES").publicGroup(true).sizeBytes(64L).build())));
        // key 名（url）不含密钥标记，但行内嵌 password=——40 字符片段窗口会把凭据带进模型上下文
        when(service.getConfig("qa", "DEFAULT_GROUP", "a.properties")).thenReturn(contentVo(
                "url=mysql://h?user=u&password=inline-secret&db=app\n", false));

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) configInvoker(service).invoke(
                restrictedPrincipal("infra:config:view"),
                "infra_config_center", "search-content", args("keyword", "mysql"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = (List<Map<String, Object>>) result.get("records");
        assertEquals(1, records.size());
        assertEquals(Boolean.TRUE, records.get(0).get("redacted"),
                "行内嵌凭据的命中行必须只回坐标，实际=" + records.get(0));
        assertFalse(records.get(0).containsKey("snippet"), "redacted 行不得携带片段");
    }

    @Test
    void searchContentMarkerSetAlignsWithSecretMaskerVocabulary() {
        // 2026-11-21 兵蚁审查补洞：passwd/pwd/access_key 这类行原先「marker 不认、masker 认」，
        // 是受限口径在片段出口的漏网——marker 集与 ConfigSecretMasker 词汇面并轨后必须全连坐。
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.listNamespaces()).thenReturn(Collections.singletonList(
                InfrastructureConfigNamespaceVO.builder().namespaceId("qa").namespaceName("qa")
                        .environment("qa").configCount(1).scope("ALL").build()));
        when(service.listConfigs(any(), any(), any(), org.mockito.ArgumentMatchers.eq(1),
                org.mockito.ArgumentMatchers.eq(200)))
                .thenReturn(new PageResult<InfrastructureConfigEntryVO>(1, Arrays.asList(
                        InfrastructureConfigEntryVO.builder()
                                .dataId("a.properties").group("DEFAULT_GROUP")
                                .format("PROPERTIES").publicGroup(true).sizeBytes(64L).build(),
                        InfrastructureConfigEntryVO.builder()
                                .dataId("b.properties").group("DEFAULT_GROUP")
                                .format("PROPERTIES").publicGroup(true).sizeBytes(64L).build(),
                        InfrastructureConfigEntryVO.builder()
                                .dataId("c.properties").group("DEFAULT_GROUP")
                                .format("PROPERTIES").publicGroup(true).sizeBytes(64L).build())));
        when(service.getConfig("qa", "DEFAULT_GROUP", "a.properties"))
                .thenReturn(contentVo("db.passwd=plain-a\n", false));
        when(service.getConfig("qa", "DEFAULT_GROUP", "b.properties"))
                .thenReturn(contentVo("redis.pwd=plain-b\n", false));
        when(service.getConfig("qa", "DEFAULT_GROUP", "c.properties"))
                .thenReturn(contentVo("cloud.access_key=plain-c\n", false));

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) configInvoker(service).invoke(
                restrictedPrincipal("infra:config:view"),
                "infra_config_center", "search-content", args("keyword", "plain"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = (List<Map<String, Object>>) result.get("records");
        assertEquals(3, records.size(), "每份配置回首命中行，三份各验一个 marker，实际=" + records);
        for (Map<String, Object> record : records) {
            assertEquals(Boolean.TRUE, record.get("redacted"),
                    "passwd/pwd/access_key 行必须只回坐标（marker 已与脱敏器并轨），实际=" + record);
            assertFalse(record.containsKey("snippet"), "redacted 行不得携带片段");
        }
    }

    // ───────────────────────── G1：配置内容按口径脱敏（资源面） ─────────────────────────

    private static McpResourceReader configReader(InfrastructureConfigCenterService service) {
        return new McpResourceReader(mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), service, JSON);
    }

    @Test
    void restrictedScopeMasksConfigResourceText() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.getConfig("qa", null, "app_conn.properties")).thenReturn(contentVo(QA_BODY, false));

        Map<String, Object> result = configReader(service).read(
                restrictedPrincipal("infra:config:view"),
                "infra://configs/qa/app_conn.properties");

        String text = firstContentText(result);
        assertTrue(text.contains("passwd=******"), "资源面 infra://configs/* 与工具面同一条封堵线，实际=" + text);
        assertFalse(text.contains("plain-secret"));
        assertEquals(Boolean.TRUE, firstContentField(result, "masked"));
    }

    @Test
    void fullScopeKeepsConfigResourceTextVerbatim() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.getConfig("qa", null, "app_conn.properties")).thenReturn(contentVo(QA_BODY, false));

        Map<String, Object> result = configReader(service).read(
                scopedPrincipal(McpCredentialScope.FULL, "infra:config:view"),
                "infra://configs/qa/app_conn.properties");

        assertTrue(firstContentText(result).contains("passwd=plain-secret"),
                "full 档资源面零变化");
        assertEquals(Boolean.FALSE, firstContentField(result, "masked"));
    }

    // ───────────────────────── G6：口径回显补齐 ─────────────────────────

    @Test
    void resourceConnectionsPayloadCarriesCredentialScope() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        when(connections.list(any())).thenReturn(null);
        McpResourceReader reader = new McpResourceReader(connections,
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), null, JSON);

        Map<String, Object> result = reader.read(
                restrictedPrincipal("infra:connection:view"), "infra://connections");

        assertTrue(firstContentText(result).contains("\"credentialScope\":\"meta\""),
                "connections 资源 payload 必须回显口径，否则 null 无法区分「无权看」vs「没有」");
    }

    @Test
    void resourceConnectionItemCarriesCredentialScope() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        when(connections.list(any())).thenReturn(singleConnectionPage());

        McpResourceReader reader = new McpResourceReader(connections,
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), null, JSON);

        Map<String, Object> result = reader.read(
                restrictedPrincipal("infra:connection:view"), "infra://connections/c-1");

        assertTrue(firstContentText(result).contains("\"credentialScope\":\"meta\""),
                "单连接资源同样要回显口径");
    }

    @Test
    void sessionEchoesCredentialScope() {
        Map<String, Object> session = (Map<String, Object>) configInvoker(
                mock(InfrastructureConfigCenterService.class)).invoke(
                restrictedPrincipal("infra:config:view"), "infra_session", "session", args());

        assertEquals("meta", session.get("credentialScope"),
                "infra_session 是外部接入自检面，口径回显是消歧「无权看 vs 没有」的入口");
    }

    // ───────────────────────── requestId 协议净化 + 审计 SCOPE ─────────────────────────

    private static McpProperties properties() {
        McpProperties properties = new McpProperties();
        properties.setEnabled(true);
        McpProperties.Key key = new McpProperties.Key();
        key.setName("face-tester");
        key.setToken("face-token");
        key.setPermissions(new java.util.ArrayList<String>(Arrays.asList("infra:connection:view")));
        properties.setKeys(new java.util.ArrayList<McpProperties.Key>(
                Collections.singletonList(key)));
        return properties;
    }

    private static McpJsonRpcHandler handler(McpProperties properties,
                                             InMemoryMcpCallAuditStore store) {
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
        return new McpJsonRpcHandler(new McpToolRegistry(), access,
                new McpToolDispatcher() {
                    @Override
                    public Object invoke(McpPrincipal principal, String tool, String action,
                                         Map<String, Object> arguments) {
                        return new HashMap<String, Object>();
                    }
                }, JSON, new McpCallAuditRecorder(store, properties),
                new McpResourceReader(mock(InfrastructureConnectionService.class),
                        mock(InfrastructureResourceLocatorService.class),
                        mock(InfrastructurePlatformLinkService.class), JSON),
                properties, "/mcp");
    }

    @Test
    void responseBodyTopLevelMustNotCarryRequestId() {
        InMemoryMcpCallAuditStore store = new InMemoryMcpCallAuditStore();

        Object response = handler(properties(), store).handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}", null);

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) response;
        assertNotNull(body.get("result"));
        assertFalse(body.containsKey("requestId"),
                "JSON-RPC 2.0 顶层只认 jsonrpc/id/result|error——非标 requestId 会被严格客户端"
                        + "按 unrecognized key 拒收（zcode http transport 实测 86 次连接失败），"
                        + "id 追踪走 X-Request-Id 响应头与审计");
    }

    @Test
    void auditCarriesCredentialScopeSnapshot() {
        InMemoryMcpCallAuditStore store = new InMemoryMcpCallAuditStore();
        McpProperties properties = properties();

        handler(properties, store).handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":"
                        + "\"infra_connections\",\"arguments\":{\"action\":\"list\"}}}",
                "Bearer face-token");

        List<McpCallAudit> rows = store.list(null, 10);
        assertEquals(1, rows.size(), "一次 tools/call 一条审计");
        assertEquals("endpoint", rows.get(0).getCredentialScope(),
                "审计必须落实时口径快照（yml bootstrap key 默认安全 endpoint 档）");
        assertNotNull(rows.get(0).getRequestId(), "id 追踪移到头/审计后，审计列仍在");
    }

    // ───────────────────────── 2026-11-21 出口策略化（波7 K8 任务二） ─────────────────────────

    /**
     * 受限档 + fieldAllowlist 的打码**交集**：键可见 iff 档允许 AND 叶段 ∈ allowlist
     * （allowlist 只收不放）。endpoint-account 档本会保留 host/username，
     * allowlist={host} 后 username 也被打码——档与白名单两道判定同时起作用。
     */
    @Test
    void allowlistIntersectsScopeMaskingOnConfigContent() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        String body = "host=mysql.qa.internal\nusername=app_rw\npasswd=plain-secret\n";
        when(service.getConfig("qa", null, "app_conn.properties")).thenReturn(contentVo(body, false));

        McpPrincipal key = policyPrincipal(
                new McpCredentialPolicy(McpCredentialScope.ENDPOINT_ACCOUNT,
                        new HashSet<String>(Collections.singletonList("host")), null),
                "infra:config:view");

        InfrastructureConfigContentVO vo = (InfrastructureConfigContentVO) configInvoker(service).invoke(
                key, "infra_config_center", "get-config",
                args("namespaceId", "qa", "dataId", "app_conn.properties"));

        assertTrue(vo.getContent().contains("host=mysql.qa.internal"),
                "host 叶段 ∈ allowlist 且档允许 → 保留");
        assertTrue(vo.getContent().contains("username=******"),
                "username 档允许（endpoint-account 保留账号）但叶段 ∉ allowlist → 打码（交集只收不放），实际="
                        + vo.getContent());
        assertTrue(vo.getContent().contains("passwd=******"), "秘钥类档位恒打，allowlist 不能反向豁免");
        assertTrue(vo.isMasked(), "确有打码必须如实置 masked=true");
    }

    /** per-key ns 作用域：圈了 [qa] 的 key 对 prod 的 get-config 在分派前 -32003（不触数据面）。 */
    @Test
    void namespaceScopeRejectsConfigReadsOutsideTheKeyScope() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        McpPrincipal scoped = policyPrincipal(
                new McpCredentialPolicy(McpCredentialScope.FULL, null,
                        new HashSet<String>(Collections.singletonList("qa"))),
                "infra:config:view");

        McpException ex = assertThrows(McpException.class, () ->
                configInvoker(service).invoke(scoped, "infra_config_center", "get-config",
                        args("namespaceId", "prod", "dataId", "app_conn.properties")));
        assertEquals(-32003, ex.getCode());
        assertTrue(String.valueOf(ex.getMessage()).contains("prod"),
                "报错要点名被拒的命名空间，实际=" + ex.getMessage());
        verify(service, never()).getConfig(any(), any(), any());
    }

    /**
     * 连接目录的 ns 作用域**下推**断言（S2 判例：下推不后滤，防 total 谎报）：
     * policy 圈了 [qa] 时 query.namespaces 被置为 [qa]（服务端 WHERE 过滤），
     * 不是拿到结果再滤行——后滤会让 total 保持未过滤口径。
     */
    @Test
    void connectionListPushesNamespaceScopeIntoTheQuery() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        when(connections.list(any())).thenReturn(null);
        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class), connections,
                mock(InfrastructureResourceLocatorService.class));

        McpPrincipal scoped = policyPrincipal(
                new McpCredentialPolicy(McpCredentialScope.FULL, null,
                        new HashSet<String>(Arrays.asList("qa", "uat"))),
                "infra:connection:view");
        invoker.invoke(scoped, "infra_connections", "list", args("keyword", "order"));

        ArgumentCaptor<InfrastructureConnectionQuery> captor =
                ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
        verify(connections).list(captor.capture());
        assertEquals(Arrays.asList("qa", "uat"), captor.getValue().getNamespaces(),
                "policy 命名空间集下推进 query（服务端过滤，total 与行同口径）");
    }

    /** 未圈 ns 的 key（FULL_POLICY）零变化回归：query.namespaces 保持空（不过滤）。 */
    @Test
    void connectionQueryStaysUntouchedWithoutNamespaceScope() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        when(connections.list(any())).thenReturn(null);
        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class), connections,
                mock(InfrastructureResourceLocatorService.class));

        invoker.invoke(policyPrincipal(McpCredentialPolicy.FULL_POLICY, "infra:connection:view"),
                "infra_connections", "list", args("keyword", "order"));

        ArgumentCaptor<InfrastructureConnectionQuery> captor =
                ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
        verify(connections).list(captor.capture());
        assertTrue(captor.getValue().getNamespaces().isEmpty(),
                "未圈作用域零变化：不下推、不过滤");
    }

    /**
     * 2026-11-22 波14 W-J1（②）：infra_connections.get 单查同样吃 ns 下推——单查缺
     * 下推时，圈了 ns 的 key 按 connectionId 仍可单查圈外连接，get 就成了 list 口径
     * 的旁路。断言与 list 同款：query.namespaces 被置为 policy 命名空间集（S2 判例）。
     */
    @Test
    void connectionGetPushesNamespaceScopeIntoTheQuery() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        when(connections.list(any())).thenReturn(singleConnectionPage());
        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class), connections,
                mock(InfrastructureResourceLocatorService.class));

        McpPrincipal scoped = policyPrincipal(
                new McpCredentialPolicy(McpCredentialScope.FULL, null,
                        new HashSet<String>(Arrays.asList("qa", "uat"))),
                "infra:connection:view");
        invoker.invoke(scoped, "infra_connections", "get", args("connectionId", "c-1"));

        ArgumentCaptor<InfrastructureConnectionQuery> captor =
                ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
        verify(connections).list(captor.capture());
        assertEquals(Arrays.asList("qa", "uat"), captor.getValue().getNamespaces(),
                "get 单查的 query 同样下推 per-key ns 作用域（与 list/refresh 同一条链）");
    }

    /**
     * 2026-11-22 波14 W-J1（⑦）：infra_session 回显细粒度口径三计数——agent 自检
     * 「这把 key 是否有字段白名单/命名空间圈/覆盖条目在生效」（清单本体走密钥台账）。
     */
    @Test
    void sessionEchoesFineGrainedScopeCounts() {
        Map<String, Object> match = new HashMap<String, Object>();
        match.put("connectionId", "c-1");
        Map<String, Object> override = new HashMap<String, Object>();
        override.put("match", match);
        override.put("fieldAllowlist", Arrays.asList("host"));
        java.util.List<Map<String, Object>> overrides =
                new java.util.ArrayList<Map<String, Object>>();
        java.util.Collections.addAll(overrides, override);

        McpPrincipal key = policyPrincipal(new McpCredentialPolicy(
                McpCredentialScope.ENDPOINT_ACCOUNT,
                new HashSet<String>(Arrays.asList("host", "url")),
                new HashSet<String>(Collections.singletonList("qa")),
                overrides, 0L), "infra:connection:view");
        @SuppressWarnings("unchecked")
        Map<String, Object> session = (Map<String, Object>) configInvoker(
                mock(InfrastructureConfigCenterService.class)).invoke(
                key, "infra_session", "session", args());

        assertEquals(Integer.valueOf(2), session.get("fieldAllowlistCount"));
        assertEquals(Integer.valueOf(1), session.get("namespacesCount"));
        assertEquals(Integer.valueOf(1), session.get("scopeOverrideCount"));

        @SuppressWarnings("unchecked")
        Map<String, Object> plain = (Map<String, Object>) configInvoker(
                mock(InfrastructureConfigCenterService.class)).invoke(
                policyPrincipal(McpCredentialPolicy.FULL_POLICY, "infra:connection:view"),
                "infra_session", "session", args());
        assertEquals(Integer.valueOf(0), plain.get("fieldAllowlistCount"), "无=0");
        assertEquals(Integer.valueOf(0), plain.get("namespacesCount"), "无=0");
        assertEquals(Integer.valueOf(0), plain.get("scopeOverrideCount"), "无=0");
    }

    /**
     * 2026-11-22 波14 W-J1（⑧）：completionNamespaceIds 按 policy.namespaces 过滤
     * ——「补全永不建议 invoker 会拒绝的参数」：圈了 [qa] 的 key 对 prod 的
     * get-config 是 -32003，把它列进候选就是引导 agent 撞门。未圈作用域零变化。
     */
    @Test
    void completionNamespaceIdsNeverSuggestsNamespacesTheKeyCannotReach() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.listNamespaces()).thenReturn(Arrays.asList(
                InfrastructureConfigNamespaceVO.builder().namespaceId("qa").namespaceName("qa").build(),
                InfrastructureConfigNamespaceVO.builder().namespaceId("prod").namespaceName("prod").build()));
        McpToolInvoker invoker = configInvoker(service);

        assertEquals(Collections.singletonList("qa"), invoker.completionNamespaceIds(
                policyPrincipal(new McpCredentialPolicy(McpCredentialScope.FULL, null,
                        new HashSet<String>(Collections.singletonList("qa"))), "infra:config:view")),
                "圈外命名空间不进候选（补全≠越权入口）");

        assertEquals(Arrays.asList("qa", "prod"), invoker.completionNamespaceIds(
                policyPrincipal(McpCredentialPolicy.FULL_POLICY, "infra:config:view")),
                "未圈作用域零变化：全量候选照给");
    }

    /**
     * FULL_POLICY（策略构造）零变化回归：get-config 出参原文原样、VO 同实例透传
     * （既有的 fullScopeKeepsNonProductionConfigVerbatim 是七参 scope 构造版，
     * 这里钉策略构造同样零变化——出口策略化不许改变 full 档行为）。
     */
    @Test
    void fullPolicyKeepsNonProductionConfigVerbatim() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        InfrastructureConfigContentVO vo = contentVo(QA_BODY, false);
        when(service.getConfig("qa", null, "app_conn.properties")).thenReturn(vo);

        Object result = configInvoker(service).invoke(
                policyPrincipal(McpCredentialPolicy.FULL_POLICY, "infra:config:view"),
                "infra_config_center", "get-config",
                args("namespaceId", "qa", "dataId", "app_conn.properties"));

        InfrastructureConfigContentVO receipt = (InfrastructureConfigContentVO) result;
        assertEquals(QA_BODY, receipt.getContent(), "full 档（无 allowlist）原文零变化");
        assertEquals("6cfb807f7548354d3cda34f9c3dcddbe", receipt.getMd5(),
                "md5 取码通道照常计算（对原文，hex 小写），与 REST ETag 同算法同值");
    }

    // ───────────────────────── 小工具 ─────────────────────────

    private static InfrastructureConnectionListVO singleConnectionPage() {
        InfrastructureConnectionVO row = InfrastructureConnectionVO.builder()
                .connectionId("c-1").displayName("orders-db").environment("qa")
                .productType("MYSQL").endpointSummary("mysql-qa.internal:3306")
                .principalSummary("app_rw").healthState("HEALTHY").build();
        return new InfrastructureConnectionListVO(Collections.singletonList(row), null, null,
                null, false, null, null, null, null, 1L, null, null);
    }

    @SuppressWarnings("unchecked")
    private static String firstContentText(Map<String, Object> result) {
        return String.valueOf(((List<Map<String, Object>>) result.get("contents")).get(0).get("text"));
    }

    @SuppressWarnings("unchecked")
    private static Object firstContentField(Map<String, Object> result, String field) {
        return ((List<Map<String, Object>>) result.get("contents")).get(0).get(field);
    }
}
