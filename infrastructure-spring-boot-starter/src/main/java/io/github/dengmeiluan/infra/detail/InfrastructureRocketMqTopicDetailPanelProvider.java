package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RocketMqTopicPanelProbe;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * RocketMQ topic 元信息面板（2026-09-04）：与官方控制台对齐的 topic 状态 +
 * 关联消费组堆积/订阅面。
 *
 * <ul>
 *   <li>NACOS 来源（namesrvaddr 可解析）：DefaultMQAdminExt 只读探针——路由/配置/
 *       queryTopicConsumeByWho + 逐组 examineConsumeStats（堆积=brokerOffset−
 *       consumerOffset，负值钳 0）；</li>
 *   <li>ALIYUN 来源：云清单网关属性直出（有什么给什么）；</li>
 *   <li>SELF_HOSTED：仅 dashboard 枚举面，无 admin 通道——如实不支持。</li>
 * </ul>
 *
 * <p><b>面板 VO 护栏（2026-11-21 波9）</b>：当前面板条目=结构事实（名称/状态/堆积/
 * 订阅关系），<b>无凭据字段是契约</b>——host/endpoint/账号/凭据的可见性由 MCP 侧按
 * {@code McpCredentialPolicy} 口径裁剪（对齐 McpToolInvoker 统一搜索投影处的同类注释），
 * 面板不经手那道裁剪；往本 provider 的面板 Entry 加 host/endpoint/账号/凭据类字段前
 * 必须同步评估 MCP 口径裁剪，否则面板就是绕过口径的旁路。
 *
 * <p>2026-11-22 INSTANCE 收编：实例概览面板（实例名/环境/来源 + topic/消费组目录
 * 计数 + 扫描健康）全部来自既有表聚合（infra_resource_catalog 活跃行 COUNT +
 * scan_state 最近态，catalog mapper 只读方法），**零数据面端点**——Milvus INSTANCE
 * 「既有通道聚合」同款判例（该产品无 admin 通道的 SELF_HOSTED 来源也有目录行，
 * 如实出目录面而非不支持）。</p>
 */
@Component
public class InfrastructureRocketMqTopicDetailPanelProvider implements ResourceDetailPanelProvider {

    /** 消费组行数上限：单 topic 关联组数通常个位数，上限只防病态集群。 */
    private static final int MAX_GROUP_ROWS = 50;
    /** 消费组反查订阅面时的 Topic 扫描上限（每条一次 DescribeTopic，有界才敢在面板里跑）。 */
    private static final int MAX_SUBSCRIPTION_SCAN_TOPICS = 300;
    private static final long TTL_SECONDS = 60;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private final InfrastructureConnectionResolver resolver;
    private final RocketMqTopicPanelProbe probe;
    private final AliyunCloudInventoryGateway cloudGateway;
    private final InfrastructureResourceCatalogMapper catalogMapper;
    private final InfrastructureResourceScanStateMapper scanStateMapper;
    private final InfrastructureCatalogRuntime runtime;

    /** 2026-11-30：腾讯云 TROCKET 读链（可选装配）。null 时 TENCENT 面板如实不可用。 */
    private io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader tencentReader;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTencentReader(
            io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader reader) {
        this.tencentReader = reader;
    }

