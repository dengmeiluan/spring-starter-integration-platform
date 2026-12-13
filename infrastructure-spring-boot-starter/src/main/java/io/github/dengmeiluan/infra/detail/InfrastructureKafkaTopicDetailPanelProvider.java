package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCloudEnvironmentResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.KafkaCatalogDataPlane;
import io.github.dengmeiluan.infra.core.KafkaConsumerGroupPanelSnapshot;
import io.github.dengmeiluan.infra.core.KafkaTopicMetadata;
import io.github.dengmeiluan.infra.core.KafkaTopicPanelSnapshot;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * KAFKA 元信息面板（2026-09-04/05）：按产品聚合的 provider——TOPIC（分区路由/双端位点/
 * 关联消费组）与 CONSUMER_GROUP（组状态+分区级堆积明细）。注册表是 productType→provider
 * 一对一，同一产品的资源类型在此分派。数据面为单个 Admin 会话聚合的只读快照，
 * fail-closed：某一面取不到只少一节，不编造。安全链与
 * {@code InfrastructureKafkaResourceScanner.topicConfigs} 同源（bootstrap.servers +
 * security.protocol/sasl.mechanism 白名单，凭据走 reveal 用后清零）。
 *
 * <p>2026-11-21 波9 W-J3 面板覆盖矩阵补缺：INSTANCE（集群级 KV）收编——topic 总数
 * （listTopics）/消费组总数（listConsumerGroups）/分区总数（describeTopicMetadata
 * 批量元数据求和）。波10 R183：broker 数/控制器 ID/集群 ID 由 describeClusterDetails
 * 补齐（describeCluster 只读元数据与 DescribeTopics 同安全级）——原 broker 数
 * 诚实缺口（数据面无现成 describeCluster 方法）随之撤销。
 *
 * <p><b>面板 VO 护栏（2026-11-21 波9）</b>：当前面板条目=结构事实（名称/状态/分区/
 * 位点/堆积），<b>无凭据字段是契约</b>——host/endpoint/账号/凭据的可见性由 MCP 侧按
 * {@code McpCredentialPolicy} 口径裁剪（对齐 McpToolInvoker 统一搜索投影处的同类注释），
 * 面板不经手那道裁剪；往本 provider 的面板 Entry 加 host/endpoint/账号/凭据类字段前
 * 必须同步评估 MCP 口径裁剪，否则面板就是绕过口径的旁路。
 */
@Component
public class InfrastructureKafkaTopicDetailPanelProvider implements ResourceDetailPanelProvider {

    /** 分区行数上限（大 topic 可上千分区；超限截断并出 note）。 */
    private static final int MAX_PARTITION_ROWS = 100;
    /** 消费组扫描/展示上限（与数据面 maxGroups 同值，防病态集群拖垮面板）。 */
    private static final int MAX_GROUP_ROWS = 50;
    private static final long TTL_SECONDS = 60;
    private static final long CLOUD_ENRICH_DEADLINE_MS = 1750L;
    private static final ExecutorService CLOUD_PANEL_POOL = Executors.newFixedThreadPool(4, runnable -> {
        Thread thread = new Thread(runnable, "infra-kafka-cloud-panel");
        thread.setDaemon(true);
        return thread;
    });

    private final InfrastructureConnectionResolver resolver;
    private final KafkaCatalogDataPlane dataPlane;
    private final InfrastructureModuleProperties properties;

    /** 2026-11-30：云来源（ALIYUN/TENCENT）实时面板读链，可选装配。 */
    private io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway cloudGateway;
    private io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader tencentReader;
    private InfrastructureCloudMetadataService cloudMetadataService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCloudGateway(
            io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway gateway) {
        this.cloudGateway = gateway;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTencentReader(
            io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader reader) {
        this.tencentReader = reader;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCloudMetadataService(InfrastructureCloudMetadataService cloudMetadataService) {
        this.cloudMetadataService = cloudMetadataService;
    }

    public InfrastructureKafkaTopicDetailPanelProvider(
            InfrastructureConnectionResolver resolver,
            KafkaCatalogDataPlane dataPlane,
            InfrastructureModuleProperties properties) {
        if (resolver == null || dataPlane == null || properties == null) {
            throw new IllegalArgumentException("Kafka panel provider dependencies are required");
        }
        this.resolver = resolver;
        this.dataPlane = dataPlane;
        this.properties = properties;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.KAFKA);
    }

    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        return Collections.unmodifiableSet(EnumSet.of(
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC,
                InfrastructureResourceType.CONSUMER_GROUP));
    }

