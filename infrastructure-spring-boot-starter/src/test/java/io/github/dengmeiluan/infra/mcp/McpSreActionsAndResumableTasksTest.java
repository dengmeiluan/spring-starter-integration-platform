package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.cloud.InfrastructureResourceCloudDetailService;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionRelationService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionSourceStatusVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationHealthVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceScanStateVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceStructureVariantVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Backend Architect C 专项回归与功能验证：
 * 1) P0-4 instances 组级 endpointSummary 凭据口径防旁路；
 * 2) P0-5 topic-health 云消费组 view.groups/subscriptions + RocketMQ 分区总数 + onlineClients/lag/state；
 * 3) 6 个一站式只读 SRE/AI-Agent MCP 动作（consumer-group-inspect / table-schema-diff /
 *    database-inspect / index-inspect(ES & Milvus) / connection-impact / namespace-drift）；
 * 4) 可恢复 & 跨实例 McpTaskStore + McpJsonRpcHandler 幂等 tasks/get、跨实例 tasks/list & cancel、
 *    512KB 结构化截断恢复、JSON-RPC Batch 上限与共享预算。
 */
class McpSreActionsAndResumableTasksTest {

    // ───────────────────────── P0-4: instances endpointSummary leak fix ─────────────────────────

    @Test
    void instancesRedactsGroupEndpointSummaryUnderMetaScopeAndFieldAllowlist() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        InfrastructureConnectionVO row = InfrastructureConnectionVO.builder()
                .connectionId("conn-prod-1")
                .displayName("prod-orders-mysql")
                .productType("MYSQL")
                .environment("prod")
                .endpointSummary("rm-prod-secret.mysql.rds.aliyuncs.com:3306")
                .principalSummary("prod_ro")
                .healthState("HEALTHY")
                .build();
        InfrastructureConnectionInstanceVO group = InfrastructureConnectionInstanceVO.builder()
                .instanceKey("inst-1")
                .instanceId("rm-prod-1")
                .productType("MYSQL")
                .instanceName("prod-orders-rds")
                .endpointSummary("rm-prod-secret.mysql.rds.aliyuncs.com:3306")
                .environments(Collections.singletonList("prod"))
                .connectionCount(1)
                .healthyCount(1)
                .unassigned(false)
                .records(Collections.singletonList(row))
                .build();
        InfrastructureConnectionInstanceListVO listVo = new InfrastructureConnectionInstanceListVO(
                Collections.singletonList(group), 1L, 1L, "v1", false, null,
                Collections.<String>emptyList(), Collections.<InfrastructureConnectionSourceStatusVO>emptyList());
        when(connections.listInstances(any(InfrastructureConnectionInstanceQuery.class), any(), any()))
                .thenReturn(listVo);

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class), connections,
                mock(InfrastructureResourceLocatorService.class));

        // 1) META 档：组级 endpointSummary 与行级 endpointSummary 均必须为 null
        McpPrincipal metaPrincipal = new McpPrincipal(
                "meta-key", perms("infra:connection:view"), false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "k-meta",
                new McpCredentialPolicy(McpCredentialScope.META, null, null));
        @SuppressWarnings("unchecked")
        Map<String, Object> metaResp = (Map<String, Object>) invoker.invoke(
                metaPrincipal, "infra_connections", "instances", Collections.<String, Object>emptyMap());
        @SuppressWarnings("unchecked")
        List<InfrastructureConnectionInstanceVO> metaGroups =
                (List<InfrastructureConnectionInstanceVO>) metaResp.get("instances");
        assertEquals(1, metaGroups.size());
        assertNull(metaGroups.get(0).getEndpointSummary(),
                "META 档绝不能通过组级 endpointSummary 旁路泄露端点");
        assertNull(metaGroups.get(0).getRecords().get(0).getEndpointSummary());

        // 2) FULL 档但 fieldAllowlist 不含任何端点坐标字段（仅允许 username）：组级 endpointSummary 必须为 null
        McpPrincipal allowlistPrincipal = new McpPrincipal(
                "allow-key", perms("infra:connection:view"), false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "k-allow",
                new McpCredentialPolicy(McpCredentialScope.FULL,
                        new HashSet<String>(Collections.singletonList("username")), null));
        @SuppressWarnings("unchecked")
        Map<String, Object> allowResp = (Map<String, Object>) invoker.invoke(
                allowlistPrincipal, "infra_connections", "instances", Collections.<String, Object>emptyMap());
        @SuppressWarnings("unchecked")
        List<InfrastructureConnectionInstanceVO> allowGroups =
                (List<InfrastructureConnectionInstanceVO>) allowResp.get("instances");
        assertNull(allowGroups.get(0).getEndpointSummary(),
                "fieldAllowlist 不含端点字段时组级 endpointSummary 必须脱敏为 null");

        // 3) FULL 无限制策略：正常保留 endpointSummary
        McpPrincipal fullPrincipal = new McpPrincipal("full-key", perms("infra:connection:view"), false);
        @SuppressWarnings("unchecked")
        Map<String, Object> fullResp = (Map<String, Object>) invoker.invoke(
                fullPrincipal, "infra_connections", "instances", Collections.<String, Object>emptyMap());
        @SuppressWarnings("unchecked")
        List<InfrastructureConnectionInstanceVO> fullGroups =
                (List<InfrastructureConnectionInstanceVO>) fullResp.get("instances");
        assertEquals("rm-prod-secret.mysql.rds.aliyuncs.com:3306", fullGroups.get(0).getEndpointSummary());
    }

    // ───────────────────────── P0-5: topic-health cloud view.groups & RocketMQ partition fix ─────────────────────────

    @Test
    void topicHealthParsesRocketMqTotalQueuesAndCloudViewGroupsWithOnlineClients() {
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        InfrastructureResourceCloudDetailService cloudDetail = mock(InfrastructureResourceCloudDetailService.class);

        InfrastructureResourceGroupVO topicGroup = new InfrastructureResourceGroupVO(
                "rk-rmq-order", "TOPIC_ORDER_EVENTS",
                InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.TOPIC,
                Collections.singletonList("prod"), 1, "ACTIVE", Instant.now());
        InfrastructureResourceLocationVO loc = new InfrastructureResourceLocationVO(
                "rk-rmq-order", "prod", InfrastructureProviderType.ALIYUN, InfrastructureProductType.ROCKETMQ,
                "nacos-rmq", "cn-shanghai", "rmq-cn-shanghai-1", "prod-rmq",
                null, null, null, null, null, Collections.<String, String>emptyMap(), Instant.now());
        when(resources.detail(eq("rk-rmq-order"), any(InfrastructureAccessScope.class)))
                .thenReturn(detailVo(topicGroup, Collections.singletonList(loc),
                        Collections.<InfrastructureRelatedConnectionVO>emptyList()));

        // RocketMQ 面板：写队列数=8（单 broker），分区/队列总数=32（全集群总量），且面板无消费组行 → 触发云兜底
        InfrastructureResourcePanelVO.Section topicSec = new InfrastructureResourcePanelVO.Section(
                "topic", "Topic 概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                Arrays.asList(
                        new InfrastructureResourcePanelVO.Entry("写队列数", "8", null,
                                InfrastructureResourcePanelVO.EntryState.NEUTRAL),
                        new InfrastructureResourcePanelVO.Entry("分区/队列总数", "32", null,
                                InfrastructureResourcePanelVO.EntryState.NEUTRAL)),
                null, null, null, null);
        InfrastructureResourcePanelVO panel = new InfrastructureResourcePanelVO(
                "ROCKETMQ_TOPIC", System.currentTimeMillis(), 60, Collections.singletonList(topicSec));
        when(resources.detailPanels(eq("rk-rmq-order"), eq("prod"), any())).thenReturn(panel);

        // 云详情返回 view.groups（而非不存在的 items）且携带 onlineClients / lag / state
        Map<String, Object> cg1 = new LinkedHashMap<String, Object>();
        cg1.put("ConsumerGroup", "GID_ORDER_PAY");
        cg1.put("State", "ONLINE");
        cg1.put("Online", Boolean.TRUE);
        cg1.put("ConsumerNum", Integer.valueOf(2));
        cg1.put("ConsumerLag", Long.valueOf(420L));
        cg1.put("ClientIps", Arrays.asList("10.0.1.11", "10.0.1.12"));

        Map<String, Object> cg2 = new LinkedHashMap<String, Object>();
        cg2.put("ConsumerGroup", "GID_ORDER_AUDIT");
        cg2.put("State", "OFFLINE");
        cg2.put("Online", Boolean.FALSE);
        cg2.put("ConsumerLag", Long.valueOf(0L));

        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("groups", Arrays.asList(cg1, cg2));
        Map<String, Object> cloudResp = new LinkedHashMap<String, Object>();
        cloudResp.put("available", Boolean.TRUE);
        cloudResp.put("view", view);
        when(cloudDetail.detail(eq("rk-rmq-order"), eq("consumer-groups"), eq("TOPIC_ORDER_EVENTS"),
                isNull(), isNull(), isNull(), eq("prod"), any())).thenReturn(cloudResp);

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                resources);
        invoker.setResourceCloudDetailService(cloudDetail);

        McpPrincipal principal = new McpPrincipal("sre", perms("infra:resource-locator:view"), false);
        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) invoker.invoke(
                principal, "infra_resources", "topic-health",
                args("resourceKey", "rk-rmq-order", "environment", "prod"));

        assertEquals(Integer.valueOf(32), out.get("partitionCount"),
                "必须优先匹配 RocketMQ 的「分区/队列总数」(32) 而非单 broker 的写队列数(8)");
        assertEquals(Integer.valueOf(2), out.get("consumerGroupCount"));
        assertEquals(Integer.valueOf(1), out.get("onlineConsumerCount"));
        assertEquals(Long.valueOf(420L), out.get("totalLag"));
        assertEquals("LAGGING", out.get("healthStatus"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups = (List<Map<String, Object>>) out.get("consumerGroups");
        assertEquals(2, groups.size());
        assertEquals("GID_ORDER_PAY", groups.get(0).get("groupId"));
        assertEquals("ONLINE", groups.get(0).get("state"));
        assertEquals(Long.valueOf(420L), groups.get(0).get("lag"));
        assertEquals(Arrays.asList("10.0.1.11", "10.0.1.12"), groups.get(0).get("onlineClients"));
    }

    // ───────────────────────── Action 1: consumer-group-inspect ─────────────────────────

    @Test
    void consumerGroupInspectUnifiesPanelAndCloudViewAndMasksProdPrincipal() {
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        InfrastructureResourceCloudDetailService cloudDetail = mock(InfrastructureResourceCloudDetailService.class);

        InfrastructureResourceGroupVO cgVo = new InfrastructureResourceGroupVO(
                "rk-cg-billing", "cg-billing-prod",
                InfrastructureProductType.KAFKA, InfrastructureResourceType.CONSUMER_GROUP,
                Collections.singletonList("prod"), 1, "ACTIVE", Instant.now());
        when(resources.search(any(InfrastructureResourceQuery.class), any()))
                .thenReturn(new PageResult<InfrastructureResourceGroupVO>(1L, Collections.singletonList(cgVo)));
        InfrastructureResourceLocationVO loc = new InfrastructureResourceLocationVO(
                "rk-cg-billing", "prod", InfrastructureProviderType.SELF_HOSTED, InfrastructureProductType.KAFKA,
                "kafka-src", "cn-shanghai", "kafka-prod-1", "prod-kafka",
                null, null, null, null, null, Collections.<String, String>emptyMap(), Instant.now());
        InfrastructureRelatedConnectionVO relConn = new InfrastructureRelatedConnectionVO(
                "conn-kafka-prod", "prod-kafka-conn", "SELF_HOSTED");
        when(resources.detail(eq("rk-cg-billing"), any()))
                .thenReturn(detailVo(cgVo, Collections.singletonList(loc), Collections.singletonList(relConn)));
        when(connections.findById("conn-kafka-prod")).thenReturn(InfrastructureConnectionVO.builder()
                .connectionId("conn-kafka-prod")
                .displayName("prod-kafka-conn")
                .productType("KAFKA")
                .environment("prod")
                .endpointSummary("kafka-prod.internal:9092")
                .principalSummary("prod_write_secret_user")
                .healthState("HEALTHY")
                .build());

        // 自建面板给出概览与分区堆积；云视图补充在线客户端 IP
        InfrastructureResourcePanelVO.Section overview = new InfrastructureResourcePanelVO.Section(
                "overview", "概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                Arrays.asList(
                        new InfrastructureResourcePanelVO.Entry("状态", "Stable", null, InfrastructureResourcePanelVO.EntryState.OK),
                        new InfrastructureResourcePanelVO.Entry("成员数", "2", null, InfrastructureResourcePanelVO.EntryState.OK)),
                null, null, null, null);
        InfrastructureResourcePanelVO.Section parts = new InfrastructureResourcePanelVO.Section(
                "partitions", "分区堆积", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("Topic", "分区", "消费位点", "最新位点", "堆积"),
                Arrays.asList(
                        Arrays.asList("order_events", "0", "100", "250", "150"),
                        Arrays.asList("order_events", "1", "100", "900", "800"),
                        Arrays.asList("payment_events", "0", "50", "50", "0")),
                null);
        when(resources.detailPanels(eq("rk-cg-billing"), eq("prod"), any()))
                .thenReturn(new InfrastructureResourcePanelVO("KAFKA_CONSUMER_GROUP",
                        System.currentTimeMillis(), 60, Arrays.asList(overview, parts)));

        Map<String, Object> member1 = new LinkedHashMap<String, Object>();
        member1.put("ClientIp", "/10.20.1.5");
        Map<String, Object> member2 = new LinkedHashMap<String, Object>();
        member2.put("ClientIp", "10.20.1.6");
        Map<String, Object> cloudView = new LinkedHashMap<String, Object>();
        cloudView.put("members", Arrays.asList(member1, member2));
        Map<String, Object> cloudMap = new LinkedHashMap<String, Object>();
        cloudMap.put("available", Boolean.TRUE);
        cloudMap.put("view", cloudView);
        when(cloudDetail.detail(eq("rk-cg-billing"), eq("consumer-detail"), isNull(),
                eq("cg-billing-prod"), isNull(), isNull(), eq("prod"), any())).thenReturn(cloudMap);

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class), connections, resources);
        invoker.setResourceCloudDetailService(cloudDetail);

        McpPrincipal p = new McpPrincipal("sre",
                perms("infra:resource-locator:view", "infra:connection:view"), false);
        @SuppressWarnings("unchecked")
        Map<String, Object> resp = (Map<String, Object>) invoker.invoke(
                p, "infra_resources", "consumer-group-inspect",
                args("groupId", "cg-billing-prod", "environment", "prod"));

        assertEquals("cg-billing-prod", resp.get("groupId"));
        assertEquals("LAGGING", resp.get("healthStatus"));
        assertEquals(Boolean.TRUE, resp.get("online"));
        assertEquals(Long.valueOf(950L), resp.get("totalLag"));
        assertEquals(Arrays.asList("10.20.1.5", "10.20.1.6"), resp.get("onlineClients"));
        assertEquals(Arrays.asList("order_events", "payment_events"), resp.get("subscribedTopics"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> topParts = (List<Map<String, Object>>) resp.get("topLaggingPartitions");
        assertEquals(3, topParts.size());
        assertEquals(Long.valueOf(800L), topParts.get(0).get("lag"), "Top 堆积分区必须按 lag 降序");
        assertEquals("1", topParts.get(0).get("partition"));
        // 生产连接绝不泄露 principalSummary
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> conns = (List<Map<String, Object>>) resp.get("connections");
        assertEquals(1, conns.size());
        assertNull(conns.get(0).get("principalSummary"), "生产托管连接绝不得泄露 principalSummary");
        assertEquals(Boolean.TRUE, conns.get(0).get("readOnly"));
    }

    // ───────────────────────── Action 2: table-schema-diff ─────────────────────────

    @Test
    void tableSchemaDiffFetchesInParallelPropagatesCancelContextAndComputesFullDiff() {
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        final CountDownLatch bothStarted = new CountDownLatch(2);
        final AtomicBoolean cancelTokenSeenBothSides = new AtomicBoolean(true);

        final InfrastructureTableMetadataVO leftMeta = new InfrastructureTableMetadataVO(
                "orders", "qa", InfrastructureProviderType.SELF_HOSTED, "mysql-qa", "qa-db", "trade_db",
                Instant.now(), "订单表",
                Arrays.asList(
                        new InfrastructureTableColumnVO("id", "bigint", 20L, null, null, false, null, 1, false, true, "主键"),
                        new InfrastructureTableColumnVO("status", "varchar", 16L, null, null, false, "NEW", null, false, false, "状态"),
                        new InfrastructureTableColumnVO("legacy_col", "varchar", 32L, null, null, true, null, null, false, false, "旧列")),
                Arrays.asList(
                        new InfrastructureTableIndexVO("PRIMARY", true, true, Collections.singletonList("id"), Collections.<Integer>emptyList()),
                        new InfrastructureTableIndexVO("idx_status", false, false, Collections.singletonList("status"), Collections.<Integer>emptyList())),
                "CREATE TABLE orders (\n  id bigint NOT NULL,\n  status varchar(16) NOT NULL,\n  legacy_col varchar(32)\n);",
                null, false, 10_000L, "information_schema.TABLE_ROWS", null,
                1_000_000L, 200_000L, 1_200_000L);

        final InfrastructureTableMetadataVO rightMeta = new InfrastructureTableMetadataVO(
                "orders", "prod", InfrastructureProviderType.SELF_HOSTED, "mysql-prod", "prod-db", "trade_db",
                Instant.now(), "订单表",
                Arrays.asList(
                        new InfrastructureTableColumnVO("id", "bigint", 20L, null, null, false, null, 1, false, true, "主键"),
                        new InfrastructureTableColumnVO("status", "varchar", 64L, null, null, false, "NEW", null, false, false, "状态"),
                        new InfrastructureTableColumnVO("tenant_id", "bigint", 20L, null, null, false, "0", null, false, false, "租户")),
                Arrays.asList(
                        new InfrastructureTableIndexVO("PRIMARY", true, true, Collections.singletonList("id"), Collections.<Integer>emptyList()),
                        new InfrastructureTableIndexVO("idx_status", false, false, Arrays.asList("status", "tenant_id"), Collections.<Integer>emptyList()),
                        new InfrastructureTableIndexVO("idx_tenant", false, false, Collections.singletonList("tenant_id"), Collections.<Integer>emptyList())),
                "CREATE TABLE orders (\n  id bigint NOT NULL,\n  status varchar(64) NOT NULL,\n  tenant_id bigint NOT NULL\n);",
                null, false, 500_000L, "information_schema.TABLE_ROWS", null,
                50_000_000L, 10_000_000L, 60_000_000L);

        when(resources.tableMetadata(eq("rk-table-orders"), isNull(), eq("qa"), any())).thenAnswer(inv -> {
            if (InfrastructureCancelContext.current() == null) {
                cancelTokenSeenBothSides.set(false);
            }
            bothStarted.countDown();
            assertTrue(bothStarted.await(3, TimeUnit.SECONDS), "两侧 tableMetadata 必须真正并行拉取");
            return leftMeta;
        });
        when(resources.tableMetadata(eq("rk-table-orders"), isNull(), eq("prod"), any())).thenAnswer(inv -> {
            if (InfrastructureCancelContext.current() == null) {
                cancelTokenSeenBothSides.set(false);
            }
            bothStarted.countDown();
            assertTrue(bothStarted.await(3, TimeUnit.SECONDS), "两侧 tableMetadata 必须真正并行拉取");
            return rightMeta;
        });

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                resources);
        McpPrincipal p = new McpPrincipal("sre", perms("infra:resource-locator:view"), false);

        InfrastructureCancelContext.Scope scope = InfrastructureCancelContext.enterNew("req-schema-diff", 10_000L);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> diff = (Map<String, Object>) invoker.invoke(
                    p, "infra_resources", "table-schema-diff",
                    args("resourceKey", "rk-table-orders", "leftEnvironment", "qa", "rightEnvironment", "prod"));

            assertTrue(cancelTokenSeenBothSides.get(), "并行工作线程必须透传 InfrastructureCancelContext");
            assertEquals(Boolean.FALSE, diff.get("identical"));

            @SuppressWarnings("unchecked")
            Map<String, Object> colDiff = (Map<String, Object>) diff.get("columnDiff");
            assertEquals(1, ((List<?>) colDiff.get("added")).size());
            assertEquals(1, ((List<?>) colDiff.get("removed")).size());
            assertEquals(1, ((List<?>) colDiff.get("changed")).size());

            @SuppressWarnings("unchecked")
            Map<String, Object> idxDiff = (Map<String, Object>) diff.get("indexDiff");
            assertEquals(1, ((List<?>) idxDiff.get("added")).size());
            assertEquals(0, ((List<?>) idxDiff.get("removed")).size());
            assertEquals(1, ((List<?>) idxDiff.get("changed")).size());

            @SuppressWarnings("unchecked")
            Map<String, Object> rowDiff = (Map<String, Object>) diff.get("rowCountDiff");
            assertEquals(Long.valueOf(490_000L), rowDiff.get("delta"));

            @SuppressWarnings("unchecked")
            Map<String, Object> bytesDiff = (Map<String, Object>) diff.get("storageBytesDiff");
            assertEquals(Long.valueOf(58_800_000L), bytesDiff.get("totalBytesDelta"));

            @SuppressWarnings("unchecked")
            Map<String, Object> ddlDiff = (Map<String, Object>) diff.get("ddlDiff");
            assertEquals(Boolean.TRUE, ddlDiff.get("available"));
            assertEquals(Boolean.FALSE, ddlDiff.get("identical"));
            String unified = String.valueOf(ddlDiff.get("unified"));
            assertTrue(unified.contains("-   legacy_col varchar(32)"), unified);
            assertTrue(unified.contains("+   tenant_id bigint NOT NULL"), unified);
        } finally {
            scope.close();
        }

        // 负控：未指定对比两侧拒绝
        McpException bad = assertThrows(McpException.class, () -> invoker.invoke(
                p, "infra_resources", "table-schema-diff", args("resourceKey", "rk-table-orders")));
        assertEquals(-32602, bad.getCode());
    }

    // ───────────────────────── Action 3: database-inspect ─────────────────────────

    @Test
    void databaseInspectReturnsPanelSummaryRedactedConnectionsAndPaginatedTables() {
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);

        InfrastructureResourceGroupVO dbVo = new InfrastructureResourceGroupVO(
                "rk-db-trade", "trade_db",
                InfrastructureProductType.MYSQL, InfrastructureResourceType.DATABASE,
                Collections.singletonList("prod"), 1, "ACTIVE", Instant.now());
        InfrastructureResourceGroupVO tbl1 = new InfrastructureResourceGroupVO(
                "rk-tbl-1", "t_order",
                InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                Collections.singletonList("prod"), 1, "ACTIVE", Instant.now());
        InfrastructureResourceGroupVO tbl2 = new InfrastructureResourceGroupVO(
                "rk-tbl-2", "t_payment",
                InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                Collections.singletonList("prod"), 1, "ACTIVE", Instant.now());

        when(resources.search(any(InfrastructureResourceQuery.class), any())).thenAnswer(inv -> {
            InfrastructureResourceQuery q = inv.getArgument(0);
            if (q.getResourceTypes() != null && q.getResourceTypes().contains(InfrastructureResourceType.DATABASE)) {
                return new PageResult<InfrastructureResourceGroupVO>(1L, Collections.singletonList(dbVo));
            }
            return new PageResult<InfrastructureResourceGroupVO>(25L, Arrays.asList(tbl1, tbl2));
        });
        InfrastructureRelatedConnectionVO rel = new InfrastructureRelatedConnectionVO(
                "conn-db-prod", "prod-trade-mysql", "ALIYUN");
        when(resources.detail(eq("rk-db-trade"), any())).thenReturn(detailVo(
                dbVo, Collections.<InfrastructureResourceLocationVO>emptyList(), Collections.singletonList(rel)));
        when(connections.findById("conn-db-prod")).thenReturn(InfrastructureConnectionVO.builder()
                .connectionId("conn-db-prod")
                .displayName("prod-trade-mysql")
                .productType("MYSQL")
                .environment("prod")
                .endpointSummary("rm-trade-prod.mysql.rds.aliyuncs.com:3306")
                .principalSummary("prod_admin")
                .healthState("HEALTHY")
                .build());

        InfrastructureResourcePanelVO.Section sec = new InfrastructureResourcePanelVO.Section(
                "overview", "数据库概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                Arrays.asList(
                        new InfrastructureResourcePanelVO.Entry("状态", "ONLINE", null, InfrastructureResourcePanelVO.EntryState.OK),
                        new InfrastructureResourcePanelVO.Entry("字符集", "utf8mb4", null, InfrastructureResourcePanelVO.EntryState.NEUTRAL)),
                null, null, null, null);
        when(resources.detailPanels(eq("rk-db-trade"), eq("prod"), any()))
                .thenReturn(new InfrastructureResourcePanelVO("MYSQL_DATABASE",
                        System.currentTimeMillis(), 60, Collections.singletonList(sec)));

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class), connections, resources);

        // META 口径：托管连接 endpointSummary 必须脱敏为 null
        McpPrincipal metaKey = new McpPrincipal(
                "meta-sre", perms("infra:resource-locator:view", "infra:connection:view"), false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "k-meta-db",
                new McpCredentialPolicy(McpCredentialScope.META, null, null));
        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) invoker.invoke(
                metaKey, "infra_resources", "database-inspect",
                args("databaseName", "trade_db", "environment", "prod", "pageNum", 1, "pageSize", 2));

        assertEquals("trade_db", out.get("databaseName"));
        assertEquals("ONLINE", out.get("status"));
        assertEquals(Long.valueOf(25L), out.get("tableTotal"));
        assertEquals(Boolean.TRUE, out.get("hasMore"));
        assertEquals(2, ((List<?>) out.get("tables")).size());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> conns = (List<Map<String, Object>>) out.get("connections");
        assertEquals(1, conns.size());
        assertNull(conns.get(0).get("endpointSummary"), "database-inspect 托管连接必须严格经 McpCredentialPolicy 裁剪");
        assertNull(conns.get(0).get("principalSummary"));
    }

    // ───────────────────────── Action 4: index-inspect (ES + Milvus) ─────────────────────────

    @Test
    void indexInspectSupportsBothElasticsearchIndexAndMilvusCollection() {
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                resources);
        McpPrincipal p = new McpPrincipal("sre", perms("infra:resource-locator:view"), false);

        // 1) Elasticsearch INDEX
        InfrastructureResourceGroupVO esGroup = new InfrastructureResourceGroupVO(
                "rk-es-orders", "orders_v2",
                InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INDEX,
                Collections.singletonList("prod"), 1, "ACTIVE", Instant.now());
        when(resources.detail(eq("rk-es-orders"), any())).thenReturn(detailVo(
                esGroup, Collections.<InfrastructureResourceLocationVO>emptyList(), Collections.<InfrastructureRelatedConnectionVO>emptyList()));
        InfrastructureResourcePanelVO.Section esOverview = new InfrastructureResourcePanelVO.Section(
                "overview", "索引概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                Arrays.asList(
                        new InfrastructureResourcePanelVO.Entry("健康", "green", null, InfrastructureResourcePanelVO.EntryState.OK),
                        new InfrastructureResourcePanelVO.Entry("状态", "open", null, InfrastructureResourcePanelVO.EntryState.OK),
                        new InfrastructureResourcePanelVO.Entry("主分片", "6", null, InfrastructureResourcePanelVO.EntryState.NEUTRAL),
                        new InfrastructureResourcePanelVO.Entry("副本分片", "1", null, InfrastructureResourcePanelVO.EntryState.NEUTRAL),
                        new InfrastructureResourcePanelVO.Entry("文档数", "1,234,567", null, InfrastructureResourcePanelVO.EntryState.NEUTRAL),
                        new InfrastructureResourcePanelVO.Entry("存储", "2.5 GB", null, InfrastructureResourcePanelVO.EntryState.NEUTRAL)),
                null, null, null, null);
        InfrastructureResourcePanelVO.Section esAliases = new InfrastructureResourcePanelVO.Section(
                "aliases", "别名", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, Collections.singletonList("别名"),
                Collections.singletonList(Collections.singletonList("orders_live")), null);
        when(resources.detailPanels(eq("rk-es-orders"), eq("prod"), any()))
                .thenReturn(new InfrastructureResourcePanelVO("ELASTICSEARCH_INDEX",
                        System.currentTimeMillis(), 60, Arrays.asList(esOverview, esAliases)));
        when(resources.indexMapping(eq("rk-es-orders"), eq("prod"), any()))
                .thenReturn(new InfrastructureResourceDefinitionVO(
                        "{\"settings\":{\"index\":{\"number_of_shards\":\"6\",\"number_of_replicas\":\"1\",\"refresh_interval\":\"5s\"}},"
                                + "\"mappings\":{\"properties\":{\"orderId\":{\"type\":\"keyword\"},\"title\":{\"type\":\"text\",\"analyzer\":\"ik_max_word\"}}}}"));

        @SuppressWarnings("unchecked")
        Map<String, Object> esResp = (Map<String, Object>) invoker.invoke(
                p, "infra_resources", "index-inspect",
                args("resourceKey", "rk-es-orders", "environment", "prod"));
        assertEquals("ELASTICSEARCH_INDEX", esResp.get("kind"));
        assertEquals("green", esResp.get("health"));
        assertEquals(Integer.valueOf(6), esResp.get("primaryShards"));
        assertEquals(Long.valueOf(1234567L), esResp.get("docsCount"));
        assertEquals(Long.valueOf(Math.round(2.5 * 1024 * 1024 * 1024)), esResp.get("storeBytes"));
        assertEquals(Collections.singletonList("orders_live"), esResp.get("aliases"));
        assertEquals(Integer.valueOf(2), esResp.get("mappingFieldCount"));

        // 2) Milvus COLLECTION
        InfrastructureResourceGroupVO mvGroup = new InfrastructureResourceGroupVO(
                "rk-mv-kb", "kb_embeddings",
                InfrastructureProductType.MILVUS, InfrastructureResourceType.COLLECTION,
                Collections.singletonList("qa"), 1, "ACTIVE", Instant.now());
        when(resources.detail(eq("rk-mv-kb"), any())).thenReturn(detailVo(
                mvGroup, Collections.<InfrastructureResourceLocationVO>emptyList(), Collections.<InfrastructureRelatedConnectionVO>emptyList()));
        InfrastructureResourcePanelVO.Section mvOverview = new InfrastructureResourcePanelVO.Section(
                "collection", "集合概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                Arrays.asList(
                        new InfrastructureResourcePanelVO.Entry("加载状态", "Loaded", null, InfrastructureResourcePanelVO.EntryState.OK),
                        new InfrastructureResourcePanelVO.Entry("行数", "88,000", null, InfrastructureResourcePanelVO.EntryState.NEUTRAL),
                        new InfrastructureResourcePanelVO.Entry("分区列表", "_default, p_2026", null, InfrastructureResourcePanelVO.EntryState.NEUTRAL)),
                null, null, null, null);
        InfrastructureResourcePanelVO.Section mvSchema = new InfrastructureResourcePanelVO.Section(
                "schema", "Schema", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("字段", "类型", "维度", "主键"),
                Arrays.asList(
                        Arrays.asList("doc_id", "INT64", "—", "是"),
                        Arrays.asList("embedding", "FLOAT_VECTOR", "1536", "否")),
                null);
        InfrastructureResourcePanelVO.Section mvIndexes = new InfrastructureResourcePanelVO.Section(
                "indexes", "索引", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("索引名", "字段", "索引类型 (index_type)", "度量类型 (metric_type)"),
                Collections.singletonList(Arrays.asList("idx_emb", "embedding", "HNSW", "COSINE")),
                null);
        when(resources.detailPanels(eq("rk-mv-kb"), eq("qa"), any()))
                .thenReturn(new InfrastructureResourcePanelVO("MILVUS_COLLECTION",
                        System.currentTimeMillis(), 60, Arrays.asList(mvOverview, mvSchema, mvIndexes)));

        @SuppressWarnings("unchecked")
        Map<String, Object> mvResp = (Map<String, Object>) invoker.invoke(
                p, "infra_resources", "index-inspect",
                args("resourceKey", "rk-mv-kb", "environment", "qa"));
        assertEquals("MILVUS_COLLECTION", mvResp.get("kind"));
        assertEquals("Loaded", mvResp.get("loadState"));
        assertEquals(Long.valueOf(88000L), mvResp.get("entityCount"));
        assertEquals(Integer.valueOf(1536), mvResp.get("vectorDimension"));
        assertEquals("HNSW", mvResp.get("indexType"));
        assertEquals("COSINE", mvResp.get("metricType"));
        assertEquals(Arrays.asList("_default", "p_2026"), mvResp.get("partitions"));
        assertEquals(2, ((List<?>) mvResp.get("schemaFields")).size());
    }

    // ───────────────────────── Action 5: connection-impact ─────────────────────────

    @Test
    void connectionImpactAggregatesResourcesRedactsSecretConfigRefsAndRespectsMetaAndBudget() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        InfrastructureConnectionRelationService relation = mock(InfrastructureConnectionRelationService.class);
        InfrastructureConfigCenterService configCenter = mock(InfrastructureConfigCenterService.class);

        InfrastructureConnectionVO prodConn = InfrastructureConnectionVO.builder()
                .connectionId("conn-mysql-prod")
                .displayName("prod-trade-mysql")
                .productType("MYSQL")
                .environment("prod")
                .endpointSummary("rm-prod-trade.mysql.rds.aliyuncs.com:3306")
                .principalSummary("prod_rw_user")
                .healthState("HEALTHY")
                .connectivityStatus("REACHABLE")
                .build();
        when(connections.findById("conn-mysql-prod")).thenReturn(prodConn);
        when(relation.relatedResourcesPage("conn-mysql-prod", 50, true)).thenReturn(
                new InfrastructureConnectionRelatedResourcesVO(2, false, Arrays.asList(
                        new InfrastructureConnectionRelatedResourceVO("rk-1", "t_order", "t_order", "MYSQL",
                                Collections.singletonList("prod"), 1),
                        new InfrastructureConnectionRelatedResourceVO("rk-2", "t_pay", "t_pay", "MYSQL",
                                Collections.singletonList("prod"), 1))));
        when(relation.relatedConfigs("conn-mysql-prod")).thenReturn(Collections.singletonList(
                new InfrastructureConnectionRelatedConfigVO("ns-prod", "prod", "DEFAULT_GROUP",
                        "mysql_trade_conn.properties", "properties", "prod")));

        when(configCenter.listNamespaces()).thenReturn(Collections.singletonList(
                InfrastructureConfigNamespaceVO.builder()
                        .namespaceId("ns-prod").namespaceName("prod").environment("prod")
                        .configCount(2).scope("REGISTERED").build()));
        when(configCenter.listConfigs(eq("ns-prod"), isNull(), isNull(), eq(1), anyInt()))
                .thenReturn(new PageResult<InfrastructureConfigEntryVO>(2L, Arrays.asList(
                        InfrastructureConfigEntryVO.builder().dataId("order-service.yml").group("APP").build(),
                        InfrastructureConfigEntryVO.builder().dataId("secret-service.properties").group("APP").build())));
        when(configCenter.getConfig("ns-prod", "APP", "order-service.yml")).thenReturn(
                InfrastructureConfigContentVO.builder()
                        .namespaceId("ns-prod").group("APP").dataId("order-service.yml")
                        .content("spring.datasource.ref=mysql_trade_conn.properties\napp.name=order")
                        .build());
        when(configCenter.getConfig("ns-prod", "APP", "secret-service.properties")).thenReturn(
                InfrastructureConfigContentVO.builder()
                        .namespaceId("ns-prod").group("APP").dataId("secret-service.properties")
                        .content("jdbc.url=jdbc:mysql://rm-prod-trade.mysql.rds.aliyuncs.com:3306/db?password=SuperSecret999\n")
                        .build());

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class), connections,
                mock(InfrastructureResourceLocatorService.class), configCenter, null, null);
        invoker.setRelationService(relation);

        // 1) 全权限调用：命中 2 份业务配置，其中含 password 的行必须 redacted=true 且 snippet=null（绝不泄露 SuperSecret999）
        McpPrincipal fullP = new McpPrincipal("sre",
                perms("infra:connection:view", "infra:resource-locator:view", "infra:config:view"), false);
        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) invoker.invoke(
                fullP, "infra_topology", "connection-impact",
                args("connectionId", "conn-mysql-prod"));

        assertEquals("HIGH", out.get("impactLevel"));
        @SuppressWarnings("unchecked")
        Map<String, Object> hosted = (Map<String, Object>) out.get("hostedResources");
        assertEquals(Integer.valueOf(2), hosted.get("total"));
        @SuppressWarnings("unchecked")
        Map<String, Integer> byPt = (Map<String, Integer>) hosted.get("byProductType");
        assertEquals(Integer.valueOf(2), byPt.get("MYSQL"));

        @SuppressWarnings("unchecked")
        Map<String, Object> refs = (Map<String, Object>) out.get("businessConfigRefs");
        assertEquals("OK", refs.get("status"));
        assertEquals(Integer.valueOf(2), refs.get("matchedCount"));
        assertFalse(String.valueOf(refs).contains("SuperSecret999"), "明文密码绝不能出现在业务配置引用片段里");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> refItems = (List<Map<String, Object>>) refs.get("items");
        boolean verifiedSecretRowRedacted = false;
        for (Map<String, Object> item : refItems) {
            if ("secret-service.properties".equals(item.get("dataId"))) {
                assertEquals(Boolean.TRUE, item.get("redacted"));
                assertNull(item.get("snippet"));
                verifiedSecretRowRedacted = true;
            }
        }
        assertTrue(verifiedSecretRowRedacted);

        // 2) META 档：不得把隐藏的 host 加入 searchTerms，且不匹配隐藏 host
        McpPrincipal metaP = new McpPrincipal("meta",
                perms("infra:connection:view", "infra:resource-locator:view", "infra:config:view"), false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "k-meta-imp",
                new McpCredentialPolicy(McpCredentialScope.META, null, null));
        @SuppressWarnings("unchecked")
        Map<String, Object> metaOut = (Map<String, Object>) invoker.invoke(
                metaP, "infra_topology", "connection-impact",
                args("connectionId", "conn-mysql-prod"));
        @SuppressWarnings("unchecked")
        Map<String, Object> metaRefs = (Map<String, Object>) metaOut.get("businessConfigRefs");
        assertFalse(String.valueOf(metaRefs.get("searchTerms")).contains("rm-prod-trade.mysql.rds.aliyuncs.com"),
                "META 档绝不得使用隐藏的 host 作为搜索词泄露端点");

        // 3) 无 infra:config:view 权限：诚实降级为 PERMISSION_DENIED
        McpPrincipal noCfgP = new McpPrincipal("no-cfg",
                perms("infra:connection:view", "infra:resource-locator:view"), false);
        @SuppressWarnings("unchecked")
        Map<String, Object> noCfgOut = (Map<String, Object>) invoker.invoke(
                noCfgP, "infra_topology", "connection-impact",
                args("connectionId", "conn-mysql-prod"));
        @SuppressWarnings("unchecked")
        Map<String, Object> noCfgRefs = (Map<String, Object>) noCfgOut.get("businessConfigRefs");
        assertEquals("PERMISSION_DENIED", noCfgRefs.get("status"));
    }

    // ───────────────────────── Action 6: namespace-drift ─────────────────────────

    @Test
    void namespaceDriftComparesMd5InParallelZeroPlaintextAndEnforcesLimit() {
        InfrastructureConfigCenterService configCenter = mock(InfrastructureConfigCenterService.class);
        final CountDownLatch bothListed = new CountDownLatch(2);

        when(configCenter.listConfigs(eq("ns-qa"), isNull(), isNull(), eq(1), anyInt())).thenAnswer(inv -> {
            bothListed.countDown();
            assertTrue(bothListed.await(3, TimeUnit.SECONDS), "两侧命名空间目录必须并行拉取");
            return new PageResult<InfrastructureConfigEntryVO>(4L, Arrays.asList(
                    InfrastructureConfigEntryVO.builder().group("APP").dataId("same.yml").md5("aaa111").sizeBytes(100L).build(),
                    InfrastructureConfigEntryVO.builder().group("APP").dataId("changed.yml").md5("bbb111").sizeBytes(200L).build(),
                    InfrastructureConfigEntryVO.builder().group("APP").dataId("qa-only.yml").md5("ccc111").sizeBytes(50L).build(),
                    InfrastructureConfigEntryVO.builder().group("APP").dataId("nomd5.yml").md5(null).sizeBytes(80L).build()));
        });
        when(configCenter.listConfigs(eq("ns-prod"), isNull(), isNull(), eq(1), anyInt())).thenAnswer(inv -> {
            bothListed.countDown();
            assertTrue(bothListed.await(3, TimeUnit.SECONDS), "两侧命名空间目录必须并行拉取");
            return new PageResult<InfrastructureConfigEntryVO>(4L, Arrays.asList(
                    InfrastructureConfigEntryVO.builder().group("APP").dataId("same.yml").md5("AAA111").sizeBytes(100L).build(),
                    InfrastructureConfigEntryVO.builder().group("APP").dataId("changed.yml").md5("bbb222").sizeBytes(240L).build(),
                    InfrastructureConfigEntryVO.builder().group("APP").dataId("prod-only.yml").md5("ddd111").sizeBytes(90L).build(),
                    InfrastructureConfigEntryVO.builder().group("APP").dataId("nomd5.yml").md5(null).sizeBytes(80L).build()));
        });

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                configCenter, null, null);
        McpPrincipal p = new McpPrincipal("sre", perms("infra:config:view"), false);

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) invoker.invoke(
                p, "infra_config_center", "namespace-drift",
                args("leftNamespaceId", "ns-qa", "rightNamespaceId", "ns-prod"));

        assertEquals(Integer.valueOf(1), out.get("onlyInLeftCount"));
        assertEquals(Integer.valueOf(1), out.get("onlyInRightCount"));
        assertEquals(Integer.valueOf(1), out.get("contentChangedCount"));
        assertEquals(Integer.valueOf(1), out.get("identicalCount"));
        assertEquals(Integer.valueOf(1), out.get("md5UnknownCount"));
        assertEquals(Boolean.TRUE, out.get("drifted"));
        assertEquals(Boolean.FALSE, out.get("truncated"));
        // 严格只读零明文：绝不调用 getConfig 拉原文
        verify(configCenter, never()).getConfig(anyString(), anyString(), anyString());

        // 负控：limit > 200 必须 -32602
        McpException overLimit = assertThrows(McpException.class, () -> invoker.invoke(
                p, "infra_config_center", "namespace-drift",
                args("leftNamespaceId", "ns-qa", "rightNamespaceId", "ns-prod", "limit", 201)));
        assertEquals(-32602, overLimit.getCode());

        // 负控：命名空间作用域收窄时，跨出作用域的命名空间必须被拒绝（-32003）
        McpPrincipal scopedNs = new McpPrincipal("scoped", perms("infra:config:view"), false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "k-ns",
                new McpCredentialPolicy(McpCredentialScope.FULL, null,
                        new HashSet<String>(Collections.singletonList("ns-qa"))));
        McpException nsDenied = assertThrows(McpException.class, () -> invoker.invoke(
                scopedNs, "infra_config_center", "namespace-drift",
                args("leftNamespaceId", "ns-qa", "rightNamespaceId", "ns-prod")));
        assertEquals(-32003, nsDenied.getCode());
    }

    @Test
    void connectionImpactStopsCleanlyWithin1500msBudgetWhenConfigCenterIsSlow() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        InfrastructureConnectionRelationService relation = mock(InfrastructureConnectionRelationService.class);
        InfrastructureConfigCenterService configCenter = mock(InfrastructureConfigCenterService.class);

        InfrastructureConnectionVO conn = InfrastructureConnectionVO.builder()
                .connectionId("conn-slow-1")
                .displayName("qa-slow-mysql")
                .productType("MYSQL")
                .environment("qa")
                .endpointSummary("mysql-slow.internal:3306")
                .healthState("HEALTHY")
                .build();
        when(connections.findById("conn-slow-1")).thenReturn(conn);
        when(relation.relatedResourcesPage("conn-slow-1", 50, true)).thenReturn(
                new InfrastructureConnectionRelatedResourcesVO(0, false,
                        Collections.<InfrastructureConnectionRelatedResourceVO>emptyList()));
        when(relation.relatedConfigs("conn-slow-1")).thenReturn(
                Collections.<InfrastructureConnectionRelatedConfigVO>emptyList());
        when(configCenter.listNamespaces()).thenReturn(Collections.singletonList(
                InfrastructureConfigNamespaceVO.builder()
                        .namespaceId("ns-qa").namespaceName("qa").environment("qa")
                        .configCount(10).scope("REGISTERED").build()));
        List<InfrastructureConfigEntryVO> slowEntries = new ArrayList<InfrastructureConfigEntryVO>();
        for (int i = 0; i < 12; i++) {
            slowEntries.add(InfrastructureConfigEntryVO.builder()
                    .group("APP").dataId("slow-" + i + ".yml").build());
        }
        when(configCenter.listConfigs(eq("ns-qa"), isNull(), isNull(), eq(1), anyInt()))
                .thenReturn(new PageResult<InfrastructureConfigEntryVO>(12L, slowEntries));
        when(configCenter.getConfig(eq("ns-qa"), eq("APP"), anyString())).thenAnswer(inv -> {
            try {
                Thread.sleep(900L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return null;
            }
            return InfrastructureConfigContentVO.builder()
                    .namespaceId("ns-qa").group("APP").dataId(inv.getArgument(2))
                    .content("host=mysql-slow.internal:3306").build();
        });

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class), connections,
                mock(InfrastructureResourceLocatorService.class), configCenter, null, null);
        invoker.setRelationService(relation);

        McpPrincipal p = new McpPrincipal("sre",
                perms("infra:connection:view", "infra:resource-locator:view", "infra:config:view"), false);
        long t0 = System.currentTimeMillis();
        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) invoker.invoke(
                p, "infra_topology", "connection-impact",
                args("connectionId", "conn-slow-1"));
        long elapsed = System.currentTimeMillis() - t0;

        assertTrue(elapsed < 3_000L, "connection-impact 必须在 1,500ms 预算附近收敛，实际=" + elapsed + "ms");
        @SuppressWarnings("unchecked")
        Map<String, Object> refs = (Map<String, Object>) out.get("businessConfigRefs");
        assertEquals("PARTIAL_TIMEOUT", refs.get("status"));
        assertEquals(Boolean.TRUE, refs.get("budgetExhausted"));
        assertEquals(Boolean.TRUE, refs.get("truncated"));
    }

    @Test
    void topicHealthPanelTableParsesOnlineClientsAndRocketMqQueueCountVariant() {
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        InfrastructureResourceGroupVO topicGroup = new InfrastructureResourceGroupVO(
                "rk-rmq-2", "TOPIC_NOTIFY",
                InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.TOPIC,
                Collections.singletonList("qa"), 1, "ACTIVE", Instant.now());
        when(resources.detail(eq("rk-rmq-2"), any())).thenReturn(detailVo(
                topicGroup, Collections.<InfrastructureResourceLocationVO>emptyList(),
                Collections.<InfrastructureRelatedConnectionVO>emptyList()));

        InfrastructureResourcePanelVO.Section topicSec = new InfrastructureResourcePanelVO.Section(
                "topic", "Topic 概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                Collections.singletonList(
                        new InfrastructureResourcePanelVO.Entry("分区/队列数", "16", null,
                                InfrastructureResourcePanelVO.EntryState.NEUTRAL)),
                null, null, null, null);
        InfrastructureResourcePanelVO.Section groupsSec = new InfrastructureResourcePanelVO.Section(
                "groups", "关联消费组", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("消费组", "状态", "客户端IP", "总堆积"),
                Collections.singletonList(Arrays.asList("GID_NOTIFY", "ONLINE", "10.1.2.3, /10.1.2.4", "0")),
                null);
        when(resources.detailPanels(eq("rk-rmq-2"), eq("qa"), any()))
                .thenReturn(new InfrastructureResourcePanelVO("ROCKETMQ_TOPIC",
                        System.currentTimeMillis(), 60, Arrays.asList(topicSec, groupsSec)));

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                resources);
        McpPrincipal p = new McpPrincipal("sre", perms("infra:resource-locator:view"), false);
        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) invoker.invoke(
                p, "infra_resources", "topic-health",
                args("resourceKey", "rk-rmq-2", "environment", "qa"));

        assertEquals(Integer.valueOf(16), out.get("partitionCount"));
        assertEquals("HEALTHY", out.get("healthStatus"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups = (List<Map<String, Object>>) out.get("consumerGroups");
        assertEquals(1, groups.size());
        assertEquals("ONLINE", groups.get(0).get("state"));
        assertEquals(Long.valueOf(0L), groups.get(0).get("lag"));
        assertEquals(Arrays.asList("10.1.2.3", "10.1.2.4"), groups.get(0).get("onlineClients"));
    }

    // ───────────────────────── Resumable Tasks: Progress, Idempotent get, Cross-instance list & cancel ─────────────────────────

    @Test
    void resumableTaskReportsProgressSupportsIdempotentGetCrossInstanceListAndRemoteCancel() throws Exception {
        InMemoryInfrastructureCache sharedCache = new InMemoryInfrastructureCache();
        ObjectMapper om = new ObjectMapper();
        McpProperties props = new McpProperties();
        McpProperties.Key keyA = new McpProperties.Key();
        keyA.setName("owner-a");
        keyA.setToken("tok-a");
        keyA.setPermissions(Collections.singletonList("infra:resource-locator:view"));
        McpProperties.Key keyB = new McpProperties.Key();
        keyB.setName("owner-b");
        keyB.setToken("tok-b");
        keyB.setPermissions(Collections.singletonList("infra:resource-locator:view"));
        props.setKeys(Arrays.asList(keyA, keyB));
        McpAccessService access = new McpAccessService(props, new NoOpInfrastructureAuditLogger());

        // 1) Progress + Idempotent tasks/get + Cross-instance tasks/list
        final CountDownLatch allowFinish = new CountDownLatch(1);
        McpToolDispatcher progressDispatcher = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments) {
                Map<String, Object> partial = new LinkedHashMap<String, Object>();
                partial.put("matchedSoFar", Integer.valueOf(3));
                McpTaskStore.reportProgress("scanning_shards", 3, 10, "cursor-3", partial);
                try {
                    allowFinish.await(6, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new java.util.concurrent.CancellationException("interrupted");
                }
                McpTaskStore.reportProgress("finalizing", 10, 10, null, null);
                Map<String, Object> done = new LinkedHashMap<String, Object>();
                done.put("records", Collections.singletonList("ok-row"));
                return done;
            }
        };

        McpJsonRpcHandler instA = new McpJsonRpcHandler(
                new McpToolRegistry(), access, progressDispatcher, om, null, null, props, "/mcp", sharedCache)
                .useSoftBudgetForTest(120L);
        McpJsonRpcHandler instB = new McpJsonRpcHandler(
                new McpToolRegistry(), access, progressDispatcher, om, null, null, props, "/mcp", sharedCache)
                .useSoftBudgetForTest(120L);

        String callReq = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{"
                + "\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\",\"keyword\":\"x\"}}}";
        Object asyncResp = instA.handle(callReq, "Bearer tok-a");
        String taskId = extractTaskId(String.valueOf(asyncResp));
        assertNotNull(taskId, "超 2s 任务必须返回 taskId");

        // 跨实例 B 调 tasks/get 必须看到实时进度元数据
        @SuppressWarnings("unchecked")
        Map<String, Object> runningResp = (Map<String, Object>) instB.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tasks/get\",\"params\":{\"taskId\":\"" + taskId + "\"}}",
                "Bearer tok-a");
        @SuppressWarnings("unchecked")
        Map<String, Object> runningResult = (Map<String, Object>) runningResp.get("result");
        assertEquals("RUNNING", runningResult.get("status"));
        assertEquals("scanning_shards", runningResult.get("phase"));
        assertEquals(30, ((Number) runningResult.get("progressPct")).intValue());
        assertEquals(3L, ((Number) runningResult.get("processed")).longValue());
        assertEquals(10L, ((Number) runningResult.get("total")).longValue());
        assertEquals("cursor-3", runningResult.get("resumeCursor"));
        assertNotNull(runningResult.get("partialResult"));
        assertNotNull(runningResult.get("elapsedMs"));
        assertNotNull(runningResult.get("updatedAt"));

        // 跨实例 B 调 tasks/list：owner-a 可见，owner-b 隔离不可见
        @SuppressWarnings("unchecked")
        Map<String, Object> listForA = (Map<String, Object>) instB.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tasks/list\",\"params\":{}}",
                "Bearer tok-a");
        assertTrue(String.valueOf(listForA).contains(taskId), "跨实例 tasks/list 必须看到本属主任务");
        @SuppressWarnings("unchecked")
        Map<String, Object> listForB = (Map<String, Object>) instB.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tasks/list\",\"params\":{}}",
                "Bearer tok-b");
        assertFalse(String.valueOf(listForB).contains(taskId), "跨实例 tasks/list 必须严格按 ownerKeyId 隔离");

        // 放行完成并验证幂等 tasks/get（连读两次不丢失；显式 consume=true 后才删除）
        allowFinish.countDown();
        Map<String, Object> done1 = waitForStatus(instB, taskId, "Bearer tok-a", "SUCCEEDED", 4_000L);
        assertEquals("SUCCEEDED", done1.get("status"));
        assertTrue(String.valueOf(done1.get("result")).contains("ok-row"));

        @SuppressWarnings("unchecked")
        Map<String, Object> done2 = (Map<String, Object>) ((Map<String, Object>) instB.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tasks/get\",\"params\":{\"taskId\":\"" + taskId + "\"}}",
                "Bearer tok-a")).get("result");
        assertEquals("SUCCEEDED", done2.get("status"), "默认 tasks/get 必须幂等，网络重试不得丢失已完成结果");
        assertTrue(String.valueOf(done2.get("result")).contains("ok-row"));

        // 显式 consume=true 取走后删除
        @SuppressWarnings("unchecked")
        Map<String, Object> consumed = (Map<String, Object>) ((Map<String, Object>) instB.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tasks/get\",\"params\":{\"taskId\":\"" + taskId + "\",\"consume\":true}}",
                "Bearer tok-a")).get("result");
        assertEquals("SUCCEEDED", consumed.get("status"));
        String afterConsume = String.valueOf(instB.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tasks/get\",\"params\":{\"taskId\":\"" + taskId + "\"}}",
                "Bearer tok-a"));
        assertTrue(afterConsume.contains("不存在或已过期"), "显式 consume=true 后任务应被移除");

        // 2) 跨实例 tasks/cancel：A 跑慢任务，B 调 tasks/cancel → 远端 A 的工作线程与 CancelContext 实际停止
        final CountDownLatch workerStoppedByCancel = new CountDownLatch(1);
        McpToolDispatcher slowCancelable = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments) {
                try {
                    for (int i = 0; i < 200; i++) {
                        InfrastructureCancelContext.checkCancelled();
                        Thread.sleep(50L);
                    }
                    return Collections.singletonMap("done", Boolean.TRUE);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    workerStoppedByCancel.countDown();
                    throw new java.util.concurrent.CancellationException("interrupted");
                } catch (java.util.concurrent.CancellationException ex) {
                    workerStoppedByCancel.countDown();
                    throw ex;
                }
            }
        };
        McpJsonRpcHandler nodeA = new McpJsonRpcHandler(
                new McpToolRegistry(), access, slowCancelable, om, null, null, props, "/mcp", sharedCache)
                .useSoftBudgetForTest(120L);
        McpJsonRpcHandler nodeB = new McpJsonRpcHandler(
                new McpToolRegistry(), access, slowCancelable, om, null, null, props, "/mcp", sharedCache)
                .useSoftBudgetForTest(120L);

        String taskToCancel = extractTaskId(String.valueOf(nodeA.handle(callReq, "Bearer tok-a")));
        assertNotNull(taskToCancel);
        Object cancelResp = nodeB.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"tasks/cancel\",\"params\":{\"taskId\":\"" + taskToCancel + "\"}}",
                "Bearer tok-a");
        assertTrue(String.valueOf(cancelResp).contains("CANCELLED"), "跨实例取消必须回 CANCELLED：" + cancelResp);
        assertTrue(workerStoppedByCancel.await(3, TimeUnit.SECONDS),
                "跨实例 tasks/cancel 必须实际中断远端实例 A 上的运行中工作线程");

        @SuppressWarnings("unchecked")
        Map<String, Object> cancelledSnap = (Map<String, Object>) ((Map<String, Object>) nodeA.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tasks/get\",\"params\":{\"taskId\":\"" + taskToCancel + "\"}}",
                "Bearer tok-a")).get("result");
        assertEquals("CANCELLED", cancelledSnap.get("status"));
        assertEquals(Boolean.TRUE, cancelledSnap.get("cancelRequested"));
    }

    @Test
    void oversizedResultAbove512KbPreservesStructuredPreviewTotalBytesAndHint() {
        InMemoryInfrastructureCache shared = new InMemoryInfrastructureCache();
        ObjectMapper om = new ObjectMapper();
        McpTaskStore writer = new McpTaskStore(shared, om);
        McpTaskStore reader = new McpTaskStore(shared, om);

        McpTaskStore.Task task = writer.create("infra_resources.search", "owner-1");
        List<Map<String, Object>> bigRows = new ArrayList<Map<String, Object>>();
        StringBuilder pad = new StringBuilder();
        for (int i = 0; i < 400; i++) {
            pad.append("payload-");
        }
        String chunk = pad.toString();
        for (int i = 0; i < 250; i++) {
            Map<String, Object> r = new LinkedHashMap<String, Object>();
            r.put("id", Integer.valueOf(i));
            r.put("body", chunk);
            bigRows.add(r);
        }
        Map<String, Object> hugePayload = new LinkedHashMap<String, Object>();
        hugePayload.put("records", bigRows);
        hugePayload.put("total", Integer.valueOf(250));
        writer.succeed(task, hugePayload);

        McpTaskStore.Task remote = reader.getForOwner(task.taskId, "owner-1");
        assertNotNull(remote);
        assertEquals(McpTaskStore.Status.SUCCEEDED, remote.status);
        @SuppressWarnings("unchecked")
        Map<String, Object> res = (Map<String, Object>) remote.result;
        assertEquals(Boolean.TRUE, res.get("truncated"));
        assertEquals("RESULT_TOO_LARGE", res.get("reasonCode"));
        assertTrue(((Number) res.get("totalBytes")).longValue() > McpTaskStore.MAX_SERIALIZED_RESULT_BYTES);
        assertNotNull(res.get("preview"), "超 512KB 结果必须保留结构化 preview");
        assertNotNull(res.get("hint"), "超 512KB 结果必须提供可行动 hint");
    }

    // ───────────────────────── JSON-RPC Batch cap & shared deadline budget ─────────────────────────

    @Test
    void jsonRpcBatchRejectsOversizedBatchAndEnforcesSharedDeadlineBudget() {
        McpProperties props = new McpProperties();
        McpProperties.Key key = new McpProperties.Key();
        key.setName("batch-user");
        key.setToken("tok-batch");
        key.setPermissions(Collections.singletonList("infra:resource-locator:view"));
        props.setKeys(Collections.singletonList(key));
        McpAccessService access = new McpAccessService(props, new NoOpInfrastructureAuditLogger());

        final AtomicInteger invoked = new AtomicInteger(0);
        McpToolDispatcher slowEach = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments) {
                invoked.incrementAndGet();
                try {
                    Thread.sleep(150L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return Collections.singletonMap("ok", Boolean.TRUE);
            }
        };
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                new McpToolRegistry(), access, slowEach, new ObjectMapper());

        // 1) 超 20 条批请求必须直接返回单条 -32600 INVALID_REQUEST
        StringBuilder oversized = new StringBuilder("[");
        for (int i = 0; i < McpJsonRpcHandler.MAX_BATCH_SIZE + 1; i++) {
            if (i > 0) {
                oversized.append(',');
            }
            oversized.append("{\"jsonrpc\":\"2.0\",\"id\":").append(i).append(",\"method\":\"ping\"}");
        }
        oversized.append(']');
        Object rejected = handler.handle(oversized.toString(), "Bearer tok-batch");
        assertTrue(rejected instanceof Map, "超限批请求必须返回单条错误对象");
        @SuppressWarnings("unchecked")
        Map<String, Object> err = (Map<String, Object>) ((Map<String, Object>) rejected).get("error");
        assertEquals(Integer.valueOf(-32600), err.get("code"));

        // 2) 共享批量预算耗尽后，剩余项不得继续执行并返回 BATCH_BUDGET_EXCEEDED
        handler.useBatchBudgetForTest(250L);
        StringBuilder batch = new StringBuilder("[");
        for (int i = 1; i <= 5; i++) {
            if (i > 1) {
                batch.append(',');
            }
            batch.append("{\"jsonrpc\":\"2.0\",\"id\":").append(i)
                    .append(",\"method\":\"tools/call\",\"params\":{\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\",\"keyword\":\"k")
                    .append(i).append("\"}}}");
        }
        batch.append(']');
        Object batchResp = handler.handle(batch.toString(), "Bearer tok-batch");
        assertTrue(batchResp instanceof List);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> responses = (List<Map<String, Object>>) batchResp;
        assertEquals(5, responses.size());
        assertTrue(invoked.get() < 5, "共享预算耗尽后应短路剩余项，实际执行次数=" + invoked.get());
        boolean sawBudgetError = false;
        for (Map<String, Object> item : responses) {
            if (String.valueOf(item).contains("BATCH_BUDGET_EXCEEDED")) {
                sawBudgetError = true;
                break;
            }
        }
        assertTrue(sawBudgetError, "超预算项必须返回 BATCH_BUDGET_EXCEEDED：" + responses);
    }

    // ───────────────────────── Helpers ─────────────────────────

    private static InfrastructureResourceDetailVO detailVo(
            InfrastructureResourceGroupVO resource,
            List<InfrastructureResourceLocationVO> locations,
            List<InfrastructureRelatedConnectionVO> relatedConnections) {
        return new InfrastructureResourceDetailVO(
                resource,
                Collections.<InfrastructureResourceStructureVariantVO>emptyList(),
                locations,
                Collections.<InfrastructureResourceScanStateVO>emptyList(),
                null,
                Collections.<InfrastructureResourceLocationHealthVO>emptyList(),
                relatedConnections);
    }

    private static Set<String> perms(String... values) {
        return new HashSet<String>(Arrays.asList(values));
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> map = new HashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }

    private static String extractTaskId(String text) {
        Matcher m = Pattern.compile("taskId=(task-[a-f0-9]+)").matcher(text);
        return m.find() ? m.group(1) : null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> waitForStatus(
            McpJsonRpcHandler handler, String taskId, String auth, String expected, long maxMs) throws Exception {
        long deadline = System.currentTimeMillis() + maxMs;
        Map<String, Object> last = null;
        while (System.currentTimeMillis() < deadline) {
            Map<String, Object> resp = (Map<String, Object>) handler.handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":99,\"method\":\"tasks/get\",\"params\":{\"taskId\":\"" + taskId + "\"}}",
                    auth);
            last = (Map<String, Object>) resp.get("result");
            if (last != null && expected.equals(last.get("status"))) {
                return last;
            }
            Thread.sleep(60L);
        }
        return last;
    }
}