    public InfrastructureRocketMqTopicDetailPanelProvider(
            InfrastructureConnectionResolver resolver,
            RocketMqTopicPanelProbe probe,
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureResourceScanStateMapper scanStateMapper,
            InfrastructureCatalogRuntime runtime) {
        if (resolver == null || probe == null || cloudGateway == null
                || catalogMapper == null || scanStateMapper == null || runtime == null) {
            throw new IllegalArgumentException("RocketMQ panel provider dependencies are required");
        }
        this.resolver = resolver;
        this.probe = probe;
        this.cloudGateway = cloudGateway;
        this.catalogMapper = catalogMapper;
        this.scanStateMapper = scanStateMapper;
        this.runtime = runtime;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.ROCKETMQ);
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
            throw new UnsupportedOperationException("RocketMQ panels require a target");
        }
        // 2026-11-22 INSTANCE 收编：目录/扫描态聚合面，不分 provider 来源
        // （SELF_HOSTED 无 admin 通道也有目录行——与 topic/group 的实时面分派不同）。
        if (target.getResourceType() == InfrastructureResourceType.INSTANCE) {
            return instancePanels(source, target);
        }
        if (target.getResourceType() == InfrastructureResourceType.CONSUMER_GROUP) {
            return consumerGroupPanels(source, target);
        }
        if (target.getResourceType() != InfrastructureResourceType.TOPIC) {
            throw new UnsupportedOperationException(
                    "RocketMQ panels support INSTANCE, TOPIC and CONSUMER_GROUP only");
        }
        switch (source.getProviderType()) {
            case NACOS:
                return nacosPanels(source, target);
            case ALIYUN:
                return aliyunPanels(source, target);
            case TENCENT:
                return tencentTopicPanels(source, target);
            default:
                throw new UnsupportedOperationException(
                        "RocketMQ panels require NACOS or ALIYUN source");
        }
    }

    /**
     * 2026-11-22 RocketMQ INSTANCE 面板：实例概览（KV 单节）——全部来自既有表聚合，
     * 零数据面端点（Milvus INSTANCE「既有通道聚合」判例；RocketMQ 这里聚合的是目录
     * 表而非 data plane）。逐字段来源：
     * <ul>
     *   <li>实例（=目录行 resourceName，即 instanceId）/ 实例名 / 环境 / 来源：
     *       {@link InfrastructureSource}（verificationSource 从目录行重建，字段缺席
     *       如实省略条目）；</li>
     *   <li>Topic 数 / 消费组数：infra_resource_catalog 同 (origin, product, instance)
     *       活跃行 COUNT（{@code selectInstanceResourceCounts} 只读聚合）；计数=0 出
     *       WARN + hint（深扫未覆盖与确无在目录面不可分，不武断下结论）；</li>
     *   <li>扫描健康：scan_state 该 sourceKey 最近态（SUCCESS/PARTIAL/FAILED →
     *       OK/WARN/ERROR 色 + 最近尝试时间 + 连续失败计数）；无行=从未扫描 WARN。</li>
     * </ul>
     * 聚合查询失败 fail-closed 抛 SOURCE_PARTIAL（不编造目录面）；section note 声明
     * 「非集群实时面」口径（字段口径=最近一次扫描的目录快照）。
     */
    private InfrastructureResourcePanelVO instancePanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        Map<String, Long> typeCounts = new LinkedHashMap<>();
        try {
            List<InfrastructureFacetCountVO> countRows = catalogMapper.selectInstanceResourceCounts(
                    runtime.origin(), InfrastructureProductType.ROCKETMQ,
                    source.getInstanceId());
            if (countRows != null) {
                for (InfrastructureFacetCountVO row : countRows) {
                    if (row != null && row.getFacetValue() != null) {
                        typeCounts.put(row.getFacetValue(), row.getFacetCount());
                    }
                }
            }
        } catch (RuntimeException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "实例", target.getResourceName(), "目录行实例标识（instanceId）",
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entry(entries, "实例名", source.getInstanceName());
        entry(entries, "环境", source.getEnvironment());
        entry(entries, "来源", providerText(source.getProviderType()));
        // 查询成功无行=0（WARN，深扫未覆盖与确无不可分）；查询失败已在上方 fail-closed
        countEntry(entries, "Topic 数", countOrZero(typeCounts, "TOPIC"));
        countEntry(entries, "消费组数", countOrZero(typeCounts, "CONSUMER_GROUP"));
        scanHealthEntries(entries, source.getSourceKey());
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "overview", "实例概览（目录聚合）",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null,
                "目录聚合面（最近一次扫描快照），非集群实时判定——topic/消费组计数取决于扫描覆盖"));
        return new InfrastructureResourcePanelVO(
                "ROCKETMQ_INSTANCE", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    /** 目录无该类型行=0（与「查询失败」分开——后者 fail-closed 抛域码）。 */
    private static Long countOrZero(Map<String, Long> counts, String type) {
        Long value = counts.get(type);
        return value == null ? Long.valueOf(0L) : value;
    }

    /** 目录计数条目：>0 中性 + 口径 hint；=0 WARN（深扫未覆盖与确无不可分）。 */
    private static void countEntry(
            List<InfrastructureResourcePanelVO.Entry> entries, String label, Long count) {
        if (count == null) {
            return;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                label, PanelTextFormats.formatCount(String.valueOf(count)),
                count > 0 ? "infra_resource_catalog 活跃行计数"
                        : "目录暂无该类型活跃行（深扫未覆盖或确无）",
                count > 0 ? InfrastructureResourcePanelVO.EntryState.NEUTRAL
                        : InfrastructureResourcePanelVO.EntryState.WARN));
    }

    /** 扫描健康条目：scan_state 最近态；查询失败 fail-closed，无行=从未扫描 WARN。 */
    private void scanHealthEntries(
            List<InfrastructureResourcePanelVO.Entry> entries, String sourceKey) {
        InfrastructureResourceScanState state = null;
        try {
            List<InfrastructureResourceScanState> states = sourceKey == null ? null
                    : scanStateMapper.selectBySourceKeys(
                            runtime.origin(), Collections.singletonList(sourceKey));
            if (states != null && !states.isEmpty()) {
                state = states.get(0);
            }
        } catch (RuntimeException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        if (state == null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "扫描健康", "从未扫描（scan_state 无该来源行）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
            return;
        }
        StringBuilder value = new StringBuilder(scanStatusText(state.getStatus()));
        if (state.getLastAttemptAt() != null) {
            value.append("（最近尝试 ")
                    .append(TIME_FORMAT.format(
                            state.getLastAttemptAt().toInstant(ZoneOffset.UTC)));
        }
        if (state.getConsecutiveFailures() != null && state.getConsecutiveFailures() > 0) {
            value.append(value.indexOf("（") >= 0 ? "，连续失败 " : "（连续失败 ")
                    .append(state.getConsecutiveFailures()).append(" 次");
        }
        if (value.indexOf("（") >= 0) {
            value.append("）");
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "扫描健康", value.toString(), "scan_state 最近一次扫描态",
                scanStatusState(state.getStatus())));
    }

    private static String scanStatusText(io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus status) {
        if (status == null) {
            return "未知";
        }
        switch (status) {
            case SUCCESS: return "正常";
            case PARTIAL: return "部分成功";
            case FAILED: return "失败";
            default: return status.name();
        }
    }

    private static InfrastructureResourcePanelVO.EntryState scanStatusState(
            io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus status) {
        if (status == io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus.SUCCESS) {
            return InfrastructureResourcePanelVO.EntryState.OK;
        }
        if (status == io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus.FAILED) {
            return InfrastructureResourcePanelVO.EntryState.ERROR;
        }
        return InfrastructureResourcePanelVO.EntryState.WARN;
    }

    /** 来源展示：枚举名 + 中文注解（与前端 providerTypeLabel 口径对应，服务端格式化纪律）。 */
    private static String providerText(InfrastructureProviderType providerType) {
        if (providerType == null) {
            return null;
        }
        switch (providerType) {
            case ALIYUN: return "ALIYUN（云清单）";
            case NACOS: return "NACOS（配置中心）";
            case SELF_HOSTED: return "SELF_HOSTED（自建）";
            default: return providerType.name();
        }
    }

    private InfrastructureResourcePanelVO nacosPanels(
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
            // 与 InfrastructureRocketMqResourceScanner.topicConfigs 同判：namesrvaddr 缺失即源不可用
            Map<String, String> fields = connection.getSafeFields();
            String namesrvAddr = fields.get("namesrvaddr");
            if (namesrvAddr == null || namesrvAddr.trim().isEmpty()) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            // ACL 凭据与 InfrastructureRocketMqConnectionVerifier 同源取法（AK 明文 safe 字段，
            // SK/token 走 reveal，用后清零）
            char[] secretKey = connection.supportsReveal("secretKey")
                    ? connection.reveal("secretKey").toCharArray() : new char[0];
            char[] token = connection.supportsReveal("token")
                    ? connection.reveal("token").toCharArray() : new char[0];
            try {
                RocketMqTopicPanelProbe.TopicPanelData data = probe.collect(
                        namesrvAddr, fields.get("accesskey"), secretKey, token,
                        target.getResourceName(), MAX_GROUP_ROWS);
                List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
                sections.add(topicSection(target.getResourceName(), data));
                sections.add(routeSection(data.getRouteRows()));
                sections.add(groupSection(data));
                return new InfrastructureResourcePanelVO(
                        "ROCKETMQ_TOPIC", System.currentTimeMillis(), TTL_SECONDS,
                        Collections.unmodifiableList(sections));
            } finally {
                java.util.Arrays.fill(secretKey, '\0');
                java.util.Arrays.fill(token, '\0');
            }
        });
    }

    private InfrastructureResourcePanelVO.Section topicSection(
            String topicName, RocketMqTopicPanelProbe.TopicPanelData data) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "Topic", topicName, null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        Map<String, String> config = data.getConfig();
        if (config.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "配置", "暂无配置数据（路由不可达或 topic 已删除）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
        } else {
            entry(entries, "读队列数", config.get("readQueueNums"));
            entry(entries, "写队列数", config.get("writeQueueNums"));
            entry(entries, "读写权限", permText(config.get("perm")));
            entry(entries, "顺序消息", "true".equals(config.get("order"))
                    ? "是（顺序类型）" : "否（并发类型）");
            entry(entries, "sysFlag", config.get("topicSysFlag"));
        }
        return new InfrastructureResourcePanelVO.Section(
                "topic", "Topic 元信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null);
    }

    private InfrastructureResourcePanelVO.Section routeSection(
            List<Map<String, String>> routeRows) {
        List<String> columns = Arrays.asList("Broker", "读队列", "写队列", "权限");
        List<List<String>> rows = new ArrayList<>();
        if (routeRows != null) {
            for (Map<String, String> row : routeRows) {
                rows.add(Arrays.asList(
                        value(row.get("broker")),
                        value(row.get("readQueues")),
                        value(row.get("writeQueues")),
                        permText(row.get("perm"))));
            }
        }
        return new InfrastructureResourcePanelVO.Section(
                "route", "路由分布",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, columns, rows,
                rows.isEmpty() ? "未取得路由数据（topic 可能已删除或 name server 不可达）" : null);
    }

    private InfrastructureResourcePanelVO.Section groupSection(
            RocketMqTopicPanelProbe.TopicPanelData data) {
        List<String> columns = Arrays.asList(
                "消费组", "Broker 最新位点", "消费位点", "堆积量", "最近消费时间", "消费 TPS");
        List<List<String>> rows = new ArrayList<>();
        for (Map<String, String> row : data.getGroupRows()) {
            rows.add(Arrays.asList(
                    value(row.get("group")),
                    formatCount(row.get("brokerOffset")),
                    formatCount(row.get("consumerOffset")),
                    formatCount(row.get("lag")),
                    lastTime(row.get("lastTimestamp"), row.get("lag")),
                    tps(row.get("consumeTps"))));
        }
        String note;
        if (data.isGroupsFailed()) {
            note = "消费组关联查询不可用（该集群不允许枚举消费组或查询超时）";
        } else if (data.isGroupsTruncated()) {
            note = "共 " + data.getTotalGroups() + " 个消费组，仅展示前 "
                    + MAX_GROUP_ROWS + " 个";
        } else if (rows.isEmpty()) {
            note = "该 topic 暂无在线消费组（或消费组关联查询不可用）";
        } else {
            note = null;
        }
        return new InfrastructureResourcePanelVO.Section(
                "groups", "关联消费组（堆积/位点）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, columns, rows, note);
    }

    /** 消费组面板队列行上限：组全量位点通常几十行，上限只防病态大订阅。 */
    private static final int MAX_QUEUE_ROWS = 200;
    /** 订阅 topic 汇总行上限。 */
    private static final int MAX_TOPIC_ROWS = 50;

    /**
     * RocketMQ 消费组面板（2026-09-05 第二十九轮，Kafka 双件套同范式——SPI 每产品一个
     * provider，CONSUMER_GROUP 收编进本 provider 按 resourceType 分派）：组全量位点
     * （examineConsumeStats）聚合出概览/订阅 topic/队列明细 + 在线消费实例。
     */
    private InfrastructureResourcePanelVO consumerGroupPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source.getProviderType() == InfrastructureProviderType.NACOS) {
            return nacosGroupPanels(source, target);
        }
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN) {
            return aliyunGroupPanels(source, target);
        }
        if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
            return tencentGroupPanels(source, target);
        }
        throw new UnsupportedOperationException(
                "RocketMQ group panels require NACOS, ALIYUN or TENCENT source");
    }

    private InfrastructureResourcePanelVO nacosGroupPanels(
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
            String namesrvAddr = fields.get("namesrvaddr");
            if (namesrvAddr == null || namesrvAddr.trim().isEmpty()) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            char[] secretKey = connection.supportsReveal("secretKey")
                    ? connection.reveal("secretKey").toCharArray() : new char[0];
            char[] token = connection.supportsReveal("token")
                    ? connection.reveal("token").toCharArray() : new char[0];
            try {
                RocketMqTopicPanelProbe.GroupPanelData data = probe.collectGroup(
                        namesrvAddr, fields.get("accesskey"), secretKey, token,
                        target.getResourceName(), MAX_QUEUE_ROWS);
                List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
                sections.add(groupOverviewSection(target.getResourceName(), data));
                sections.add(topicSubscriptionsSection(data));
                sections.add(queueDetailSection(data));
                sections.add(connectionsSection(data));
                return new InfrastructureResourcePanelVO(
                        "ROCKETMQ_CONSUMER_GROUP", System.currentTimeMillis(), TTL_SECONDS,
                        Collections.unmodifiableList(sections));
            } finally {
                java.util.Arrays.fill(secretKey, '\0');
                java.util.Arrays.fill(token, '\0');
            }
        });
    }

    private InfrastructureResourcePanelVO.Section groupOverviewSection(
            String groupName, RocketMqTopicPanelProbe.GroupPanelData data) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费组", groupName, null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        if (data.isStatsNotExist()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "组状态", "离线或全集群无位点（组可能已下线或从未消费）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
        } else {
            long totalLag = 0;
            long lastTimestamp = -1;
            int queueCount = 0;
            for (Map<String, String> row : data.getQueueRows()) {
                queueCount++;
                totalLag += Long.parseLong(row.get("lag"));
                lastTimestamp = Math.max(lastTimestamp, parseLongOr(
                        row.get("lastTimestamp"), -1));
            }
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "订阅队列数", queueCount
                        + (data.isTruncated() ? "+（仅取前 " + MAX_QUEUE_ROWS + " 行聚合）" : ""),
                    null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "总堆积", formatCount(String.valueOf(totalLag)), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "消费 TPS", tps(String.valueOf(
                            Math.round(data.getConsumeTps() * 10.0) / 10.0)), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "最近消费时间", lastTime(lastTimestamp, totalLag), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        return new InfrastructureResourcePanelVO.Section(
                "group", "消费组元信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null);
    }

    /** 订阅 topic 汇总：队列行按 topic 聚合（堆积降序——展示序归 provider）。 */
    private InfrastructureResourcePanelVO.Section topicSubscriptionsSection(
            RocketMqTopicPanelProbe.GroupPanelData data) {
        Map<String, List<Map<String, String>>> byTopic = new LinkedHashMap<>();
        for (Map<String, String> row : data.getQueueRows()) {
            byTopic.computeIfAbsent(row.get("topic"), ignored -> new ArrayList<>())
                    .add(row);
        }
        List<Map<String, Object>> aggregations = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, String>>> entry : byTopic.entrySet()) {
            long brokerOffset = 0;
            long consumerOffset = 0;
            long lag = 0;
            long lastTimestamp = -1;
            for (Map<String, String> row : entry.getValue()) {
                brokerOffset += parseLongOr(row.get("brokerOffset"), 0);
                consumerOffset += parseLongOr(row.get("consumerOffset"), 0);
                lag += parseLongOr(row.get("lag"), 0);
                lastTimestamp = Math.max(lastTimestamp,
                        parseLongOr(row.get("lastTimestamp"), -1));
            }
            Map<String, Object> agg = new LinkedHashMap<>();
            agg.put("topic", entry.getKey());
            agg.put("queues", entry.getValue().size());
            agg.put("lag", lag);
            agg.put("lastTimestamp", lastTimestamp);
            aggregations.add(agg);
        }
        aggregations.sort((left, right) -> Long.compare(
                (Long) right.get("lag"), (Long) left.get("lag")));
        boolean topicsTruncated = aggregations.size() > MAX_TOPIC_ROWS;
        List<String> columns = Arrays.asList(
                "Topic", "队列数", "堆积量", "最近消费时间");
        List<List<String>> rows = new ArrayList<>();
        for (Map<String, Object> agg : aggregations) {
            if (rows.size() >= MAX_TOPIC_ROWS) {
                break;
            }
            long lastTimestamp = (Long) agg.get("lastTimestamp");
            rows.add(Arrays.asList(
                    (String) agg.get("topic"),
                    String.valueOf(agg.get("queues")),
                    formatCount(String.valueOf(agg.get("lag"))),
                    lastTime(lastTimestamp, (Long) agg.get("lag"))));
        }
        String note;
        if (data.isStatsNotExist()) {
            note = "该组当前无位点数据（组可能已下线或从未消费）";
        } else if (topicsTruncated) {
            note = "订阅 topic 超过 " + MAX_TOPIC_ROWS + " 个，仅展示堆积最多的前 "
                    + MAX_TOPIC_ROWS + " 个";
        } else {
            note = null;
        }
        return new InfrastructureResourcePanelVO.Section(
                "topics", "订阅 Topic（堆积降序）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, columns, rows, note);
    }

    private InfrastructureResourcePanelVO.Section queueDetailSection(
            RocketMqTopicPanelProbe.GroupPanelData data) {
        List<String> columns = Arrays.asList(
                "Topic", "Broker", "队列", "Broker 最新位点", "消费位点", "堆积量", "最近消费时间");
        List<List<String>> rows = new ArrayList<>();
        for (Map<String, String> row : data.getQueueRows()) {
            rows.add(Arrays.asList(
                    value(row.get("topic")),
                    value(row.get("broker")),
                    value(row.get("queueId")),
                    formatCount(row.get("brokerOffset")),
                    formatCount(row.get("consumerOffset")),
                    formatCount(row.get("lag")),
                    lastTime(row.get("lastTimestamp"),
                            parseLongOr(row.get("lag"), -1L))));
        }
        String note;
        if (data.isStatsNotExist()) {
            note = "该组当前无位点数据";
        } else if (data.isTruncated()) {
            note = "队列位点共 " + data.getTotalQueues() + " 行，仅展示前 "
                    + MAX_QUEUE_ROWS + " 行（topic 自然序）";
        } else if (rows.isEmpty()) {
            note = null;
        } else {
            note = null;
        }
        return new InfrastructureResourcePanelVO.Section(
                "queues", "队列位点明细",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, columns, rows, note);
    }

    private InfrastructureResourcePanelVO.Section connectionsSection(
            RocketMqTopicPanelProbe.GroupPanelData data) {
        List<String> columns = Arrays.asList("实例地址", "客户端 ID", "版本", "语言");
        List<List<String>> rows = new ArrayList<>();
        for (Map<String, String> row : data.getConnectionRows()) {
            rows.add(Arrays.asList(
                    value(row.get("clientAddr")),
                    value(row.get("clientId")),
                    value(row.get("clientVersion")),
                    value(row.get("language"))));
        }
        String note = data.isConnectionsFailed()
                ? "在线实例查询不可用（不影响位点面）"
                : (rows.isEmpty() ? "无在线消费实例（组离线的正常形态）" : null);
        return new InfrastructureResourcePanelVO.Section(
                "connections", "在线消费实例",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, columns, rows, note);
    }

    private InfrastructureResourcePanelVO aliyunGroupPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费组", target.getResourceName(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "实时面", "云端来源暂未接入消费组位点/实例通道", null,
                InfrastructureResourcePanelVO.EntryState.WARN));
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "group", "消费组元信息（云清单）",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        return new InfrastructureResourcePanelVO(
                "ROCKETMQ_CONSUMER_GROUP", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    private static long parseLongOr(String raw, long fallback) {
        if (raw == null || !raw.matches("\\d+")) {
            return fallback;
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    /** 腾讯云 TROCKET Topic 面板：DescribeTopicDetail 标量属性直出（与 cloud-detail 同源）。 */
    private InfrastructureResourcePanelVO tencentTopicPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (tencentReader == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        Optional<CloudNamedResource> found;
        try {
            found = tencentReader.findRocketMqTopic(
                    source.getEnvironment(), source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        } catch (RuntimeException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        if (found == null || !found.isPresent()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "Topic", target.getResourceName(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        for (Map.Entry<String, String> attribute
                : sortAttributes(found.get().getAttributes())) {
            cloudEntry(entries, attribute.getKey(), attribute.getValue());
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "topic", "Topic 基础信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        sections.add(subscriptionGroupsSection(source, target));
        return new InfrastructureResourcePanelVO(
                "ROCKETMQ_TOPIC_TENCENT", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    /**
     * 消费组「订阅 Topic」表（2026-11-30）：TROCKET 的 DescribeConsumerGroup 不回订阅面，
     * 但 Topic 详情里的 SubscriptionData 带 ConsumerGroup。反查 = 遍历实例 Topic 列表，
     * 命中即得（有界：只查前 300 个 topic，超出如实标注，避免一次面板打爆云 API）。
     * 读失败返回 null（不编造空表）。
     */
    private InfrastructureResourcePanelVO.Section subscribedTopicsSection(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (tencentReader == null) {
            return null;
        }
        List<String> topics;
        try {
            List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> all =
                    tencentReader.listRocketMqTopics(source.getEnvironment(),
                            source.getRegionId(), source.getInstanceId());
            topics = new ArrayList<>();
            for (io.github.dengmeiluan.infra.provider.model.CloudNamedResource topic : all) {
                if (topic != null && topic.getName() != null) {
                    topics.add(topic.getName());
                }
            }
        } catch (RuntimeException exception) {
            return null;
        }
        int scanned = 0;
        List<List<String>> rows = new ArrayList<>();
        boolean truncated = false;
        for (String topic : topics) {
            if (scanned >= MAX_SUBSCRIPTION_SCAN_TOPICS) {
                truncated = true;
                break;
            }
            scanned++;
            List<Map<String, String>> subscriptions;
            try {
                subscriptions = tencentReader.listRocketMqTopicSubscriptions(
                        source.getEnvironment(), source.getRegionId(),
                        source.getInstanceId(), topic);
            } catch (RuntimeException exception) {
                continue;
            }
            for (Map<String, String> subscription : subscriptions) {
                if (!target.getResourceName().equals(subscription.get("ConsumerGroup"))) {
                    continue;
                }
                rows.add(Arrays.asList(topic,
                        "true".equalsIgnoreCase(subscription.get("IsOnline")) ? "在线" : "离线",
                        CloudFieldFormatter.value("ConsumeType", subscription.get("ConsumeType")),
                        subscription.get("SubString") == null ? "" : subscription.get("SubString"),
                        CloudFieldFormatter.value("ExpressionType", subscription.get("ExpressionType")),
                        subscription.get("ConsumerLag") == null ? "" : subscription.get("ConsumerLag")));
            }
        }
        if (rows.isEmpty()) {
            return null;
        }
        return new InfrastructureResourcePanelVO.Section(
                "subscribedTopics", "订阅 Topic（" + rows.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("Topic", "状态", "消费方式", "订阅规则", "过滤类型", "堆积量"),
                rows, truncated ? "仅扫描前 " + MAX_SUBSCRIPTION_SCAN_TOPICS + " 个 Topic" : null);
    }

    /** 控制台「订阅 Group」表：组名 / 在线 / 消费方式 / 订阅规则 / 堆积量。 */
    private InfrastructureResourcePanelVO.Section subscriptionGroupsSection(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        List<Map<String, String>> rows;
        try {
            rows = tencentReader.listRocketMqTopicSubscriptions(
                    source.getEnvironment(), source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        } catch (RuntimeException exception) {
            rows = Collections.emptyList();
        }
        List<List<String>> rendered = new ArrayList<>();
        for (Map<String, String> row : rows) {
            rendered.add(Arrays.asList(
                    text(row, "ConsumerGroup"),
                    "true".equalsIgnoreCase(text(row, "IsOnline")) ? "在线" : "离线",
                    CloudFieldFormatter.value("ConsumeType", text(row, "ConsumeType")),
                    text(row, "SubString"),
                    CloudFieldFormatter.value("ExpressionType", text(row, "ExpressionType")),
                    text(row, "ConsumerLag")));
        }
        String note = rows.isEmpty()
                ? "该 Topic 暂无订阅 Group（云侧返回空，不是加载失败）"
                : (rows.size() >= 200 ? "仅展示前 200 行" : null);
        return new InfrastructureResourcePanelVO.Section(
                "subscriptions", "订阅 Group（" + rows.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("消费组", "状态", "消费方式", "订阅规则", "过滤类型", "堆积量"),
                rendered, note);
    }

    private static String text(Map<String, String> row, String key) {
        String value = row.get(key);
        return value == null ? "" : value;
    }

    /** 腾讯云 TROCKET 消费组面板：DescribeConsumerGroup 标量属性直出。 */
    private InfrastructureResourcePanelVO tencentGroupPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (tencentReader == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        Optional<CloudNamedResource> found;
        try {
            found = tencentReader.findRocketMqConsumerGroup(
                    source.getEnvironment(), source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        } catch (RuntimeException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        if (found == null || !found.isPresent()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费组", target.getResourceName(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "实例 ID", source.getInstanceId(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        for (Map.Entry<String, String> attribute
                : sortAttributes(found.get().getAttributes())) {
            cloudEntry(entries, attribute.getKey(), attribute.getValue());
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "group", "消费组基础信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        InfrastructureResourcePanelVO.Section topics = subscribedTopicsSection(source, target);
        if (topics != null) {
            sections.add(topics);
        }
        return new InfrastructureResourcePanelVO(
                "ROCKETMQ_CONSUMER_GROUP", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    private InfrastructureResourcePanelVO aliyunPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        Optional<CloudNamedResource> found;
        try {
            found = cloudGateway.findRocketMqTopic(
                    source.getEnvironment(), source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        } catch (RuntimeException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        if (found == null || !found.isPresent()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "Topic", target.getResourceName(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        for (Map.Entry<String, String> attribute
                : sortAttributes(found.get().getAttributes())) {
            entry(entries, attribute.getKey(), attribute.getValue());
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "topic", "Topic 元信息（云清单属性）",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "groups", "关联消费组（堆积/位点）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Collections.singletonList("消费组"),
                Collections.<List<String>>emptyList(),
                "云端来源暂未接入堆积/位点通道"));
        return new InfrastructureResourcePanelVO(
                "ROCKETMQ_TOPIC_CLOUD", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    private static List<Map.Entry<String, String>> sortAttributes(
            Map<String, String> attributes) {
        List<Map.Entry<String, String>> entries =
                new ArrayList<>(attributes.entrySet());
        entries.sort(Map.Entry.comparingByKey());
        return entries;
    }

    /** 权限位解码（perm=4 读 / 2 写，与 RocketMQ 官方控制台口径一致）。 */
    static String permText(String perm) {
        if (perm == null || !perm.matches("\\d+")) {
            return null;
        }
        int value = Integer.parseInt(perm);
        boolean read = (value & 4) != 0;
        boolean write = (value & 2) != 0;
        if (read && write) {
            return "读+写";
        }
        if (read) {
            return "只读（写禁止）";
        }
        if (write) {
            return "只写";
        }
        return "禁止读写";
    }

    /** 云属性行：中文标签 + 枚举/时间翻译 + 在线状态染色；RequestId 等噪声丢弃。 */
    private static void cloudEntry(List<InfrastructureResourcePanelVO.Entry> entries,
                                   String key, String raw) {
        String label = CloudFieldFormatter.label(key);
        if (label == null || raw == null || raw.trim().isEmpty()) {
            return;
        }
        String tail = key.substring(key.lastIndexOf('.') + 1);
        InfrastructureResourcePanelVO.EntryState state = InfrastructureResourcePanelVO.EntryState.NEUTRAL;
        if ("IsOnline".equals(tail)) {
            state = "true".equalsIgnoreCase(raw) ? InfrastructureResourcePanelVO.EntryState.OK
                    : InfrastructureResourcePanelVO.EntryState.WARN;
        } else if ("ConsumeEnable".equals(tail)) {
            state = "true".equalsIgnoreCase(raw) ? InfrastructureResourcePanelVO.EntryState.OK
                    : InfrastructureResourcePanelVO.EntryState.ERROR;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                label, CloudFieldFormatter.value(tail, raw), null, state));
    }

    private static void entry(
            List<InfrastructureResourcePanelVO.Entry> entries, String label, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                label, value, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
    }

    private static String value(String raw) {
        return raw == null || raw.isEmpty() ? "—" : raw;
    }

    /** 千分位；非数字原样返回「—」（展示层兜底，格式化口径在 PanelTextFormats）。 */
    static String formatCount(String raw) {
        String formatted = PanelTextFormats.formatCount(raw);
        return formatted == null ? "—" : formatted;
    }

    private static String lastTime(String epochMillis, String lagRaw) {
        long lag = -1;
        try {
            lag = Long.parseLong(lagRaw);
        } catch (NumberFormatException ignored) {
            // 非数字 lag 保持 -1，走未知态
        }
        long ts = -1;
        if (epochMillis != null && epochMillis.matches("\\d+")) {
            ts = Long.parseLong(epochMillis);
        }
        return lastTime(ts, lag);
    }

    private static String lastTime(String epochMillis, long lag) {
        long ts = -1;
        if (epochMillis != null && epochMillis.matches("\\d+")) {
            ts = Long.parseLong(epochMillis);
        }
        return lastTime(ts, lag);
    }

    private static String lastTime(long epochMillis, long lag) {
        if (epochMillis <= 0) {
            // epoch 0 = 从未消费成功（broker 侧默认值）。堆积为 0 说明消费组实时跟平
            // 最新位点（追平态 broker 不回填消费时间戳），如实出「已追平」而非 —；
            // 有堆积却无时间戳才是真正的未知态，仍出 —。
            return lag == 0 ? "已追平最新位点" : "—";
        }
        return TIME_FORMAT.format(Instant.ofEpochMilli(epochMillis));
    }

    private static String tps(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "—";
        }
        try {
            double value = Double.parseDouble(raw);
            return String.format(Locale.ROOT, "%.1f 条/秒", value);
        } catch (NumberFormatException exception) {
            return "—";
        }
    }
}
