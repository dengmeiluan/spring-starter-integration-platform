package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureCloudEnvironmentResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
    private static final long TTL_SECONDS = 60;
    private static final long CLOUD_ENRICH_DEADLINE_MS = 1750L;
    private static final ExecutorService CLOUD_PANEL_POOL = Executors.newFixedThreadPool(6, runnable -> {
        Thread thread = new Thread(runnable, "infra-rmq-cloud-panel");
        thread.setDaemon(true);
        return thread;
    });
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
    /** 云 OpenAPI 元数据服务（可选装配）：为阿里云 RocketMQ 4/5 与腾讯云 TROCKET 提供实时订阅、堆积与在线客户端 IP。 */
    private InfrastructureCloudMetadataService cloudMetadataService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTencentReader(
            io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader reader) {
        this.tencentReader = reader;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCloudMetadataService(InfrastructureCloudMetadataService cloudMetadataService) {
        this.cloudMetadataService = cloudMetadataService;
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
                return degradedSelfHostedTopicPanels(source, target);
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
        appendNacosTopicHealthSummary(entries, data);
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
        return degradedSelfHostedGroupPanels(source, target);
    }

    /** 自建 Broker 未接入管理通道时的优雅降级面板（取代裸 UnsupportedOperationException 500）。 */
    private InfrastructureResourcePanelVO degradedSelfHostedTopicPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "Topic", target.getResourceName(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "来源", providerText(source.getProviderType()), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "实时面", "自建 RocketMQ Broker 未配置直连管理通道（NameServer 坐标缺失）",
                "请在配置中心接入带 namesrvaddr 的连接以启用队列与消费位点面板",
                InfrastructureResourcePanelVO.EntryState.WARN));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费健康状态", "不可用（自建 Broker 未配置管理通道）", null,
                InfrastructureResourcePanelVO.EntryState.WARN));
        return new InfrastructureResourcePanelVO(
                "ROCKETMQ_TOPIC", System.currentTimeMillis(), TTL_SECONDS,
                Collections.singletonList(new InfrastructureResourcePanelVO.Section(
                        "topic", "Topic 元信息",
                        InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                        entries, null, null, null,
                        "自建来源未绑定 NameServer 连接，实时路由与消费堆积不可采集")));
    }

    private InfrastructureResourcePanelVO degradedSelfHostedGroupPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费组", target.getResourceName(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "来源", providerText(source.getProviderType()), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "实时面", "自建 RocketMQ Broker 未配置直连管理通道（NameServer 坐标缺失）",
                "请在配置中心接入带 namesrvaddr 的连接以启用消费组位点面板",
                InfrastructureResourcePanelVO.EntryState.WARN));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费健康状态", "不可用（自建 Broker 未配置管理通道）", null,
                InfrastructureResourcePanelVO.EntryState.WARN));
        return new InfrastructureResourcePanelVO(
                "ROCKETMQ_CONSUMER_GROUP", System.currentTimeMillis(), TTL_SECONDS,
                Collections.singletonList(new InfrastructureResourcePanelVO.Section(
                        "group", "消费组概览",
                        InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                        entries, null, null, null,
                        "自建来源未绑定 NameServer 连接，消费组位点与在线实例不可采集")));
    }

    private static void appendNacosTopicHealthSummary(
            List<InfrastructureResourcePanelVO.Entry> entries,
            RocketMqTopicPanelProbe.TopicPanelData data) {
        int totalQueues = 0;
        if (data.getRouteRows() != null) {
            for (Map<String, String> route : data.getRouteRows()) {
                totalQueues += (int) parseLongOr(route.get("readQueues"), 0L);
            }
        }
        if (totalQueues <= 0 && data.getConfig() != null) {
            totalQueues = (int) parseLongOr(data.getConfig().get("readQueueNums"), 0L);
        }
        if (totalQueues > 0) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "分区/队列总数", String.valueOf(totalQueues), "Σ 各 Broker 读队列数",
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        List<Map<String, String>> groupRows = data.getGroupRows();
        int groupCount = groupRows == null ? 0 : groupRows.size();
        long totalLag = 0L;
        int onlineCount = 0;
        if (groupRows != null) {
            for (Map<String, String> row : groupRows) {
                long lag = parseLongOr(row.get("lag"), 0L);
                totalLag += Math.max(0L, lag);
                String tpsRaw = row.get("consumeTps");
                boolean activeTps = false;
                if (tpsRaw != null && !tpsRaw.trim().isEmpty()) {
                    try {
                        activeTps = Double.parseDouble(tpsRaw.trim()) > 0.0;
                    } catch (NumberFormatException ignored) {
                        activeTps = false;
                    }
                }
                if (activeTps || lag == 0L || parseLongOr(row.get("lastTimestamp"), 0L) > 0L) {
                    onlineCount++;
                }
            }
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "关联消费组数", String.valueOf(groupCount)
                        + (data.isGroupsTruncated() ? "+" : ""), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "在线消费组数", String.valueOf(onlineCount), null,
                onlineCount > 0 ? InfrastructureResourcePanelVO.EntryState.OK
                        : (groupCount > 0 ? InfrastructureResourcePanelVO.EntryState.WARN
                                : InfrastructureResourcePanelVO.EntryState.NEUTRAL)));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费总堆积", PanelTextFormats.formatCount(String.valueOf(totalLag)), null,
                totalLag > 0L ? InfrastructureResourcePanelVO.EntryState.WARN
                        : InfrastructureResourcePanelVO.EntryState.OK));
        String healthText;
        InfrastructureResourcePanelVO.EntryState healthState;
        if (data.isGroupsFailed()) {
            healthText = "未知（消费组面不可达）";
            healthState = InfrastructureResourcePanelVO.EntryState.WARN;
        } else if (groupCount == 0) {
            healthText = "无关联消费组";
            healthState = InfrastructureResourcePanelVO.EntryState.NEUTRAL;
        } else if (totalLag > 0L) {
            healthText = "存在堆积（" + groupCount + " 组，总堆积 "
                    + PanelTextFormats.formatCount(String.valueOf(totalLag)) + "）";
            healthState = InfrastructureResourcePanelVO.EntryState.WARN;
        } else {
            healthText = "正常（" + onlineCount + " / " + groupCount + " 组正常，无堆积）";
            healthState = InfrastructureResourcePanelVO.EntryState.OK;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费健康状态", healthText, null, healthState));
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
        if (cloudMetadataService == null) {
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
        String product = resolveAliyunRocketMqProduct(source);
        long deadline = Math.min(
                System.currentTimeMillis() + CLOUD_ENRICH_DEADLINE_MS,
                InfrastructureCancelContext.deadlineMillis());
        Future<Map<String, Object>> lagFuture = submitCloudQuery(
                "aliyun", product, "consumer-lag", source, null, target.getResourceName());
        Future<Map<String, Object>> connFuture = submitCloudQuery(
                "aliyun", product, "consumer-connections", source, null, target.getResourceName());
        Future<Map<String, Object>> detailFuture = "ROCKETMQ5".equals(product)
                ? submitCloudQuery("aliyun", product, "consumer-detail", source, null, target.getResourceName())
                : null;
        Future<Map<String, Object>> subFuture = "ROCKETMQ5".equals(product)
                ? submitCloudQuery("aliyun", product, "consumer-subscriptions", source, null, target.getResourceName())
                : null;

        Map<String, Object> lagResp = awaitCloudQuery(lagFuture, deadline);
        Map<String, Object> connResp = awaitCloudQuery(connFuture, deadline);
        Map<String, Object> detailResp = awaitCloudQuery(detailFuture, deadline);
        Map<String, Object> subResp = awaitCloudQuery(subFuture, deadline);

        List<Map<String, String>> topicLagRows = extractCloudGroupTopicLagRows(lagResp, subResp);
        List<Map<String, String>> connectionRows = extractCloudConnectionRows(connResp);

        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费组", target.getResourceName(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entry(entries, "实例 ID", source.getInstanceId());
        entry(entries, "产品形态", "ONS".equals(product) ? "阿里云 ONS (RocketMQ 4.x)" : "阿里云 RocketMQ 5.x");
        appendAliyunGroupOverviewEntries(entries, lagResp, detailResp, connectionRows.size());

        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "group", "消费组实时概览（阿里云 OpenAPI）",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        sections.add(cloudTopicLagSection(topicLagRows,
                topicLagRows.isEmpty() ? "该消费组暂无实时订阅/堆积数据（或云 OpenAPI 未返回明细）" : null));
        sections.add(cloudConnectionsSection(connectionRows,
                connectionRows.isEmpty() ? "当前无在线消费客户端（组离线或未建立连接）" : null));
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
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        Optional<CloudNamedResource> found;
        try {
            found = tencentReader.findRocketMqTopic(
                    credEnv, source.getRegionId(),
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
        List<Map<String, String>> subscriptionRows;
        try {
            subscriptionRows = tencentReader.listRocketMqTopicSubscriptions(
                    credEnv, source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        } catch (RuntimeException exception) {
            subscriptionRows = Collections.emptyList();
        }
        if (subscriptionRows == null) {
            subscriptionRows = Collections.emptyList();
        }
        appendTencentTopicHealthSummary(entries, found.get().getAttributes(), subscriptionRows);
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "topic", "Topic 基础信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        sections.add(subscriptionGroupsSection(subscriptionRows));
        return new InfrastructureResourcePanelVO(
                "ROCKETMQ_TOPIC_TENCENT", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    private static void appendTencentTopicHealthSummary(
            List<InfrastructureResourcePanelVO.Entry> entries,
            Map<String, String> attrs,
            List<Map<String, String>> subscriptionRows) {
        String queueNum = firstAttr(attrs, "QueueNum", "ReadQueueNum", "MessageQueueNum");
        if (queueNum != null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "分区/队列数", queueNum, null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        int groupCount = subscriptionRows.size();
        int onlineCount = 0;
        long totalLag = 0L;
        for (Map<String, String> row : subscriptionRows) {
            if ("true".equalsIgnoreCase(text(row, "IsOnline"))) {
                onlineCount++;
            }
            totalLag += Math.max(0L, parseLongOr(text(row, "ConsumerLag"), 0L));
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "关联消费组数", String.valueOf(groupCount), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "在线消费组数", onlineCount + " / " + groupCount, null,
                onlineCount > 0 ? InfrastructureResourcePanelVO.EntryState.OK
                        : (groupCount > 0 ? InfrastructureResourcePanelVO.EntryState.WARN
                                : InfrastructureResourcePanelVO.EntryState.NEUTRAL)));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费总堆积", PanelTextFormats.formatCount(String.valueOf(totalLag)), null,
                totalLag > 0L ? InfrastructureResourcePanelVO.EntryState.WARN
                        : InfrastructureResourcePanelVO.EntryState.OK));
        String healthText;
        InfrastructureResourcePanelVO.EntryState healthState;
        if (groupCount == 0) {
            healthText = "无关联消费组";
            healthState = InfrastructureResourcePanelVO.EntryState.NEUTRAL;
        } else if (onlineCount == 0) {
            healthText = "告警（全部消费组离线，总堆积 "
                    + PanelTextFormats.formatCount(String.valueOf(totalLag)) + "）";
            healthState = InfrastructureResourcePanelVO.EntryState.WARN;
        } else if (totalLag > 0L) {
            healthText = "存在堆积（" + onlineCount + " / " + groupCount + " 组在线，总堆积 "
                    + PanelTextFormats.formatCount(String.valueOf(totalLag)) + "）";
            healthState = InfrastructureResourcePanelVO.EntryState.WARN;
        } else {
            healthText = "正常（" + onlineCount + " / " + groupCount + " 组在线，无堆积）";
            healthState = InfrastructureResourcePanelVO.EntryState.OK;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "消费健康状态", healthText, null, healthState));
    }

    private static String firstAttr(Map<String, String> attrs, String... keys) {
        if (attrs == null) {
            return null;
        }
        for (String key : keys) {
            String value = attrs.get(key);
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
            for (Map.Entry<String, String> entry : attrs.entrySet()) {
                if (entry.getKey() != null && entry.getKey().endsWith("." + key)
                        && entry.getValue() != null && !entry.getValue().trim().isEmpty()) {
                    return entry.getValue().trim();
                }
            }
        }
        return null;
    }

    /** 控制台「订阅 Group」表：组名 / 在线 / 消费方式 / 订阅规则 / 堆积量。 */
    private InfrastructureResourcePanelVO.Section subscriptionGroupsSection(
            List<Map<String, String>> rows) {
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
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        Optional<CloudNamedResource> found;
        try {
            found = tencentReader.findRocketMqConsumerGroup(
                    credEnv, source.getRegionId(),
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
        List<Map<String, String>> topicRows = Collections.emptyList();
        List<Map<String, String>> connectionRows = Collections.emptyList();
        boolean liveEnriched = false;
        if (cloudMetadataService != null) {
            long deadline = Math.min(
                    System.currentTimeMillis() + CLOUD_ENRICH_DEADLINE_MS,
                    InfrastructureCancelContext.deadlineMillis());
            Future<Map<String, Object>> connFuture = submitCloudQuery(
                    "tencent", "TROCKET", "consumer-connections", source, null, target.getResourceName());
            Future<Map<String, Object>> topicsFuture = submitCloudQuery(
                    "tencent", "TROCKET", "consumer-client-topics", source, null, target.getResourceName());
            Map<String, Object> connResp = awaitCloudQuery(connFuture, deadline);
            Map<String, Object> topicsResp = awaitCloudQuery(topicsFuture, deadline);
            connectionRows = extractCloudConnectionRows(connResp);
            topicRows = extractTrocketClientTopicRows(topicsResp);
            liveEnriched = connResp != null || topicsResp != null;
            if (!connectionRows.isEmpty()) {
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "在线客户端数", String.valueOf(connectionRows.size()), null,
                        InfrastructureResourcePanelVO.EntryState.OK));
            }
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "group", "消费组基础信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null,
                !topicRows.isEmpty() ? null
                        : "订阅 Topic 需存在在线客户端才可从 DescribeConsumerClient 聚合；离线组可在 Topic 面板的「订阅 Group」表里反查"));
        if (liveEnriched) {
            sections.add(cloudTopicLagSection(topicRows,
                    topicRows.isEmpty() ? "当前无在线客户端上报订阅 Topic（组离线或未订阅）" : null));
            sections.add(cloudConnectionsSection(connectionRows,
                    connectionRows.isEmpty() ? "当前无在线消费客户端（组离线）" : null));
        }
        return new InfrastructureResourcePanelVO(
                "ROCKETMQ_CONSUMER_GROUP", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    private InfrastructureResourcePanelVO aliyunPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        Optional<CloudNamedResource> found;
        try {
            found = cloudGateway.findRocketMqTopic(
                    credEnv, source.getRegionId(),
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
        if (cloudMetadataService == null) {
            sections.add(new InfrastructureResourcePanelVO.Section(
                    "groups", "关联消费组（堆积/位点）",
                    InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                    null, null,
                    Collections.singletonList("消费组"),
                    Collections.<List<String>>emptyList(),
                    "云端来源暂未接入堆积/位点通道"));
        } else {
            String product = resolveAliyunRocketMqProduct(source);
            Map<String, Object> subResp = queryCloudSync(
                    "aliyun", product, "topic-subscriptions", source, target.getResourceName(), null);
            List<Map<String, String>> subRows = extractAliyunTopicSubscriptionRows(subResp);
            List<List<String>> rendered = new ArrayList<>();
            int onlineCount = 0;
            for (Map<String, String> row : subRows) {
                String statusText = row.getOrDefault("status", "—");
                if ("在线".equals(statusText)) {
                    onlineCount++;
                }
                rendered.add(Arrays.asList(
                        row.getOrDefault("group", "—"),
                        statusText,
                        row.getOrDefault("messageModel", "—"),
                        row.getOrDefault("subString", "—"),
                        row.getOrDefault("expressionType", "—")));
            }
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "关联消费组数", String.valueOf(subRows.size()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            if (!subRows.isEmpty()) {
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "在线消费组数", onlineCount + " / " + subRows.size(), null,
                        onlineCount > 0 ? InfrastructureResourcePanelVO.EntryState.OK
                                : InfrastructureResourcePanelVO.EntryState.WARN));
            }
            String note = subResp == null
                    ? "云 OpenAPI 暂不可用或未配置凭据，未能拉取实时订阅消费组"
                    : (rendered.isEmpty() ? "该 Topic 暂无订阅消费组" : null);
            sections.add(new InfrastructureResourcePanelVO.Section(
                    "groups", "订阅消费组（" + rendered.size() + "）",
                    InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                    null, null,
                    Arrays.asList("消费组", "在线状态", "消费模式", "订阅规则", "过滤类型"),
                    rendered, note));
        }
        return new InfrastructureResourcePanelVO(
                "ROCKETMQ_TOPIC_CLOUD", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    private static String resolveAliyunRocketMqProduct(InfrastructureSource source) {
        String id = source == null || source.getInstanceId() == null ? "" : source.getInstanceId().trim();
        if (id.toUpperCase(Locale.ROOT).startsWith("MQ_INST_")) {
            return "ONS";
        }
        return "ROCKETMQ5";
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

    private static List<Map<String, String>> extractAliyunTopicSubscriptionRows(Map<String, Object> queryResp) {
        List<Map<String, String>> rows = new ArrayList<>();
        Map<?, ?> payload = unwrapCloudResult(queryResp);
        if (payload == null) {
            return rows;
        }
        // RocketMQ5 ListTopicSubscriptions: {data: [{consumerGroupId, subscriptionStatus, messageModel, filterExpression, filterExpressionType}]}
        Object data = payload.get("data");
        if (data instanceof List) {
            for (Object item : (List<?>) data) {
                if (!(item instanceof Map)) {
                    continue;
                }
                Map<?, ?> m = (Map<?, ?>) item;
                String group = objStr(m.get("consumerGroupId"));
                if (group.isEmpty()) {
                    continue;
                }
                Map<String, String> row = new LinkedHashMap<>();
                row.put("group", group);
                String status = objStr(m.get("subscriptionStatus"));
                row.put("status", "ONLINE".equalsIgnoreCase(status) ? "在线"
                        : ("OFFLINE".equalsIgnoreCase(status) ? "离线" : (status.isEmpty() ? "—" : status)));
                row.put("messageModel", objStrOrDash(m.get("messageModel")));
                row.put("subString", objStrOrDash(m.get("filterExpression")));
                row.put("expressionType", objStrOrDash(m.get("filterExpressionType")));
                rows.add(row);
            }
            return rows;
        }
        // ONS OnsTopicSubDetail: {data|Data: {subscriptionDataList|SubscriptionDataList: {subscriptionDataList|SubscriptionDataList: [...]}}}
        Object subOuter = firstMapVal(payload, "subscriptionDataList", "SubscriptionDataList");
        if (subOuter == null && payload.get("data") instanceof Map) {
            subOuter = firstMapVal((Map<?, ?>) payload.get("data"), "subscriptionDataList", "SubscriptionDataList");
        }
        if (subOuter == null && payload.get("Data") instanceof Map) {
            subOuter = firstMapVal((Map<?, ?>) payload.get("Data"), "SubscriptionDataList", "subscriptionDataList");
        }
        Object list = subOuter instanceof Map
                ? firstMapVal((Map<?, ?>) subOuter, "subscriptionDataList", "SubscriptionDataList")
                : subOuter;
        if (list instanceof List) {
            for (Object item : (List<?>) list) {
                if (!(item instanceof Map)) {
                    continue;
                }
                Map<?, ?> m = (Map<?, ?>) item;
                String group = objStr(firstMapVal(m, "groupId", "GroupId"));
                if (group.isEmpty()) {
                    continue;
                }
                Map<String, String> row = new LinkedHashMap<>();
                row.put("group", group);
                String online = objStr(firstMapVal(m, "online", "Online"));
                row.put("status", "true".equalsIgnoreCase(online) ? "在线"
                        : ("false".equalsIgnoreCase(online) ? "离线" : "—"));
                row.put("messageModel", objStrOrDash(firstMapVal(m, "messageModel", "MessageModel")));
                row.put("subString", objStrOrDash(firstMapVal(m, "subString", "SubString")));
                row.put("expressionType", "TAG");
                rows.add(row);
            }
        }
        return rows;
    }

    private static void appendAliyunGroupOverviewEntries(
            List<InfrastructureResourcePanelVO.Entry> entries,
            Map<String, Object> lagResp, Map<String, Object> detailResp, int onlineClientCount) {
        Map<?, ?> detail = unwrapCloudDataMap(detailResp);
        if (detail != null) {
            entry(entries, "状态", objStr(firstMapVal(detail, "status", "Status")));
            entry(entries, "投递模式", objStr(firstMapVal(detail, "deliveryOrderType", "DeliveryOrderType")));
            entry(entries, "备注", objStr(firstMapVal(detail, "remark", "Remark")));
        }
        Map<?, ?> lag = unwrapCloudDataMap(lagResp);
        if (lag != null) {
            Object totalLagObj = lag.get("totalLag");
            if (totalLagObj instanceof Map) {
                Map<?, ?> tl = (Map<?, ?>) totalLagObj;
                String ready = objStr(tl.get("readyCount"));
                if (!ready.isEmpty()) {
                    long readyNum = parseLongOr(ready, 0L);
                    entries.add(new InfrastructureResourcePanelVO.Entry(
                            "消息堆积量", formatCount(ready), null,
                            readyNum > 0L ? InfrastructureResourcePanelVO.EntryState.WARN
                                    : InfrastructureResourcePanelVO.EntryState.OK));
                }
                entry(entries, "处理中消息数", formatCount(objStr(tl.get("inflightCount"))));
            } else {
                Object online = firstMapVal(lag, "online", "Online");
                if (online != null) {
                    boolean isOnline = "true".equalsIgnoreCase(String.valueOf(online));
                    entries.add(new InfrastructureResourcePanelVO.Entry(
                            "在线状态", isOnline ? "在线" : "离线", null,
                            isOnline ? InfrastructureResourcePanelVO.EntryState.OK
                                    : InfrastructureResourcePanelVO.EntryState.WARN));
                }
                String totalDiff = objStr(firstMapVal(lag, "totalDiff", "TotalDiff"));
                if (!totalDiff.isEmpty()) {
                    long diffNum = parseLongOr(totalDiff, 0L);
                    entries.add(new InfrastructureResourcePanelVO.Entry(
                            "消息堆积量", formatCount(totalDiff), null,
                            diffNum > 0L ? InfrastructureResourcePanelVO.EntryState.WARN
                                    : InfrastructureResourcePanelVO.EntryState.OK));
                }
                String consumeTps = objStr(firstMapVal(lag, "consumeTps", "ConsumeTps"));
                if (!consumeTps.isEmpty()) {
                    entry(entries, "消费 TPS", tps(consumeTps));
                }
            }
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "在线客户端数", String.valueOf(onlineClientCount), null,
                onlineClientCount > 0 ? InfrastructureResourcePanelVO.EntryState.OK
                        : InfrastructureResourcePanelVO.EntryState.WARN));
    }

    private static List<Map<String, String>> extractCloudGroupTopicLagRows(
            Map<String, Object> lagResp, Map<String, Object> subResp) {
        Map<String, Map<String, String>> byTopic = new LinkedHashMap<>();
        Map<?, ?> lag = unwrapCloudDataMap(lagResp);
        if (lag != null) {
            Object topicLagMap = lag.get("topicLagMap");
            if (topicLagMap instanceof Map) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) topicLagMap).entrySet()) {
                    if (!(e.getValue() instanceof Map)) {
                        continue;
                    }
                    String tName = objStr(e.getKey());
                    if (tName.isEmpty()) {
                        continue;
                    }
                    Map<?, ?> val = (Map<?, ?>) e.getValue();
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("topic", tName);
                    row.put("lag", formatCount(objStr(val.get("readyCount"))));
                    row.put("subString", "—");
                    row.put("lastTime", lastTime(objStr(val.get("lastConsumeTimestamp")), objStr(val.get("readyCount"))));
                    byTopic.put(tName, row);
                }
            }
            Object detailOuter = firstMapVal(lag, "detailInTopicList", "DetailInTopicList");
            Object detailList = detailOuter instanceof Map
                    ? firstMapVal((Map<?, ?>) detailOuter, "detailInTopicDo", "DetailInTopicDo")
                    : detailOuter;
            if (detailList instanceof List) {
                for (Object item : (List<?>) detailList) {
                    if (!(item instanceof Map)) {
                        continue;
                    }
                    Map<?, ?> m = (Map<?, ?>) item;
                    String tName = objStr(firstMapVal(m, "topic", "Topic"));
                    if (tName.isEmpty()) {
                        continue;
                    }
                    String lagStr = objStr(firstMapVal(m, "totalDiff", "TotalDiff"));
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("topic", tName);
                    row.put("lag", formatCount(lagStr));
                    row.put("subString", "—");
                    row.put("lastTime", lastTime(objStr(firstMapVal(m, "lastTimestamp", "LastTimestamp")), lagStr));
                    byTopic.put(tName, row);
                }
            }
        }
        Map<?, ?> subPayload = unwrapCloudResult(subResp);
        if (subPayload != null && subPayload.get("data") instanceof List) {
            for (Object item : (List<?>) subPayload.get("data")) {
                if (!(item instanceof Map)) {
                    continue;
                }
                Map<?, ?> m = (Map<?, ?>) item;
                String tName = objStr(m.get("topicName"));
                if (tName.isEmpty()) {
                    continue;
                }
                Map<String, String> row = byTopic.get(tName);
                if (row == null) {
                    row = new LinkedHashMap<>();
                    row.put("topic", tName);
                    row.put("lag", "—");
                    row.put("lastTime", "—");
                    byTopic.put(tName, row);
                }
                String expr = objStr(m.get("filterExpression"));
                if (!expr.isEmpty()) {
                    row.put("subString", expr);
                }
            }
        }
        return new ArrayList<>(byTopic.values());
    }

    private static List<Map<String, String>> extractTrocketClientTopicRows(Map<String, Object> topicsResp) {
        List<Map<String, String>> rows = new ArrayList<>();
        Map<?, ?> payload = unwrapCloudResult(topicsResp);
        if (payload == null || !(payload.get("topics") instanceof List)) {
            return rows;
        }
        for (Object item : (List<?>) payload.get("topics")) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) item;
            String tName = objStr(firstMapVal(m, "TopicName", "Topic"));
            if (tName.isEmpty()) {
                continue;
            }
            String lagStr = objStr(m.get("ConsumerLag"));
            Map<String, String> row = new LinkedHashMap<>();
            row.put("topic", tName);
            row.put("lag", formatCount(lagStr));
            row.put("subString", objStrOrDash(m.get("SubString")));
            row.put("lastTime", lastTime(objStr(m.get("LastUpdateTime")), lagStr));
            rows.add(row);
        }
        return rows;
    }

    private static List<Map<String, String>> extractCloudConnectionRows(Map<String, Object> connResp) {
        List<Map<String, String>> rows = new ArrayList<>();
        Map<?, ?> payload = unwrapCloudResult(connResp);
        if (payload == null) {
            return rows;
        }
        Map<?, ?> body = payload.get("Response") instanceof Map ? (Map<?, ?>) payload.get("Response") : payload;
        Object list = null;
        if (body.get("Data") instanceof List) {
            list = body.get("Data");
        } else if (body.get("connections") instanceof List) {
            list = body.get("connections");
        } else if (body.get("data") instanceof Map) {
            Map<?, ?> d = (Map<?, ?>) body.get("data");
            list = d.get("connections");
            if (!(list instanceof List)) {
                Object cl = firstMapVal(d, "connectionList", "ConnectionList");
                if (cl instanceof Map) {
                    list = firstMapVal((Map<?, ?>) cl, "connectionDo", "ConnectionDo");
                }
            }
        } else if (body.get("Data") instanceof Map) {
            Object cl = firstMapVal((Map<?, ?>) body.get("Data"), "ConnectionList", "connectionList");
            if (cl instanceof Map) {
                list = firstMapVal((Map<?, ?>) cl, "ConnectionDo", "connectionDo");
            }
        }
        if (!(list instanceof List)) {
            return rows;
        }
        for (Object item : (List<?>) list) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) item;
            String addr = objStr(firstMapVal(m, "hostname", "ClientAddr", "clientAddr", "ClientIp", "clientIp"));
            String clientId = objStr(firstMapVal(m, "clientId", "ClientId"));
            if (addr.isEmpty() && clientId.isEmpty()) {
                continue;
            }
            Map<String, String> row = new LinkedHashMap<>();
            row.put("clientAddr", addr.isEmpty() ? "—" : addr);
            row.put("clientId", clientId.isEmpty() ? "—" : clientId);
            row.put("version", objStrOrDash(firstMapVal(m, "version", "Version")));
            row.put("language", objStrOrDash(firstMapVal(m, "language", "Language")));
            rows.add(row);
        }
        return rows;
    }

    private static InfrastructureResourcePanelVO.Section cloudTopicLagSection(
            List<Map<String, String>> rows, String emptyNote) {
        List<List<String>> rendered = new ArrayList<>();
        for (Map<String, String> row : rows) {
            rendered.add(Arrays.asList(
                    row.getOrDefault("topic", "—"),
                    row.getOrDefault("lag", "—"),
                    row.getOrDefault("subString", "—"),
                    row.getOrDefault("lastTime", "—")));
        }
        return new InfrastructureResourcePanelVO.Section(
                "topics", "订阅 Topic 与堆积（" + rendered.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("Topic", "堆积量", "订阅规则", "最近消费/更新时间"),
                rendered, rendered.isEmpty() ? emptyNote : null);
    }

    private static InfrastructureResourcePanelVO.Section cloudConnectionsSection(
            List<Map<String, String>> rows, String emptyNote) {
        List<List<String>> rendered = new ArrayList<>();
        for (Map<String, String> row : rows) {
            rendered.add(Arrays.asList(
                    row.getOrDefault("clientAddr", "—"),
                    row.getOrDefault("clientId", "—"),
                    row.getOrDefault("version", "—"),
                    row.getOrDefault("language", "—")));
        }
        return new InfrastructureResourcePanelVO.Section(
                "connections", "在线消费实例（" + rendered.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("客户端 IP / 地址", "客户端 ID", "版本", "语言"),
                rendered, rendered.isEmpty() ? emptyNote : null);
    }

    private static Map<?, ?> unwrapCloudResult(Map<String, Object> queryResp) {
        if (queryResp == null) {
            return null;
        }
        Object result = queryResp.get("result");
        return result instanceof Map ? (Map<?, ?>) result : null;
    }

    private static Map<?, ?> unwrapCloudDataMap(Map<String, Object> queryResp) {
        Map<?, ?> payload = unwrapCloudResult(queryResp);
        if (payload == null) {
            return null;
        }
        if (payload.get("data") instanceof Map) {
            return (Map<?, ?>) payload.get("data");
        }
        if (payload.get("Data") instanceof Map) {
            return (Map<?, ?>) payload.get("Data");
        }
        return payload;
    }

    private static Object firstMapVal(Map<?, ?> map, String... keys) {
        if (map == null) {
            return null;
        }
        for (String key : keys) {
            Object val = map.get(key);
            if (val != null) {
                return val;
            }
        }
        return null;
    }

    private static String objStr(Object val) {
        return val == null ? "" : String.valueOf(val).trim();
    }

    private static String objStrOrDash(Object val) {
        String s = objStr(val);
        return s.isEmpty() ? "—" : s;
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