    @Override
    public InfrastructureResourcePanelVO buildPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source == null || target == null) {
            throw new UnsupportedOperationException("Kafka panels require a target");
        }
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN
                || source.getProviderType() == InfrastructureProviderType.TENCENT) {
            return cloudPanels(source, target);
        }
        if (target.getResourceType() == InfrastructureResourceType.CONSUMER_GROUP) {
            return consumerGroupPanels(source, target);
        }
        // 2026-11-21 波9 W-J3：INSTANCE（集群级 KV——topic/消费组/分区计数）
        if (target.getResourceType() == InfrastructureResourceType.INSTANCE) {
            return instancePanels(source, target);
        }
        if (target.getResourceType() != InfrastructureResourceType.TOPIC) {
            throw new UnsupportedOperationException(
                    "Kafka panels support INSTANCE, TOPIC and CONSUMER_GROUP only");
        }
        return topicPanels(source, target);
    }

    /**
     * 云来源面板（2026-11-30）：阿里云 ALIKAFKA / 腾讯 CKAFKA 走各自 OpenAPI 单资源详情。
     * 此前 Kafka 面板只认 Nacos 连接，云盘点资源全部 SOURCE_DISABLED（点开即失败）。
     */
    private InfrastructureResourcePanelVO cloudPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (target.getResourceType() == InfrastructureResourceType.INSTANCE) {
            List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "实例", target.getResourceName(), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            for (Map.Entry<String, String> attribute
                    : source.getSafeAttributes().entrySet()) {
                if (attribute.getValue() != null && !attribute.getValue().isEmpty()) {
                    entries.add(new InfrastructureResourcePanelVO.Entry(
                            attribute.getKey(), attribute.getValue(), null,
                            InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                }
            }
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "承载方式", source.getProviderType() == InfrastructureProviderType.TENCENT
                    ? "腾讯云 CKafka（OpenAPI 只读）" : "阿里云 Kafka（OpenAPI 只读）",
                    null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            return new InfrastructureResourcePanelVO(
                    "KAFKA_INSTANCE", System.currentTimeMillis(), TTL_SECONDS,
                    Collections.singletonList(new InfrastructureResourcePanelVO.Section(
                            "overview", "集群概览",
                            InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                            entries, null, null, null, null)));
        }
        io.github.dengmeiluan.infra.provider.model.CloudNamedResource found = findCloud(
                source, target);
        if (found == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                target.getResourceType() == InfrastructureResourceType.TOPIC ? "Topic" : "消费组",
                target.getResourceName(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "实例 ID", source.getInstanceId(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        java.util.List<String> keys =
                new java.util.ArrayList<>(found.getAttributes().keySet());
        java.util.Collections.sort(keys);
        for (String key : keys) {
            String value = found.getAttributes().get(key);
            String label = CloudFieldFormatter.label(key);
            if (value == null || value.isEmpty() || label == null) {
                continue;
            }
            int dot = key.lastIndexOf('.');
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    label, CloudFieldFormatter.value(dot >= 0 ? key.substring(dot + 1) : key, value),
                    null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        boolean topic = target.getResourceType() == InfrastructureResourceType.TOPIC;
        String title = topic ? "Topic 基础信息" : "消费组基础信息";
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "detail", title,
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN && cloudMetadataService != null) {
            appendAliyunKafkaLiveSections(source, target, topic, entries, sections);
        } else {
            InfrastructureResourcePanelVO.Section subscription =
                    kafkaSubscriptionSection(source, target, topic);
            if (subscription != null) {
                sections.add(subscription);
            }
            InfrastructureResourcePanelVO.Section members =
                    kafkaMemberSection(source, target, topic);
            if (members != null) {
                sections.add(members);
            }
        }
        return new InfrastructureResourcePanelVO(
                topic ? "KAFKA_TOPIC" : "KAFKA_CONSUMER_GROUP",
                System.currentTimeMillis(), TTL_SECONDS, sections);
    }

    /**
     * 阿里云 ALIKAFKA 实时子表：
     * - TOPIC：并行拉取 topic-detail（GetTopicStatus 分区位点表）与 topic-subscriptions（GetTopicSubscribeStatus 关联消费组表）；
     * - CONSUMER_GROUP：拉取 consumer-detail（GetConsumerProgress 订阅 Topic 堆积 + 分区堆积 + 在线客户端 IP）。
     */
    private void appendAliyunKafkaLiveSections(
            InfrastructureSource source, InfrastructureVerificationTarget target, boolean topic,
            List<InfrastructureResourcePanelVO.Entry> overviewEntries,
            List<InfrastructureResourcePanelVO.Section> sections) {
        long deadline = Math.min(
                System.currentTimeMillis() + CLOUD_ENRICH_DEADLINE_MS,
                InfrastructureCancelContext.deadlineMillis());
        if (topic) {
            Future<Map<String, Object>> statusFuture = submitCloudQuery(
                    "aliyun", "ALIKAFKA", "topic-detail", source, target.getResourceName(), null);
            Future<Map<String, Object>> subsFuture = submitCloudQuery(
                    "aliyun", "ALIKAFKA", "topic-subscriptions", source, target.getResourceName(), null);
            Map<String, Object> statusResp = awaitCloudQuery(statusFuture, deadline);
            Map<String, Object> subsResp = awaitCloudQuery(subsFuture, deadline);

            List<List<String>> partitionRows = extractAliyunKafkaTopicPartitions(statusResp);
            if (!partitionRows.isEmpty()) {
                overviewEntries.add(new InfrastructureResourcePanelVO.Entry(
                        "实时分区数", String.valueOf(partitionRows.size()), null,
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                sections.add(new InfrastructureResourcePanelVO.Section(
                        "partitions", "分区与位点（" + partitionRows.size() + "）",
                        InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                        null, null,
                        Arrays.asList("分区", "最早位点", "最新位点", "消息数"),
                        partitionRows, null));
            }
            List<String> subscribedGroups = extractAliyunKafkaTopicGroups(subsResp);
            List<List<String>> groupTable = new ArrayList<>();
            for (String grp : subscribedGroups) {
                groupTable.add(Collections.singletonList(grp));
            }
            overviewEntries.add(new InfrastructureResourcePanelVO.Entry(
                    "关联消费组数", String.valueOf(subscribedGroups.size()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            sections.add(new InfrastructureResourcePanelVO.Section(
                    "groups", "关联消费组（" + subscribedGroups.size() + "）",
                    InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                    null, null,
                    Collections.singletonList("消费组"),
                    groupTable,
                    subsResp == null ? "云 OpenAPI 暂不可用，未拉取订阅消费组"
                            : (groupTable.isEmpty() ? "该 Topic 暂无订阅消费组" : null)));
            return;
        }
        Map<String, Object> progressResp = queryCloudSync(
                "aliyun", "ALIKAFKA", "consumer-detail", source, null, target.getResourceName());
        if (progressResp == null || !(progressResp.get("result") instanceof Map)) {
            return;
        }
        Object progressObj = ((Map<?, ?>) progressResp.get("result")).get("consumerProgress");
        if (!(progressObj instanceof Map)) {
            return;
        }
        Map<?, ?> progress = (Map<?, ?>) progressObj;
        Object totalDiff = progress.get("totalDiff");
        if (totalDiff != null) {
            long lagNum = parseLongOr(String.valueOf(totalDiff), 0L);
            overviewEntries.add(new InfrastructureResourcePanelVO.Entry(
                    "消费总堆积", PanelTextFormats.formatCount(String.valueOf(totalDiff)), null,
                    lagNum > 0L ? InfrastructureResourcePanelVO.EntryState.WARN
                            : InfrastructureResourcePanelVO.EntryState.OK));
        }
        List<List<String>> topicRows = new ArrayList<>();
        List<List<String>> partRows = new ArrayList<>();
        Map<String, List<String>> members = new LinkedHashMap<>();
        Object topicListOuter = progress.get("topicList");
        Object topicList = topicListOuter instanceof Map ? ((Map<?, ?>) topicListOuter).get("topicList") : topicListOuter;
        if (topicList instanceof List) {
            for (Object tObj : (List<?>) topicList) {
                if (!(tObj instanceof Map)) {
                    continue;
                }
                Map<?, ?> tm = (Map<?, ?>) tObj;
                String tName = tm.get("topic") == null ? "" : String.valueOf(tm.get("topic"));
                long tLag = 0L;
                int pCount = 0;
                Object offOuter = tm.get("offsetList");
                Object offList = offOuter instanceof Map ? ((Map<?, ?>) offOuter).get("offsetList") : offOuter;
                if (offList instanceof List) {
                    for (Object oObj : (List<?>) offList) {
                        if (!(oObj instanceof Map)) {
                            continue;
                        }
                        Map<?, ?> om = (Map<?, ?>) oObj;
                        long broker = parseLongOr(om.get("brokerOffset") == null ? null : String.valueOf(om.get("brokerOffset")), -1L);
                        long consumed = parseLongOr(om.get("consumerOffset") == null ? null : String.valueOf(om.get("consumerOffset")), -1L);
                        long pLag = (broker >= 0L && consumed >= 0L) ? Math.max(0L, broker - consumed) : -1L;
                        if (pLag > 0L) {
                            tLag += pLag;
                        }
                        String clientId = om.get("clientId") == null ? "" : String.valueOf(om.get("clientId")).trim();
                        String clientIp = om.get("clientIp") == null ? "" : String.valueOf(om.get("clientIp")).trim();
                        if (clientIp.startsWith("/")) {
                            clientIp = clientIp.substring(1);
                        }
                        String memberId = om.get("memberId") == null ? "" : String.valueOf(om.get("memberId")).trim();
                        if (partRows.size() < MAX_PARTITION_ROWS) {
                            partRows.add(Arrays.asList(
                                    tName,
                                    om.get("partition") == null ? "—" : String.valueOf(om.get("partition")),
                                    consumed >= 0L ? PanelTextFormats.formatCount(String.valueOf(consumed)) : "—",
                                    broker >= 0L ? PanelTextFormats.formatCount(String.valueOf(broker)) : "—",
                                    pLag >= 0L ? PanelTextFormats.formatCount(String.valueOf(pLag)) : "—",
                                    clientIp.isEmpty() ? (clientId.isEmpty() ? "—" : clientId) : clientIp));
                        }
                        if (!clientId.isEmpty() && !members.containsKey(clientId)) {
                            members.put(clientId, Arrays.asList(
                                    clientId,
                                    clientIp.isEmpty() ? "—" : clientIp,
                                    memberId.isEmpty() ? "—" : memberId));
                        }
                        pCount++;
                    }
                }
                topicRows.add(Arrays.asList(
                        tName,
                        String.valueOf(pCount),
                        PanelTextFormats.formatCount(String.valueOf(tm.get("totalDiff") != null ? tm.get("totalDiff") : Long.valueOf(tLag)))));
            }
        }
        sections.add(new InfrastructureResourcePanelVO.Section(
                "subscriptions", "订阅 Topic 与堆积（" + topicRows.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("Topic", "分区数", "堆积量"),
                topicRows, topicRows.isEmpty() ? "暂无订阅 Topic 消费进度" : null));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "partitions", "分区堆积明细（" + partRows.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("Topic", "分区", "提交位点", "最新位点", "堆积", "客户端"),
                partRows, partRows.isEmpty() ? "暂无分区位点明细" : null));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "members", "在线客户端（" + members.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("Client ID", "客户端 IP", "Member ID"),
                new ArrayList<>(members.values()),
                members.isEmpty() ? "当前无在线客户端" : null));
    }

    private static List<List<String>> extractAliyunKafkaTopicPartitions(Map<String, Object> statusResp) {
        List<List<String>> rows = new ArrayList<>();
        if (statusResp == null || !(statusResp.get("result") instanceof Map)) {
            return rows;
        }
        Object statusObj = ((Map<?, ?>) statusResp.get("result")).get("topicStatus");
        if (!(statusObj instanceof Map)) {
            return rows;
        }
        Object offOuter = ((Map<?, ?>) statusObj).get("offsetTable");
        Object offList = offOuter instanceof Map ? ((Map<?, ?>) offOuter).get("offsetTable") : offOuter;
        if (!(offList instanceof List)) {
            return rows;
        }
        for (Object item : (List<?>) offList) {
            if (!(item instanceof Map) || rows.size() >= MAX_PARTITION_ROWS) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) item;
            long min = parseLongOr(m.get("minOffset") == null ? null : String.valueOf(m.get("minOffset")), -1L);
            long max = parseLongOr(m.get("maxOffset") == null ? null : String.valueOf(m.get("maxOffset")), -1L);
            rows.add(Arrays.asList(
                    m.get("partition") == null ? "—" : String.valueOf(m.get("partition")),
                    min >= 0L ? PanelTextFormats.formatCount(String.valueOf(min)) : "—",
                    max >= 0L ? PanelTextFormats.formatCount(String.valueOf(max)) : "—",
                    (min >= 0L && max >= 0L) ? PanelTextFormats.formatCount(String.valueOf(Math.max(0L, max - min))) : "—"));
        }
        return rows;
    }

    private static List<String> extractAliyunKafkaTopicGroups(Map<String, Object> subsResp) {
        List<String> groups = new ArrayList<>();
        if (subsResp == null || !(subsResp.get("result") instanceof Map)) {
            return groups;
        }
        Object statusObj = ((Map<?, ?>) subsResp.get("result")).get("topicSubscribeStatus");
        if (!(statusObj instanceof Map)) {
            return groups;
        }
        Object list = ((Map<?, ?>) statusObj).get("consumerGroups");
        if (list instanceof List) {
            for (Object item : (List<?>) list) {
                if (item != null && !String.valueOf(item).trim().isEmpty()) {
                    groups.add(String.valueOf(item).trim());
                }
            }
        }
        Collections.sort(groups);
        return groups;
    }

    private Future<Map<String, Object>> submitCloudQuery(
            final String provider, final String product, final String operation,
            final InfrastructureSource source, final String topic, final String groupId) {
        return CLOUD_PANEL_POOL.submit(InfrastructureCancelContext.wrapCallable(
                new Callable<Map<String, Object>>() {
                    @Override
                    public Map<String, Object> call() {
                        return queryCloudSync(provider, product, operation, source, topic, groupId);
                    }
                }));
    }

    private Map<String, Object> queryCloudSync(
            String provider, String product, String operation,
            InfrastructureSource source, String topic, String groupId) {
        if (cloudMetadataService == null || source == null
                || source.getRegionId() == null || source.getInstanceId() == null) {
            return null;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("region", source.getRegionId());
        args.put("instanceId", source.getInstanceId());
        args.put("environment", source.getEnvironment() == null ? "" : source.getEnvironment());
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        if (credEnv != null && !credEnv.isEmpty()) {
            args.put("cloudAccountEnv", credEnv);
        }
        if (topic != null && !topic.isEmpty()) {
            args.put("topic", topic);
        }
        if (groupId != null && !groupId.isEmpty()) {
            args.put("groupId", groupId);
        }
        try {
            Map<String, Object> resp = cloudMetadataService.query(provider, product, operation, args);
            if (resp == null || resp.get("code") != null || !Boolean.TRUE.equals(resp.get("available"))) {
                return null;
            }
            return resp;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static Map<String, Object> awaitCloudQuery(Future<Map<String, Object>> future, long deadline) {
        if (future == null) {
            return null;
        }
        long remaining = deadline - System.currentTimeMillis();
        if (remaining <= 0L) {
            future.cancel(true);
            return null;
        }
        try {
            return future.get(remaining, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return null;
        } catch (Exception ignored) {
            future.cancel(true);
            return null;
        }
    }

    private static long parseLongOr(String raw, long fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /**
     * 消费组「在线客户端」表（2026-11-30，用户质疑「SDK 是不是查不到」）：
     * 官方确实分两个接口——DescribeConsumerGroup 给位点，DescribeGroupInfo 给在线成员。
     * 这里用后者（GroupList 必填）真读 MemberId/ClientId/ClientHost 与分配分区。
     */
    private InfrastructureResourcePanelVO.Section kafkaMemberSection(
            InfrastructureSource source, InfrastructureVerificationTarget target, boolean topic) {
        if (topic || source.getProviderType() != InfrastructureProviderType.TENCENT
                || tencentReader == null) {
            return null;
        }
        List<Map<String, String>> rows;
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        try {
            rows = tencentReader.listKafkaGroupMembers(
                    credEnv, source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        } catch (RuntimeException exception) {
            return null;
        }
        List<List<String>> rendered = new ArrayList<>();
        for (Map<String, String> row : rows) {
            rendered.add(Arrays.asList(
                    row.getOrDefault("ClientId", ""),
                    row.getOrDefault("ClientHost", ""),
                    row.getOrDefault("MemberId", "")));
        }
        String note;
        if (rendered.isEmpty()) {
            note = "云侧无在线客户端（组未激活或全部离线）";
        } else if (rendered.size() >= 200) {
            note = "仅展示前 200 行";
        } else {
            note = null;
        }
        return new InfrastructureResourcePanelVO.Section(
                "members", "在线客户端（" + rendered.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("Client ID", "客户端地址", "Member ID"),
                rendered, note);
    }

    /**
     * 2026-11-30 控制台式子表：
     * <ul>
     *   <li>TOPIC → 消费组的订阅面取自实例组列表的过滤（CKafka 无按 topic 反查组的读接口）；</li>
     *   <li>CONSUMER_GROUP → {@code DescribeConsumerGroup.Result.GroupList[].SubscribedInfo}
     *       即订阅 Topic 表（Topic / 分区 / 提交位点）。</li>
     * </ul>
     * 读失败/无数据返回 null（不编造空表）。
     */
    private InfrastructureResourcePanelVO.Section kafkaSubscriptionSection(
            InfrastructureSource source, InfrastructureVerificationTarget target, boolean topic) {
        if (source.getProviderType() != InfrastructureProviderType.TENCENT
                || tencentReader == null || topic) {
            return null;
        }
        List<Map<String, String>> rows;
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        try {
            rows = tencentReader.listKafkaGroupSubscriptions(
                    credEnv, source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        } catch (RuntimeException exception) {
            return null;
        }
        if ((rows == null || rows.isEmpty()) && cloudMetadataService != null) {
            rows = deriveCkafkaSubscriptionsFromMembers(source, target.getResourceName());
        }
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        List<List<String>> rendered = new ArrayList<>();
        for (Map<String, String> row : rows) {
            rendered.add(Arrays.asList(
                    row.getOrDefault("TopicName", ""),
                    row.getOrDefault("TopicId", ""),
                    row.getOrDefault("Partition", "")));
        }
        return new InfrastructureResourcePanelVO.Section(
                "subscriptions", "订阅 Topic（" + rows.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("Topic", "Topic ID", "分区"),
                rendered, rows.size() >= 200 ? "仅展示前 200 行" : null);
    }

    private List<Map<String, String>> deriveCkafkaSubscriptionsFromMembers(
            InfrastructureSource source, String groupName) {
        Map<String, Object> resp = queryCloudSync("tencent", "CKAFKA", "consumer-members", source, null, groupName);
        if (resp == null || !(resp.get("result") instanceof Map)) {
            return Collections.emptyList();
        }
        Object response = ((Map<?, ?>) resp.get("result")).get("Response");
        if (!(response instanceof Map)) {
            return Collections.emptyList();
        }
        Object resultList = ((Map<?, ?>) response).get("Result");
        if (!(resultList instanceof List)) {
            return Collections.emptyList();
        }
        Map<String, Set<String>> byTopic = new LinkedHashMap<>();
        for (Object grpObj : (List<?>) resultList) {
            if (!(grpObj instanceof Map)) {
                continue;
            }
            Object membersObj = ((Map<?, ?>) grpObj).get("Members");
            if (!(membersObj instanceof List)) {
                continue;
            }
            for (Object memObj : (List<?>) membersObj) {
                if (!(memObj instanceof Map)) {
                    continue;
                }
                Object assign = ((Map<?, ?>) memObj).get("Assignment");
                if (!(assign instanceof Map)) {
                    continue;
                }
                Object topicsObj = ((Map<?, ?>) assign).get("Topics");
                if (!(topicsObj instanceof List)) {
                    continue;
                }
                for (Object tObj : (List<?>) topicsObj) {
                    if (!(tObj instanceof Map)) {
                        continue;
                    }
                    Map<?, ?> tm = (Map<?, ?>) tObj;
                    Object tn = tm.get("Topic") != null ? tm.get("Topic") : tm.get("TopicName");
                    if (tn == null) {
                        continue;
                    }
                    Set<String> parts = byTopic.computeIfAbsent(String.valueOf(tn), k -> new LinkedHashSet<String>());
                    Object pObj = tm.get("Partitions");
                    if (pObj instanceof List) {
                        for (Object p : (List<?>) pObj) {
                            if (p != null) {
                                parts.add(String.valueOf(p));
                            }
                        }
                    }
                }
            }
        }
        List<Map<String, String>> rows = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : byTopic.entrySet()) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("TopicName", entry.getKey());
            row.put("TopicId", "—");
            row.put("Partition", String.join(", ", entry.getValue()));
            rows.add(row);
        }
        return rows;
    }

    private io.github.dengmeiluan.infra.provider.model.CloudNamedResource findCloud(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        try {
            java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> found;
            boolean topic = target.getResourceType() == InfrastructureResourceType.TOPIC;
            String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
            if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
                if (tencentReader == null) {
                    throw new InfrastructureCatalogException(
                            InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                }
                found = topic
                        ? tencentReader.findKafkaTopic(credEnv, source.getRegionId(),
                        source.getInstanceId(), target.getResourceName())
                        : tencentReader.findKafkaConsumerGroup(credEnv,
                        source.getRegionId(), source.getInstanceId(), target.getResourceName());
            } else {
                if (cloudGateway == null) {
                    throw new InfrastructureCatalogException(
                            InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                }
                found = topic
                        ? cloudGateway.findKafkaTopic(credEnv, source.getRegionId(),
                        source.getInstanceId(), target.getResourceName())
                        : cloudGateway.findKafkaConsumerGroup(credEnv,
                        source.getRegionId(), source.getInstanceId(), target.getResourceName());
            }
            return found != null && found.isPresent() ? found.get() : null;
        } catch (InfrastructureCatalogException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
    }

    private InfrastructureResourcePanelVO topicPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
            if (connection == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            Map<String, String> fields = connection.getSafeFields();
            String bootstrap = fields.get("bootstrap.servers");
            if (!hasText(bootstrap)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            String securityProtocol = normalized(fields.get("security.protocol"), "PLAINTEXT");
            String saslMechanism = normalized(fields.get("sasl.mechanism"), "PLAIN");
            if (!safeSecurityProtocol(securityProtocol) || !safeSaslMechanism(saslMechanism)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            char[] password = connection.supportsReveal("password")
                    ? connection.reveal("password").toCharArray() : new char[0];
            try {
                KafkaTopicPanelSnapshot snapshot = dataPlane.describeTopicPanel(
                        bootstrap, securityProtocol, saslMechanism,
                        fields.get("username"), password,
                        properties.getVerification().getConnectTimeoutSeconds(),
                        properties.getVerification().getOperationTimeoutSeconds(),
                        target.getResourceName(), MAX_GROUP_ROWS);
                return buildTopic(target.getResourceName(), snapshot);
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    private InfrastructureResourcePanelVO consumerGroupPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
            if (connection == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            Map<String, String> fields = connection.getSafeFields();
            String bootstrap = fields.get("bootstrap.servers");
            if (!hasText(bootstrap)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            String securityProtocol = normalized(fields.get("security.protocol"), "PLAINTEXT");
            String saslMechanism = normalized(fields.get("sasl.mechanism"), "PLAIN");
            if (!safeSecurityProtocol(securityProtocol) || !safeSaslMechanism(saslMechanism)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            char[] password = connection.supportsReveal("password")
                    ? connection.reveal("password").toCharArray() : new char[0];
            try {
                KafkaConsumerGroupPanelSnapshot snapshot = dataPlane.describeConsumerGroupPanel(
                        bootstrap, securityProtocol, saslMechanism,
                        fields.get("username"), password,
                        properties.getVerification().getConnectTimeoutSeconds(),
                        properties.getVerification().getOperationTimeoutSeconds(),
                        target.getResourceName(), MAX_PARTITION_ROWS);
                return buildConsumerGroup(target.getResourceName(), snapshot);
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    /**
     * 2026-11-21 波9 W-J3：Kafka INSTANCE 面板——集群级 KV。topic/消费组/分区计数
     * 来自既有 scanner 数据面（listTopics/listConsumerGroups/describeTopicMetadata
     * 批量元数据求和）；broker 数/控制器/集群 ID 来自波10 R183 的
     * describeClusterDetails（describeCluster 只读元数据，与 DescribeTopics 同
     * 安全级，同一 Admin 会话语义）。fail-closed：面取不到对应键不发（空 topic
     * 列表无法区分「不可达」与「真空集群」，出 WARN 如实标注）。
     */
    private InfrastructureResourcePanelVO instancePanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
            if (connection == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            Map<String, String> fields = connection.getSafeFields();
            String bootstrap = fields.get("bootstrap.servers");
            if (!hasText(bootstrap)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            String securityProtocol = normalized(fields.get("security.protocol"), "PLAINTEXT");
            String saslMechanism = normalized(fields.get("sasl.mechanism"), "PLAIN");
            if (!safeSecurityProtocol(securityProtocol) || !safeSaslMechanism(saslMechanism)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            char[] password = connection.supportsReveal("password")
                    ? connection.reveal("password").toCharArray() : new char[0];
            try {
                int connectTimeout =
                        properties.getVerification().getConnectTimeoutSeconds();
                int operationTimeout =
                        properties.getVerification().getOperationTimeoutSeconds();
                KafkaCatalogDataPlane.InstancePanelSnapshot instanceSnapshot =
                        dataPlane.describeInstancePanel(bootstrap, securityProtocol,
                                saslMechanism, fields.get("username"), password,
                                connectTimeout, operationTimeout);
                return buildInstance(target.getResourceName(),
                        instanceSnapshot.getTopics(),
                        instanceSnapshot.getTopicMetadata(),
                        instanceSnapshot.getGroups(),
                        instanceSnapshot.getCluster());
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    private InfrastructureResourcePanelVO buildInstance(
            String instance,
            List<String> topics,
            Map<String, KafkaTopicMetadata> topicMetadata,
            List<String> groups,
            Map<String, String> cluster) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "实例", instance, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        // 集群元数据（describeCluster：broker 数/控制器/集群 ID）——空 map 时缺条目不冒充
        if (cluster != null && !cluster.isEmpty()) {
            addClusterEntry(entries, "Broker 数", cluster.get("brokerCount"),
                    "describeCluster 只读元数据");
            addClusterEntry(entries, "控制器 ID", cluster.get("controllerId"),
                    "controller 所在 broker（选举间隙可缺席）");
            addClusterEntry(entries, "集群 ID", cluster.get("clusterId"), null);
        }
        if (topics.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "实时面", "暂无 topic 数据（集群不可达或无 topic）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
        } else {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "Topic 总数", String.valueOf(topics.size()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            // describe 面取不到（空 map）时分区总数不发——不拿 0 冒充
            if (!topicMetadata.isEmpty()) {
                long partitionTotal = 0;
                for (KafkaTopicMetadata metadata : topicMetadata.values()) {
                    partitionTotal += metadata.getPartitionCount();
                }
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "分区总数", PanelTextFormats.formatCount(
                                String.valueOf(partitionTotal)),
                        topicMetadata.size() < topics.size()
                                ? "仅统计元数据可得的 " + topicMetadata.size() + " 个 topic"
                                : "Σ 各 topic 分区数（DescribeTopics 批量元数据）",
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            }
        }
        if (groups != null && !groups.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "消费组总数", String.valueOf(groups.size()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "overview", "集群概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        return new InfrastructureResourcePanelVO(
                "KAFKA_INSTANCE", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    /** describeCluster 元数据条目：值缺席整行不发（fail-closed，不冒充）。 */
    private static void addClusterEntry(
            List<InfrastructureResourcePanelVO.Entry> entries,
            String label, String value, String hint) {
        if (value == null || value.isEmpty()) {
            return;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                label, value, hint, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
    }

    private InfrastructureResourcePanelVO buildTopic(
            String topic, KafkaTopicPanelSnapshot snapshot) {
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(overviewSection(topic, snapshot));
        sections.add(partitionSection(snapshot.getPartitions()));
        sections.add(groupSection(snapshot));
        return new InfrastructureResourcePanelVO(
                "KAFKA_TOPIC", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    private InfrastructureResourcePanelVO buildConsumerGroup(
            String groupId, KafkaConsumerGroupPanelSnapshot snapshot) {
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(groupOverviewSection(groupId, snapshot));
        sections.add(groupPartitionSection(snapshot));
        if (snapshot.hasMemberDetails()) {
            if (!snapshot.getPartitions().isEmpty()) {
                sections.add(groupTopicSummarySection(snapshot));
            }
            sections.add(groupMembersSection(snapshot));
        }
        return new InfrastructureResourcePanelVO(
                "KAFKA_CONSUMER_GROUP", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    private InfrastructureResourcePanelVO.Section groupTopicSummarySection(
            KafkaConsumerGroupPanelSnapshot snapshot) {
        Map<String, long[]> stats = new LinkedHashMap<>();
        Map<String, Set<String>> consumersByTopic = new LinkedHashMap<>();
        for (KafkaConsumerGroupPanelSnapshot.PartitionRow row : snapshot.getPartitions()) {
            long[] agg = stats.computeIfAbsent(row.getTopic(), k -> new long[]{0L, 0L, 0L});
            agg[0]++; // partition count
            if (row.getLag() != null) {
                agg[1] += row.getLag().longValue();
                agg[2] = Math.max(agg[2], row.getLag().longValue());
            }
            Set<String> cset = consumersByTopic.computeIfAbsent(row.getTopic(), k -> new LinkedHashSet<String>());
            if (row.getConsumerId() != null && !row.getConsumerId().isEmpty()) {
                cset.add(row.getConsumerId());
            }
        }
        List<Map.Entry<String, long[]>> ordered = new ArrayList<>(stats.entrySet());
        ordered.sort((a, b) -> {
            int byLag = Long.compare(b.getValue()[1], a.getValue()[1]);
            return byLag != 0 ? byLag : a.getKey().compareTo(b.getKey());
        });
        List<List<String>> rows = new ArrayList<>();
        for (Map.Entry<String, long[]> entry : ordered) {
            Set<String> cset = consumersByTopic.get(entry.getKey());
            rows.add(Arrays.asList(
                    entry.getKey(),
                    String.valueOf(entry.getValue()[0]),
                    PanelTextFormats.formatCount(String.valueOf(entry.getValue()[1])),
                    PanelTextFormats.formatCount(String.valueOf(entry.getValue()[2])),
                    String.valueOf(cset == null ? 0 : cset.size())));
        }
        return new InfrastructureResourcePanelVO.Section(
                "topics", "按 Topic 汇总（" + rows.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("Topic", "分区数", "总堆积", "最大分区堆积", "活跃成员数"),
                rows, null);
    }

    private InfrastructureResourcePanelVO.Section groupMembersSection(
            KafkaConsumerGroupPanelSnapshot snapshot) {
        List<List<String>> rows = new ArrayList<>();
        for (KafkaConsumerGroupPanelSnapshot.MemberRow member : snapshot.getMembers()) {
            rows.add(Arrays.asList(
                    hasText(member.getClientId()) ? member.getClientId() : "—",
                    hasText(member.getClientHost()) ? member.getClientHost() : "—",
                    hasText(member.getConsumerId()) ? member.getConsumerId() : "—",
                    String.valueOf(member.getAssignedPartitions())));
        }
        return new InfrastructureResourcePanelVO.Section(
                "members", "在线消费成员（" + rows.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("Client ID", "客户端 IP", "Consumer ID", "分配分区数"),
                rows, rows.isEmpty() ? "当前无在线消费成员（组空闲或离线）" : null);
    }

    private InfrastructureResourcePanelVO.Section groupOverviewSection(
            String groupId, KafkaConsumerGroupPanelSnapshot snapshot) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费组", groupId, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        if (snapshot.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "实时面", "暂无组数据（组可能已删除或来源暂不可达）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
            return new InfrastructureResourcePanelVO.Section(
                    "overview", "消费组概览",
                    InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                    entries, null, null, null, null);
        }
        String state = snapshot.getState();
        if (state != null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "状态", groupStateText(state), null, groupStateColor(state)));
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "成员数", String.valueOf(snapshot.getMemberCount()), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        long lagTotal = 0;
        long lagMax = 0;
        boolean lagComplete = true;
        for (KafkaConsumerGroupPanelSnapshot.PartitionRow row : snapshot.getPartitions()) {
            if (row.getLag() == null) {
                lagComplete = false;
                continue;
            }
            lagTotal += row.getLag();
            lagMax = Math.max(lagMax, row.getLag());
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "总堆积", PanelTextFormats.formatCount(String.valueOf(lagTotal)),
                lagComplete ? "Σ(最新位点−提交位点)，负值钳 0"
                        : "部分分区最新位点不可得，仅统计可得分区",
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "最大分区堆积", PanelTextFormats.formatCount(String.valueOf(lagMax)),
                lagComplete ? null : "仅统计可得分区",
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "提交分区数", String.valueOf(snapshot.getPartitions().size())
                        + (snapshot.isPartitionsTruncated() ? "（已截断）" : ""),
                snapshot.isPartitionsTruncated()
                        ? "提交分区超过上限，仅统计展示的部分" : null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        return new InfrastructureResourcePanelVO.Section(
                "overview", "消费组概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null);
    }

    private InfrastructureResourcePanelVO.Section groupPartitionSection(
            KafkaConsumerGroupPanelSnapshot snapshot) {
        List<KafkaConsumerGroupPanelSnapshot.PartitionRow> partitions =
                new ArrayList<>(snapshot.getPartitions());
        // 展示序：堆积降序（最堵的分区在前），未知堆积排最后，同值按 topic/分区
        partitions.sort((left, right) -> {
            Long leftLag = left.getLag();
            Long rightLag = right.getLag();
            int byLag;
            if (leftLag == null && rightLag == null) {
                byLag = 0;
            } else if (leftLag == null) {
                return 1;
            } else if (rightLag == null) {
                return -1;
            } else {
                byLag = Long.compare(rightLag, leftLag);
            }
            if (byLag != 0) {
                return byLag;
            }
            int byTopic = left.getTopic().compareTo(right.getTopic());
            return byTopic != 0 ? byTopic
                    : Integer.compare(left.getPartition(), right.getPartition());
        });
        List<List<String>> table = new ArrayList<>();
        for (KafkaConsumerGroupPanelSnapshot.PartitionRow row : partitions) {
            table.add(Arrays.asList(
                    row.getTopic(),
                    String.valueOf(row.getPartition()),
                    formatOffset(row.getCommitted()) == null ? "—" : formatOffset(row.getCommitted()),
                    formatOffset(row.getLatest()) == null ? "—" : formatOffset(row.getLatest()),
                    formatOffset(row.getLag()) == null ? "—" : formatOffset(row.getLag()),
                    row.getConsumerId() == null ? "—" : row.getConsumerId()));
        }
        String note = null;
        if (snapshot.isPartitionsTruncated()) {
            note = "提交分区超过 " + MAX_PARTITION_ROWS + " 个，仅展示前 "
                    + MAX_PARTITION_ROWS + " 个（topic 自然序截取）";
        } else if (partitions.isEmpty()) {
            note = "无提交分区记录（组空闲或位点未提交）";
        }
        return new InfrastructureResourcePanelVO.Section(
                "partitions", "分区堆积明细",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("Topic", "分区", "提交位点", "最新位点", "堆积", "消费实例"),
                table, note);
    }

    private InfrastructureResourcePanelVO.Section overviewSection(
            String topic, KafkaTopicPanelSnapshot snapshot) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "Topic", topic, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        List<KafkaTopicPanelSnapshot.PartitionRow> partitions = snapshot.getPartitions();
        if (partitions.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "实时面", "暂无分区数据（topic 可能已删除或来源暂不可达）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
        } else {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "分区数", String.valueOf(partitions.size()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            KafkaTopicPanelSnapshot.PartitionRow first = partitions.get(0);
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "副本因子", String.valueOf(first.getReplicaCount()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            String messageTotal = totalMessages(partitions);
            if (messageTotal != null) {
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "消息总量（位点差）", messageTotal,
                        "Σ(最新位点−最早位点)，重置过位点或压缩 topic 的口径偏差见官方文档",
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            }
            appendConsumerHealthSummary(entries, snapshot);
        }
        Map<String, String> configs = snapshot.getConfigs();
        configEntry(entries, "清理策略", configs.get("cleanup.policy"), null);
        configEntry(entries, "保留时间", configs.get("retention.ms"),
                formatDurationMillis(configs.get("retention.ms")));
        String retentionBytes = configs.get("retention.bytes");
        configEntry(entries, "保留大小", retentionBytes,
                retentionBytes == null ? null
                        : ("-1".equals(retentionBytes.trim())
                                ? "不限" : PanelTextFormats.formatBytes(retentionBytes)));
        configEntry(entries, "最小同步副本", configs.get("min.insync.replicas"), null);
        String maxMessage = configs.get("max.message.bytes");
        configEntry(entries, "最大消息", maxMessage,
                maxMessage == null ? null : PanelTextFormats.formatBytes(maxMessage));
        return new InfrastructureResourcePanelVO.Section(
                "overview", "Topic 概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null);
    }

    private InfrastructureResourcePanelVO.Section partitionSection(
            List<KafkaTopicPanelSnapshot.PartitionRow> partitions) {
        List<List<String>> table = new ArrayList<>();
        String note = null;
        int limit = Math.min(partitions.size(), MAX_PARTITION_ROWS);
        for (int i = 0; i < limit; i++) {
            KafkaTopicPanelSnapshot.PartitionRow row = partitions.get(i);
            String earliest = formatOffset(row.getEarliest());
            String latest = formatOffset(row.getLatest());
            String messages = row.getEarliest() != null && row.getLatest() != null
                    ? PanelTextFormats.formatCount(
                            String.valueOf(row.getLatest() - row.getEarliest()))
                    : null;
            table.add(Arrays.asList(
                    String.valueOf(row.getPartition()),
                    row.getLeader() < 0 ? "无" : String.valueOf(row.getLeader()),
                    row.getIsrCount() + "/" + row.getReplicaCount(),
                    earliest == null ? "—" : earliest,
                    latest == null ? "—" : latest,
                    messages == null ? "—" : messages));
        }
        if (partitions.isEmpty()) {
            note = "未取得分区路由（describe 不可达或 topic 已删除）";
        } else if (partitions.size() > MAX_PARTITION_ROWS) {
            note = "共 " + partitions.size() + " 个分区，仅展示前 " + MAX_PARTITION_ROWS + " 个";
        }
        return new InfrastructureResourcePanelVO.Section(
                "partitions", "分区与位点", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("分区", "Leader", "ISR/副本", "最早位点", "最新位点", "消息数"),
                table, note);
    }

    private InfrastructureResourcePanelVO.Section groupSection(KafkaTopicPanelSnapshot snapshot) {
        List<KafkaTopicPanelSnapshot.GroupRow> groups = new ArrayList<>(snapshot.getGroups());
        // 展示序是展示语义：堆积降序（最需要关注的组在前），同堆积按组名升序
        groups.sort((left, right) -> {
            int byLag = Long.compare(right.getLagTotal(), left.getLagTotal());
            return byLag != 0 ? byLag : left.getGroupId().compareTo(right.getGroupId());
        });
        List<List<String>> table = new ArrayList<>();
        int limit = Math.min(groups.size(), MAX_GROUP_ROWS);
        for (int i = 0; i < limit; i++) {
            KafkaTopicPanelSnapshot.GroupRow row = groups.get(i);
            table.add(Arrays.asList(
                    row.getGroupId(),
                    groupStateText(row.getState()),
                    String.valueOf(row.getMemberCount()),
                    PanelTextFormats.formatCount(String.valueOf(row.getLagTotal())),
                    String.valueOf(row.getCommittedPartitions())));
        }
        String note = null;
        if (snapshot.isGroupsTruncated()) {
            note = "集群消费组超过 " + MAX_GROUP_ROWS + " 个，仅按名称序核对前 "
                    + MAX_GROUP_ROWS + " 个，未命中不代表无其他关联组";
        } else if (groups.isEmpty()) {
            note = "无关联消费组（无活跃分配且无本 topic 提交记录，或消费组面不可达）";
        }
        return new InfrastructureResourcePanelVO.Section(
                "groups", "关联消费组", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("消费组", "状态", "成员", "堆积", "本 Topic 提交分区"),
                table, note);
    }

    /**
     * 归一化 Topic 消费健康摘要（供抽屉与 AI-Agent 直接回答「分区数/消费者数/是否在线/是否正常」）。
     */
    private static void appendConsumerHealthSummary(
            List<InfrastructureResourcePanelVO.Entry> entries,
            KafkaTopicPanelSnapshot snapshot) {
        List<KafkaTopicPanelSnapshot.GroupRow> groups = snapshot.getGroups();
        int groupCount = groups == null ? 0 : groups.size();
        int onlineGroups = 0;
        int onlineMembers = 0;
        long totalLag = 0L;
        boolean hasDead = false;
        boolean hasRebalancing = false;
        if (groups != null) {
            for (KafkaTopicPanelSnapshot.GroupRow group : groups) {
                if (group == null) {
                    continue;
                }
                int members = Math.max(0, group.getMemberCount());
                if (members > 0 || "Stable".equalsIgnoreCase(group.getState())) {
                    onlineGroups++;
                }
                onlineMembers += members;
                if (group.getLagTotal() > 0L) {
                    totalLag += group.getLagTotal();
                }
                if ("Dead".equalsIgnoreCase(group.getState())) {
                    hasDead = true;
                } else if (group.getState() != null && group.getState().contains("Rebalance")) {
                    hasRebalancing = true;
                }
            }
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "关联消费组数", String.valueOf(groupCount)
                        + (snapshot.isGroupsTruncated() ? "+" : ""),
                snapshot.isGroupsTruncated() ? "集群消费组超上限，仅统计前 " + MAX_GROUP_ROWS + " 个" : null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "在线消费者", onlineMembers > 0 || onlineGroups > 0
                        ? onlineGroups + " 组在线 / " + onlineMembers + " 成员"
                        : "0（无在线成员）",
                "按消费组活跃成员数与 Stable 状态聚合",
                onlineMembers > 0 ? InfrastructureResourcePanelVO.EntryState.OK
                        : (groupCount > 0 ? InfrastructureResourcePanelVO.EntryState.WARN
                                : InfrastructureResourcePanelVO.EntryState.NEUTRAL)));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费总堆积", PanelTextFormats.formatCount(String.valueOf(totalLag)),
                "Σ 各关联消费组在本 Topic 的堆积量",
                totalLag > 0L ? InfrastructureResourcePanelVO.EntryState.WARN
                        : InfrastructureResourcePanelVO.EntryState.OK));
        String healthText;
        InfrastructureResourcePanelVO.EntryState healthState;
        if (groupCount == 0) {
            healthText = "无关联消费组";
            healthState = InfrastructureResourcePanelVO.EntryState.NEUTRAL;
        } else if (hasDead) {
            healthText = "异常（存在已失效消费组）";
            healthState = InfrastructureResourcePanelVO.EntryState.ERROR;
        } else if (onlineMembers == 0 && onlineGroups == 0) {
            healthText = "告警（无在线消费者" + (totalLag > 0L
                    ? "，堆积 " + PanelTextFormats.formatCount(String.valueOf(totalLag)) : "") + "）";
            healthState = InfrastructureResourcePanelVO.EntryState.WARN;
        } else if (hasRebalancing) {
            healthText = "再平衡中（在线 " + onlineMembers + " 成员）";
            healthState = InfrastructureResourcePanelVO.EntryState.WARN;
        } else if (totalLag > 0L) {
            healthText = "存在堆积（在线 " + onlineMembers + " 成员，总堆积 "
                    + PanelTextFormats.formatCount(String.valueOf(totalLag)) + "）";
            healthState = InfrastructureResourcePanelVO.EntryState.WARN;
        } else {
            healthText = "正常（" + onlineGroups + " 组在线 / " + onlineMembers + " 成员，无堆积）";
            healthState = InfrastructureResourcePanelVO.EntryState.OK;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费健康状态", healthText, "综合在线消费者、组状态与总堆积判定", healthState));
    }

    /** 配置键展示：优先人性化值，缺原始值时整行不发（fail-closed）。 */
    private static void configEntry(
            List<InfrastructureResourcePanelVO.Entry> entries,
            String label, String raw, String friendly) {
        if (raw == null || raw.trim().isEmpty()) {
            return;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                label, friendly == null ? raw.trim() : friendly, null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
    }

    /** 消息总量：全部分区双端位点齐才求和（任一端缺失整行不发，不编造部分和）。 */
    private static String totalMessages(List<KafkaTopicPanelSnapshot.PartitionRow> partitions) {
        long total = 0;
        for (KafkaTopicPanelSnapshot.PartitionRow row : partitions) {
            if (row.getEarliest() == null || row.getLatest() == null) {
                return null;
            }
            long delta = row.getLatest() - row.getEarliest();
            if (delta > 0) {
                total += delta;
            }
        }
        return PanelTextFormats.formatCount(String.valueOf(total));
    }

    private static String formatOffset(Long value) {
        return value == null
                ? null : PanelTextFormats.formatCount(String.valueOf(value));
    }

    private static String groupStateText(String state) {
        if (state == null) {
            return "—";
        }
        switch (state) {
            case "Stable": return "稳定";
            case "Empty": return "空闲（无活跃成员）";
            case "Rebalancing":
            case "PreparingRebalance": return "再平衡中";
            case "CompletingRebalance": return "完成再平衡中";
            case "Dead": return "已失效";
            case "New": return "新建";
            default: return state;
        }
    }

    private static InfrastructureResourcePanelVO.EntryState groupStateColor(String state) {
        switch (state) {
            case "Stable": return InfrastructureResourcePanelVO.EntryState.OK;
            case "Empty":
            case "Rebalancing":
            case "PreparingRebalance":
            case "CompletingRebalance":
                return InfrastructureResourcePanelVO.EntryState.WARN;
            case "Dead": return InfrastructureResourcePanelVO.EntryState.ERROR;
            default: return InfrastructureResourcePanelVO.EntryState.NEUTRAL;
        }
    }

    /** retention.ms 人性化（-1=永久保留是 broker 约定语义）；非数字返回 null。 */
    private static String formatDurationMillis(String raw) {
        if (raw == null || !raw.matches("-?\\d+")) {
            return null;
        }
        long ms = Long.parseLong(raw);
        if (ms < 0) {
            return "永久保留";
        }
        long seconds = ms / 1000;
        if (seconds < 60) {
            return seconds + " 秒";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + " 分钟";
        }
        long hours = minutes / 60;
        if (hours < 48) {
            return hours + " 小时";
        }
        return (hours / 24) + " 天";
    }

    // 与 InfrastructureKafkaResourceScanner 同源的连接安全链（bootstrap 直连面共用判定）

    private static boolean safeSecurityProtocol(String value) {
        return "PLAINTEXT".equals(value) || "SSL".equals(value)
                || "SASL_PLAINTEXT".equals(value) || "SASL_SSL".equals(value);
    }

    private static boolean safeSaslMechanism(String value) {
        return "PLAIN".equals(value) || "SCRAM-SHA-256".equals(value)
                || "SCRAM-SHA-512".equals(value);
    }

    private static String normalized(String value, String fallback) {
        return hasText(value) ? value.trim().toUpperCase(Locale.ROOT) : fallback;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
