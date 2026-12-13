package io.github.dengmeiluan.infra.cloud;

import org.junit.Test;

import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 判据自证：腾讯云错误体没有顶层 code，真实形状是
 * {@code {"Response":{"Error":{...}}}}，且被 {@code cloud.query} 包在 {@code result} 键下一层。
 * 线上曾把该形状记成 available:true（假成功），这里用生产实采样本钉死。
 */
public class InfrastructureResourceCloudDetailServiceTest {

    private static Map<String, Object> queryOf(Object payload) {
        Map<String, Object> query = new LinkedHashMap<String, Object>();
        query.put("available", Boolean.TRUE);
        query.put("result", payload);
        return query;
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO location(
            String env, io.github.dengmeiluan.infra.catalog.InfrastructureProviderType provider,
            String instanceId) {
        return new io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO(
                "rk", env, provider,
                io.github.dengmeiluan.infra.catalog.InfrastructureProductType.KAFKA,
                provider == io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS
                        ? "aliyun-prod" : "aliyun-prod-kafka",
                "cn-shanghai", instanceId, null, null, null, null, null, null,
                Collections.<String, String>emptyMap(), null);
    }

    @Test
    public void liveCardPrefersCloudLocationOverNacosForSameEnvironment() {
        // 2026-11-30 用户截图：Kafka 消费组同时有 NACOS(mse-*) 与 ALIYUN(alikafka_*)，
        // 旧实现取第一个 → mse-* → 走名字反查云 → 反查失败整卡报错。
        java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO> locations =
                Arrays.asList(
                        location("prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS,
                                "mse-2e1b1f50"),
                        location("prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.ALIYUN,
                                "alikafka_serverless-cn-x"));
        io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO picked =
                InfrastructureResourceCloudDetailService.pickLocation(locations, "prod");
        assertEquals("同环境内必须优先云实例坐标，别让 Nacos 触发名字反查",
                "alikafka_serverless-cn-x", picked.getInstanceId());
    }

    @Test
    public void liveCardFallsBackToNacosWhenNoCloudLocation() {
        java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO> locations =
                Collections.singletonList(
                        location("prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS,
                                "mse-2e1b1f50"));
        assertEquals("无云坐标时保留 Nacos 位置（按名字反查的既有兜底不能丢）",
                "mse-2e1b1f50",
                InfrastructureResourceCloudDetailService.pickLocation(locations, "prod").getInstanceId());
    }

    @Test
    public void liveCardKeepsSameEnvironmentOverForeignCloud() {
        java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO> locations =
                Arrays.asList(
                        location("prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS,
                                "mse-2e1b1f50"),
                        location("qa", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.ALIYUN,
                                "alikafka_serverless-cn-x"));
        assertEquals("异环境云不得压过同环境位置——会取到别的数据集",
                "mse-2e1b1f50",
                InfrastructureResourceCloudDetailService.pickLocation(locations, "prod").getInstanceId());
    }


    @Test
    public void multiCloudSameEnvironmentRequiresProviderAndNeverCrossesEnvironment() {
        java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO> locations =
                Arrays.asList(
                        location("prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.TENCENT,
                                "rmq-4zpzjzpoe"),
                        location("prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.ALIYUN,
                                "rmq-cn-smw4ddxst08"));
        java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO> candidates =
                new java.util.ArrayList<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO>();
        io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO picked =
                InfrastructureResourceCloudDetailService.pickLocation(locations, "prod", null, candidates);
        assertEquals("同环境多云必须把所有候选交给调用方选择", 2, candidates.size());
        assertEquals("rmq-4zpzjzpoe", picked.getInstanceId());
        assertEquals("指定 provider 后必须取该厂商实例",
                "rmq-cn-smw4ddxst08",
                InfrastructureResourceCloudDetailService.pickLocation(locations, "prod", "aliyun", null).getInstanceId());
        org.junit.Assert.assertNull("qa 请求不得静默回退到 prod 云坐标（本次用户实报的根因）",
                InfrastructureResourceCloudDetailService.pickLocation(locations, "qa", null, null));
        org.junit.Assert.assertNull("指定了不存在的厂商位置必须返回 null（上层报 PROVIDER_NOT_FOUND）",
                InfrastructureResourceCloudDetailService.pickLocation(locations, "prod", "tencent-x", null));
    }

    @Test
    public void pickLocationWithoutEnvironmentStillReturnsAllCloudCandidates() {
        java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO> locations =
                Arrays.asList(
                        location("prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.TENCENT,
                                "rmq-4zpzjzpoe"),
                        location("prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.ALIYUN,
                                "rmq-cn-smw4ddxst08"));
        java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO> candidates =
                new java.util.ArrayList<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO>();
        InfrastructureResourceCloudDetailService.pickLocation(locations, null, null, candidates);
        assertEquals("未带 environment 时也必须把全部云候选交给调用方（不能默认取第一条）", 2, candidates.size());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static java.util.List<Map<String, Object>> castList(Object value) {
        return (java.util.List<Map<String, Object>>) value;
    }

    @Test
    public void environmentHintReadsInstanceNameAndDetectsConflict() {
        assertEquals("实例名 uat2-rmq-5-tx 必须判定为 uat", "uat",
                InfrastructureResourceCloudDetailService.environmentHintOf("uat2-rmq-5-tx"));
        assertEquals("实例名 prd-rmq-bond 判定 prod", "prod",
                InfrastructureResourceCloudDetailService.environmentHintOf("prd-rmq-bond"));
        org.junit.Assert.assertNull("无环境线索的实例名不臆测",
                InfrastructureResourceCloudDetailService.environmentHintOf("rmq-4zpzjzpoe"));
    }

    @Test
    public void alikafkaProgressCarriesClientIpAsMemberAddress() {
        Map<String, Object> offset = map("brokerOffset", 10, "consumerOffset", 4, "partition", 0,
                "clientId", "consumer-grp-1", "clientIp", "/172.16.22.96", "memberId", "m-1");
        Map<String, Object> topic = map("topic", "t1", "offsetList", Arrays.asList(offset));
        Map<String, Object> progress = map("lastTimestamp", 1L, "topicList", map("topicList", Arrays.asList(topic)));
        Map<String, Object> out = map("result", map("result", map("consumerProgress", progress)));
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<String, Object> view = cast(out.get("view"));
        java.util.List<Map<String, Object>> members = castList(view.get("members"));
        assertEquals(1, members.size());
        assertEquals("172.16.22.96", members.get(0).get("ClientAddr"));
        assertEquals("172.16.22.96", members.get(0).get("ClientHost"));
    }

    @Test
    public void trocketClientTopicsBecomeGroupTopicLag() {
        Map<String, Object> topic = map("TopicName", "t1", "ConsumerLag", 3, "QueueNum", 4,
                "SubString", "*", "LastUpdateTime", 123L);
        Map<String, Object> out = map("result", map("result", map("topics", Arrays.asList(topic), "clientsScanned", 1)));
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<String, Object> view = cast(out.get("view"));
        java.util.List<Map<String, Object>> rows = castList(view.get("topicLag"));
        assertEquals(1, rows.size());
        assertEquals("t1", rows.get(0).get("TopicName"));
        assertEquals(3, ((Number) rows.get(0).get("ConsumerLag")).intValue());
        assertEquals("trocket-client-detail", view.get("topicLagSource"));
    }

    @Test
    public void rocketMqConsumerConnectionsBecomeMembersViewWithIp() {
        Map<String, Object> conn = map("clientId", "172.17.135.197@17392#1", "hostname", "172.17.135.197",
                "egressIp", "1.2.3.4", "language", "java", "version", "1.0", "messageModel", "CLUSTERING");
        Map<String, Object> data = map("connections", Arrays.asList(conn));
        Map<String, Object> out = map("result", map("result", map("data", data)));
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<String, Object> view = cast(out.get("view"));
        java.util.List<Map<String, Object>> members = castList(view.get("members"));
        assertEquals(1, members.size());
        assertEquals("172.17.135.197", members.get(0).get("ClientAddr"));
        assertEquals("java", members.get(0).get("Language"));
    }

    @Test
    public void trocketConsumerClientsBecomeMembersViewWithAddr() {
        Map<String, Object> client = map("ClientId", "11.139.244.247@75043#1", "ClientAddr", "11.139.244.247:58330",
                "Language", "JAVA", "Version", "V4_9_3", "ConsumerLag", 0);
        Map<String, Object> out = map("result", map("Response", map("Data", Arrays.asList(client))));
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<String, Object> view = cast(out.get("view"));
        java.util.List<Map<String, Object>> members = castList(view.get("members"));
        assertEquals(1, members.size());
        assertEquals("11.139.244.247:58330", members.get(0).get("ClientAddr"));
        assertEquals("JAVA", members.get(0).get("Language"));
    }

    @Test
    public void onsConsumerConnectionsBecomeMembersViewWithIp() {
        // 2026-11-30 用户实报「ONS 看不到消费者实例 IP」：OnsConsumerGetConnection 的
        // Data.ConnectionList.ConnectionDo[] 必须变成 members 行（此前误判无此接口）。
        Map<String, Object> conn = map("ClientId", "30.5.121.10@24813#1", "ClientAddr", "30.5.121.10:24813",
                "Language", "JAVA", "Version", "V4_8_0");
        Map<String, Object> body = map("Data", map("ConnectionList", map("ConnectionDo", Arrays.asList(conn))));
        Map<String, Object> out = map("result", map("result", body));
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<String, Object> view = cast(out.get("view"));
        java.util.List<Map<String, Object>> members = castList(view.get("members"));
        assertEquals(1, members.size());
        assertEquals("30.5.121.10:24813", members.get(0).get("ClientAddr"));
        assertEquals("JAVA", members.get(0).get("Language"));
        assertEquals("cloud-api", view.get("membersSource"));
    }

    @Test
    public void namespaceInfersEnvironmentForNacosOnlyLocation() {
        // 位置只记 mse-*（Nacos）时，命名空间 prd/qa/uat 是推断环境的锚点。
        InfrastructureResourceLocationVO prd = location("mse-2e1b1f50", "prd", "prd-config-nacos");
        InfrastructureResourceLocationVO qa = location("mse-5ac47200", "qa", "qa2-config-nacos");
        InfrastructureResourceLocationVO uat = location("mse-95a386b0", "uat", "uat2-config-nacos");
        assertEquals("prod", InfrastructureResourceCloudDetailService.inferEnvironmentFromLocation(prd));
        assertEquals("qa", InfrastructureResourceCloudDetailService.inferEnvironmentFromLocation(qa));
        assertEquals("uat", InfrastructureResourceCloudDetailService.inferEnvironmentFromLocation(uat));
    }

    private static InfrastructureResourceLocationVO location(String instanceId, String namespaceId, String instanceName) {
        return new InfrastructureResourceLocationVO(
                "rk", "prod", null, null, null, "cn-shanghai", instanceId, instanceName,
                null, namespaceId, namespaceId, null, null, null, null);
    }

    @Test
    public void duplicateNacosCandidatesAreNotAmbiguous() {
        // 2026-11-30：同环境同 provider 的重复 Nacos 行（配置中心多条目）不是可选差异；
        // 真正的多云/跨环境才算歧义。
        InfrastructureResourceLocationVO qa1 = new InfrastructureResourceLocationVO(
                "rk", "qa", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS, null,
                null, "cn-shanghai", "mse-5ac47200", "qa2-config-nacos", null, "qa", "qa",
                null, null, null, null);
        InfrastructureResourceLocationVO qa2 = new InfrastructureResourceLocationVO(
                "rk", "qa", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS, null,
                null, "cn-shanghai", "mse-5ac47200", "qa2-config-nacos", null, "qa", "qa",
                null, null, null, null);
        assertFalse("同环境同 provider 的重复行不是歧义",
                InfrastructureResourceCloudDetailService.ambiguousCandidates(Arrays.asList(qa1, qa2)));
        InfrastructureResourceLocationVO uat = new InfrastructureResourceLocationVO(
                "rk", "uat", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS, null,
                null, "cn-shanghai", "mse-95a386b0", "uat2-config-nacos", null, "uat", "uat",
                null, null, null, null);
        assertTrue("跨环境必须歧义",
                InfrastructureResourceCloudDetailService.ambiguousCandidates(Arrays.asList(qa1, uat)));
        InfrastructureResourceLocationVO aliyunProd = new InfrastructureResourceLocationVO(
                "rk", "prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.ALIYUN, null,
                null, "cn-shanghai", "rmq-cn-1wy4lxloi03", "prd-rmq-trade", null, null, null,
                null, null, null, null);
        InfrastructureResourceLocationVO tencentProd = new InfrastructureResourceLocationVO(
                "rk", "prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.TENCENT, null,
                null, "ap-shanghai", "rmq-482gqe327", "qa2-rmq-5-tx", null, null, null,
                null, null, null, null);
        assertTrue("同环境多云必须歧义",
                InfrastructureResourceCloudDetailService.ambiguousCandidates(
                        Arrays.asList(aliyunProd, tencentProd)));
    }

    @Test
    public void trocketTopicViewCarriesSubscriptionsTable() {
        // 2026-11-30 用户截图：Topic 面板只有 result.Response.* 裸键，没有控制台「订阅 Group」表。
        Map<String, Object> sub1 = map("ConsumerGroup", "g-best-quote", "IsOnline", Boolean.TRUE,
                "ConsumeType", "PUSH", "SubString", "*", "ExpressionType", "TAG",
                "ConsumerLag", 0);
        Map<String, Object> payload = map("Response", map(
                "Topic", "broker_best_price_v2_cloud", "TopicType", "FIFO", "QueueNum", 16,
                "MsgTTL", 72, "SubscriptionCount", 1,
                "SubscriptionData", Arrays.asList(sub1)));
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("result", payload);
        InfrastructureResourceCloudDetailService.attachView(out);
        @SuppressWarnings("unchecked")
        Map<String, Object> view = (Map<String, Object>) out.get("view");
        assertTrue("Topic 详情必须带结构化视图", view != null);
        assertTrue(view.get("topicInfo") instanceof Map);
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> rows =
                (java.util.List<Map<String, Object>>) view.get("subscriptions");
        assertEquals(1L, (long) rows.size());
        assertEquals("g-best-quote", rows.get(0).get("ConsumerGroup"));
    }

    @Test
    public void ckafkaGroupViewCollectsSubscribedTopics() {
        Map<String, Object> subscribed = map("TopicName", "topic-a", "TopicId", "topic-xxx",
                "Partition", Arrays.asList(0),
                "PartitionOffset", Arrays.asList(map("Partition", "0", "Offset", 42)));
        Map<String, Object> payload = map("Response", map("Result", map(
                "GroupList", Arrays.asList(map("ConsumerGroupName", "g1",
                        "SubscribedInfo", Arrays.asList(subscribed))))));
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("result", payload);
        InfrastructureResourceCloudDetailService.attachView(out);
        @SuppressWarnings("unchecked")
        Map<String, Object> view = (Map<String, Object>) out.get("view");
        assertTrue(view != null);
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> rows =
                (java.util.List<Map<String, Object>>) view.get("subscribedTopics");
        assertEquals(1L, (long) rows.size());
        assertEquals("topic-a", rows.get(0).get("TopicName"));
        assertEquals("42", String.valueOf(rows.get(0).get("Offset")));
    }

    @Test
    public void ckafkaGroupInfoFallsBackToGroupListFirstElement() {
        // 2026-11-30 生产：CKAFKA 消费组实时卡「详情」空白——组字段在 GroupList[0]，
        // 顶层只有计数，groupInfo 判定取不到任何字段。
        Map<String, Object> group = map("ConsumerGroupName", "g1", "ConsumeEnable", Boolean.TRUE,
                "ConsumeType", "PUSH");
        Map<String, Object> payload = map("Response", map("Result", map(
                "TotalTopic", 1, "GroupList", Arrays.asList(group))));
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("result", payload);
        InfrastructureResourceCloudDetailService.attachView(out);
        @SuppressWarnings("unchecked")
        Map<String, Object> view = (Map<String, Object>) out.get("view");
        assertTrue("消费组视图必须有 groupInfo", view != null && view.get("groupInfo") instanceof Map);
        @SuppressWarnings("unchecked")
        Map<String, Object> info = (Map<String, Object>) view.get("groupInfo");
        assertEquals("g1", info.get("ConsumerGroupName"));
        assertEquals(Boolean.TRUE, info.get("ConsumeEnable"));
        assertEquals(1, info.get("TotalTopic"));
    }

    @Test
    public void cloudFieldFormatterTranslatesKnownKeysAndHidesRequestId() {
        assertEquals("消息类型", io.github.dengmeiluan.infra.detail.CloudFieldFormatter.label("TopicType"));
        assertEquals("顺序消息", io.github.dengmeiluan.infra.detail.CloudFieldFormatter.value("TopicType", "FIFO"));
        assertEquals("72 小时", io.github.dengmeiluan.infra.detail.CloudFieldFormatter.value("MsgTTL", "72"));
        assertNull("RequestId 是噪声，必须不展示",
                io.github.dengmeiluan.infra.detail.CloudFieldFormatter.label("RequestId"));
        assertEquals("未登记字段保留原名，不猜语义",
                "notARealField", io.github.dengmeiluan.infra.detail.CloudFieldFormatter.label("notARealField"));
        // TROCKET LastUpdateTime=-1 是「未发生」哨兵，不得渲染成 1969 年时间
        assertEquals("-1", io.github.dengmeiluan.infra.detail.CloudFieldFormatter.value("LastUpdateTime", "-1"));
    }

    @Test
    public void tencentErrorNestedUnderResultIsDetected() {
        Map<String, Object> error = map("Code", "InvalidParameterValue",
                "Message", "The value specified in `X-TC-Region` is invalid");
        Map<String, Object> payload = map("Response", map("Error", error, "RequestId", "req-1"));
        assertTrue(InfrastructureResourceCloudDetailService.hasErrorEnvelope(queryOf(payload)));
    }

    @Test
    public void tencentErrorAtTopLevelIsDetected() {
        Map<String, Object> payload = map("Response", map("Error", map("Code", "AuthFailure")));
        assertTrue(InfrastructureResourceCloudDetailService.hasErrorEnvelope(payload));
    }

    @Test
    public void tencentSuccessIsNotError() {
        Map<String, Object> payload = map("Response", map("RequestId", "req-2",
                "Data", map("ConsumerLag", 37, "Tps", 22)));
        assertFalse(InfrastructureResourceCloudDetailService.hasErrorEnvelope(queryOf(payload)));
    }

    @Test
    public void aliyunSuccessWithErrorKeyColumnIsNotError() {
        Map<String, Object> payload = map("Code", "OK",
                "Data", map("List", Arrays.asList(map("Topic", "t1"))));
        assertFalse(InfrastructureResourceCloudDetailService.hasErrorEnvelope(queryOf(payload)));
    }

    @Test
    public void aliyunTopLevelErrorMapIsDetected() {
        Map<String, Object> payload = map("Error", map("Code", "InvalidAccessKeyId"));
        assertTrue(InfrastructureResourceCloudDetailService.hasErrorEnvelope(payload));
    }

    @Test
    public void emptyOrNullPayloadIsNotError() {
        assertFalse(InfrastructureResourceCloudDetailService.hasErrorEnvelope(null));
        assertFalse(InfrastructureResourceCloudDetailService.hasErrorEnvelope(new LinkedHashMap<String, Object>()));
        List<Object> listPayload = Arrays.<Object>asList(map("Topic", "t1"));
        Map<String, Object> query = new LinkedHashMap<String, Object>();
        query.put("result", listPayload);
        assertFalse(InfrastructureResourceCloudDetailService.hasErrorEnvelope(query));
    }

    @Test
    public void consumerGroupDoesNotInventTopicFromGroupName() {
        // 2026-11-29 产线：组名当 topic → GetConsumerGroupLag 静默 totalLag=0。
        org.junit.Assert.assertNull(InfrastructureResourceCloudDetailService.resolveTopic(
                "CONSUMER_GROUP", null, "grp-x", null));
        org.junit.Assert.assertNull(InfrastructureResourceCloudDetailService.resolveTopic(
                "CONSUMER_GROUP", "  ", "grp-x", "grp-x"));
        org.junit.Assert.assertEquals("t1",
                InfrastructureResourceCloudDetailService.resolveTopic(
                        "CONSUMER_GROUP", "t1", "grp-x", null));
        org.junit.Assert.assertEquals("phys-topic",
                InfrastructureResourceCloudDetailService.resolveTopic(
                        "TOPIC", null, "logical-topic", "phys-topic"));
        org.junit.Assert.assertEquals("logical-topic",
                InfrastructureResourceCloudDetailService.resolveTopic(
                        "TOPIC", null, "logical-topic", " "));
    }

    /**
     * 2026-11-30 生产实采（alikafka_serverless-cn-1ls3thgps01，截图同款消费组）：
     * ALIKAFKA GetConsumerProgress 无 Response 包裹，顶层 consumerProgress；此前视图恒空。
     */
    @Test
    public void alikafkaConsumerLagBuildsKafkaProgressView() {
        Map<String, Object> offset = map("brokerOffset", 1838786L, "consumerOffset", 1838700L,
                "clientId", "consumer-grp-4", "clientIp", "/172.16.22.187",
                "memberId", "consumer-grp-4-uuid", "partition", 0);
        Map<String, Object> topic = map("topic", "dw_bill_detail",
                "totalDiff", 86L,
                "offsetList", map("offsetList", Collections.<Object>singletonList(offset)));
        Map<String, Object> progress = map("lastTimestamp", 1796018431000L, "totalDiff", 86L,
                "state", "STABLE",
                "topicList", map("topicList", Collections.<Object>singletonList(topic)));
        Map<String, Object> payload = map("code", 200, "success", Boolean.TRUE, "consumerProgress", progress);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("result", payload);
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<?, ?> view = (Map<?, ?>) out.get("view");
        assertTrue("无 Response 包裹的顶层载荷也必须生成视图", view != null);
        Map<?, ?> info = (Map<?, ?>) view.get("groupInfo");
        assertEquals("STABLE", info.get("State"));
        assertEquals(86L, info.get("TotalLag"));
        List<?> topicRows = (List<?>) view.get("topicLag");
        assertEquals(1, topicRows.size());
        assertEquals("dw_bill_detail", ((Map<?, ?>) topicRows.get(0)).get("TopicName"));
        assertEquals(1, ((Map<?, ?>) topicRows.get(0)).get("PartitionCount"));
        List<?> partitionRows = (List<?>) view.get("partitionLag");
        assertEquals(1, partitionRows.size());
        Map<?, ?> row = (Map<?, ?>) partitionRows.get(0);
        assertEquals(86L, row.get("ConsumerLag"));
        assertEquals("172.16.22.187", row.get("ClientIp"));
        List<?> members = (List<?>) view.get("members");
        assertEquals("clientId 去重成在线客户端表", 1, members.size());
        assertEquals("consumer-grp-4", ((Map<?, ?>) members.get(0)).get("ClientId"));
    }

    /** RocketMQ5 GetConsumerGroupLag 生产实采：data.topicLagMap/totalLag（无 Response）。 */
    @Test
    public void rocketMq5ConsumerLagBuildsTopicLagView() {
        Map<String, Object> lag = map("readyCount", 0, "inflightCount", 64,
                "deliveryDuration", 52, "lastConsumeTimestamp", 1796019778099L);
        Map<String, Object> data = map(
                "totalLag", lag,
                "topicLagMap", map("broker_trading_nlp_group_ordered_msg", lag));
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("result", map("code", null, "success", Boolean.TRUE, "data", data));
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<?, ?> view = (Map<?, ?>) out.get("view");
        assertTrue(view != null);
        Map<?, ?> info = (Map<?, ?>) view.get("groupInfo");
        assertEquals(64, info.get("TotalInflightCount"));
        assertEquals(52, info.get("DeliveryDuration"));
        List<?> rows = (List<?>) view.get("topicLag");
        assertEquals(1, rows.size());
        Map<?, ?> row = (Map<?, ?>) rows.get(0);
        assertEquals("broker_trading_nlp_group_ordered_msg", row.get("TopicName"));
        assertEquals(0, row.get("ReadyCount"));
    }

    /** RocketMQ5 topic-detail：data 驼峰键（topicName/messageType/maxSendTps/createTime）。 */
    @Test
    public void rocketMq5TopicDetailMapsCamelCaseData() {
        Map<String, Object> data = map("topicName", "broker_trading_nlp_group_ordered_msg",
                "messageType", "FIFO", "status", "RUNNING", "maxSendTps", 3000,
                "createTime", "2026-10-28 15:01:46", "updateTime", "2026-10-28 15:01:54",
                "remark", "群聊消息中心顺序加工入口", "instanceId", "rmq-cn-1wy4lxloi03",
                "regionId", "cn-shanghai");
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("result", map("code", null, "success", Boolean.TRUE, "data", data));
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<?, ?> view = (Map<?, ?>) out.get("view");
        assertTrue(view != null);
        Map<?, ?> info = (Map<?, ?>) view.get("topicInfo");
        assertEquals("broker_trading_nlp_group_ordered_msg", info.get("TopicName"));
        assertEquals("FIFO", info.get("TopicType"));
        assertEquals(3000, info.get("MaxSendTps"));
        assertEquals("2026-10-28 15:01:46", info.get("CreatedTime"));
        assertEquals("2026-10-28 15:01:54", info.get("LastUpdateTime"));
        assertEquals("rmq-cn-1wy4lxloi03", info.get("InstanceId"));
    }

    /** RocketMQ5 consumer-detail：嵌套 consumeRetryPolicy 必须摊到概要里。 */
    @Test
    public void rocketMq5ConsumerDetailMapsRetryPolicy() {
        Map<String, Object> data = map("consumerGroupId", "grp-nlp",
                "messageModel", "CLUSTERING", "deliveryOrderType", "Orderly",
                "status", "RUNNING", "maxReceiveTps", 2000,
                "createTime", "2026-10-28 15:03:56", "updateTime", "2026-10-28 15:04:04",
                "consumeRetryPolicy", map("retryPolicy", "FixedRetryPolicy",
                        "maxRetryTimes", 16, "fixedIntervalRetryTime", 1,
                        "deadLetterTargetTopic", "dlq-topic"));
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("result", map("code", null, "success", Boolean.TRUE, "data", data));
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<?, ?> info = (Map<?, ?>) ((Map<?, ?>) out.get("view")).get("groupInfo");
        assertEquals("grp-nlp", info.get("ConsumerGroupName"));
        assertEquals("Orderly", info.get("DeliveryOrderType"));
        assertEquals(2000, info.get("MaxReceiveTps"));
        assertEquals("FixedRetryPolicy", info.get("RetryPolicy"));
        assertEquals(16, info.get("MaxRetryTimes"));
        assertEquals(1, info.get("FixedIntervalRetryTime"));
        assertEquals("dlq-topic", info.get("DeadLetterTargetTopic"));
    }

    /** 腾讯 TROCKET DescribeConsumerGroup 不回组名（生产实采）；靠请求 groupId 回填。 */
    @Test
    public void trocketConsumerLagWithoutGroupNameStillBuildsView() {
        Map<String, Object> response = map("RequestId", "r1", "ConsumerNum", 8, "Tps", 0,
                "ConsumerLag", 0, "ConsumeType", "PUSH", "CreatedTime", 1793081395000L,
                "ConsumeEnable", Boolean.TRUE, "ConsumeMessageOrderly", Boolean.TRUE,
                "RetryPolicy", map("PolicyType", "EXPONENTIAL", "RetryInterval", 1),
                "MaxRetryTimes", 16, "MessageModel", "CLUSTERING", "ConsumeModel", "CLUSTERING");
        Map<String, Object> envelope = map("provider", "tencent", "product", "TROCKET",
                "operation", "consumer-lag", "environment", "prod", "region", "ap-shanghai",
                "available", Boolean.TRUE, "result", map("Response", response));
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("result", envelope);
        out.put("groupId", "broker-trading-engine_nlp_group_ordered_msg");
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<?, ?> view = (Map<?, ?>) out.get("view");
        assertTrue("无组名回显的组详情也必须出视图", view != null);
        Map<?, ?> info = (Map<?, ?>) view.get("groupInfo");
        assertEquals("broker-trading-engine_nlp_group_ordered_msg", info.get("ConsumerGroupName"));
        assertEquals(8, info.get("ConsumerNum"));
        assertEquals("EXPONENTIAL", info.get("RetryPolicy"));
        assertEquals(1, info.get("RetryInterval"));
    }

    /** 生产 detail() 的 result 是 cloud.query 信封，阿里 tea 载荷再嵌一层 result。 */
    @Test
    public void teaPayloadInsideQueryEnvelopeStillBuildsView() {
        Map<String, Object> offset = map("brokerOffset", 10L, "consumerOffset", 10L,
                "clientId", "c1", "clientIp", "/10.0.0.1", "partition", 0);
        Map<String, Object> topic = map("topic", "t1", "totalDiff", 0L,
                "offsetList", map("offsetList", Collections.<Object>singletonList(offset)));
        Map<String, Object> vendor = map("code", 200, "success", Boolean.TRUE,
                "consumerProgress", map("state", "STABLE", "totalDiff", 0L, "lastTimestamp", 1796020219000L,
                        "topicList", map("topicList", Collections.<Object>singletonList(topic))));
        Map<String, Object> envelope = map("provider", "aliyun", "product", "ALIKAFKA",
                "operation", "consumer-lag", "environment", "prod", "region", "cn-shanghai",
                "available", Boolean.TRUE, "result", vendor);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("result", envelope);
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<?, ?> view = (Map<?, ?>) out.get("view");
        assertTrue("cloud.query 信封内的 tea 载荷必须解包出视图", view != null);
        assertEquals("STABLE", ((Map<?, ?>) view.get("groupInfo")).get("State"));
        assertEquals(1, ((List<?>) view.get("topicLag")).size());
        assertEquals(1, ((List<?>) view.get("members")).size());
    }

    /** ALIKAFKA topic-detail：topicStatus.offsetTable → 分区位点表（生产实采形状）。 */
    @Test
    public void alikafkaTopicStatusBuildsPartitionView() {
        Map<String, Object> item = map("topic", "datasync_plus_ddl_prd_trade",
                "partition", 0, "minOffset", 3L, "maxOffset", 13L, "lastUpdateTimestamp", 1790079280000L);
        Map<String, Object> status = map("totalCount", 0, "lastTimeStamp", 0,
                "offsetTable", map("offsetTable", Collections.<Object>singletonList(item)));
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("result", map("code", 200, "success", Boolean.TRUE, "topicStatus", status));
        InfrastructureResourceCloudDetailService.attachView(out);
        Map<?, ?> view = (Map<?, ?>) out.get("view");
        assertTrue(view != null);
        Map<?, ?> info = (Map<?, ?>) view.get("topicInfo");
        assertEquals("datasync_plus_ddl_prd_trade", info.get("TopicName"));
        assertEquals(1, info.get("PartitionCount"));
        List<?> rows = (List<?>) view.get("topicPartitions");
        Map<?, ?> row = (Map<?, ?>) rows.get(0);
        assertEquals(10L, row.get("MessageCount"));
        assertEquals(1790079280000L, row.get("LastUpdateTimestamp"));
    }

    @Test
    public void describeLocationsExposesEffectiveEnvCloudAccountEnvAndNeverFalseConflicts() {
        // 存量未自愈行（environment=prod, instanceName=qa2-rmq-5-tx）
        InfrastructureResourceLocationVO legacyCloud = new InfrastructureResourceLocationVO(
                "rk", "prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.TENCENT,
                io.github.dengmeiluan.infra.catalog.InfrastructureProductType.ROCKETMQ,
                "tencent-prod-rocketmq", "ap-shanghai", "rmq-qa2", "qa2-rmq-5-tx",
                null, null, null, null, null, Collections.<String, String>emptyMap(), null);
        // 新架构/自愈后行（environment=qa, safeAttributes.cloudAccountEnv=prod）
        InfrastructureResourceLocationVO healedCloud = new InfrastructureResourceLocationVO(
                "rk", "qa", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.TENCENT,
                io.github.dengmeiluan.infra.catalog.InfrastructureProductType.ROCKETMQ,
                "tencent-prod-rocketmq", "ap-shanghai", "rmq-qa2", "qa2-rmq-5-tx",
                null, null, null, null, null,
                Collections.singletonMap("cloudAccountEnv", "prod"), null);

        List<Map<String, Object>> described = InfrastructureResourceCloudDetailService.describeLocations(
                Arrays.asList(legacyCloud, healedCloud));
        assertEquals(2, described.size());
        for (Map<String, Object> item : described) {
            assertEquals("qa", item.get("environment"));
            assertEquals("qa", item.get("effectiveEnvironment"));
            assertEquals("prod", item.get("cloudAccountEnv"));
            assertEquals("qa", item.get("environmentHint"));
            assertEquals(Boolean.FALSE, item.get("environmentConflict"));
        }
    }
}
