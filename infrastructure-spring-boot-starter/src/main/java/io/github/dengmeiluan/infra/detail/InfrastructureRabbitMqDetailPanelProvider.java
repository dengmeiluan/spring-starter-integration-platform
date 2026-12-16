package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCloudEnvironmentResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RabbitMqCatalogDataPlane;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * RabbitMQ 元信息面板（2026-11-21 波8 R166 B4）：QUEUE（队列参数/消费者数/消息堆积）
 * 与 EXCHANGE（绑定关系）两个资源类型收编进本 provider 按 resourceType 分派
 * （每产品一个 provider 的 SPI 约定，RocketMQ 的 TOPIC+CONSUMER_GROUP 同款）。
 *
 * <ul>
 *   <li>数据面只走 RabbitMQ 管理 HTTP API 的只读 GET（/api/queues/{vhost}/{name}、
 *       /api/exchanges/{vhost}/{name}/bindings/source），凭据从连接 safe/reveal 字段
 *       取——与 {@code InfrastructureRabbitMqResourceScanner} 的 deep-scan 同一判：
 *       host/port 解析管理端口（ssl→15671，否则 15672），username 明文 safe 字段、
 *       password 走 reveal 用后清零；</li>
 *   <li>ALIYUN 来源 fail-closed（SOURCE_DISABLED）——云清单网关没有 RabbitMQ
 *       队列/交换机 API（scanner 侧同判，接入目录的资源本来就只能来自 NACOS 深扫）；</li>
 *   <li>腾讯 TDMQ 兼容 AMQP 但无标准管理 API——host 命中 TDMQ 形态同样 SOURCE_DISABLED，
 *       不装作「探测失败后重试」（scanner 注释：那是挂 3 秒超时的死等，不是 fail-closed）；</li>
 *   <li>详情取不到（队列已删/权限不足）时如实出 WARN 条目，不编造数值——面板 SPI 的
 *       fail-closed 纪律（ResourceDetailPanelProvider 接口注释）。</li>
 * </ul>
 *
 * <p><b>面板 VO 护栏（2026-11-21 波9）</b>：当前面板条目=结构事实（名称/状态/计数/
 * 绑定关系），<b>无凭据字段是契约</b>——host/endpoint/账号/凭据的可见性由 MCP 侧按
 * {@code McpCredentialPolicy} 口径裁剪（对齐 McpToolInvoker 统一搜索投影处的同类注释），
 * 面板不经手那道裁剪；往本 provider 的面板 Entry 加 host/endpoint/账号/凭据类字段前
 * 必须同步评估 MCP 口径裁剪，否则面板就是绕过口径的旁路。
 */
@Component
public class InfrastructureRabbitMqDetailPanelProvider implements ResourceDetailPanelProvider {

    private static final long TTL_SECONDS = 60;
    static final long TENCENT_QUEUE_LIST_CACHE_TTL_MS = 20_000L;
    private static final int MAX_TENCENT_QUEUE_CACHE_ENTRIES = 128;
    /** 绑定子表行数上限：单 exchange 绑定通常个位数到几十，上限只防病态声明。 */
    private static final int MAX_BINDING_ROWS = 100;

    /** 队列 arguments 平铺串的展示上限：args 是运维声明的策略键值，超长截断保面板可读。 */
    private static final int MAX_ARGUMENTS_LENGTH = 200;

    /**
     * arguments 平铺串的凭据/坐标形态检测（2026-11-21 波9）。判例与
     * {@code InfrastructureSafeText}（catalog 包，包私有够不着）的 isCredentialShaped/
     * hasUserInfo 同形状复制并加注来源：arguments 由声明方任意填，理论可含
     * {@code password=…}、{@code user:pass@host}、{@code scheme://…} 等串——队列参数
     * 面板没有这类合法需求（x-message-ttl/x-max-priority 是数字与短串），命中即整值
     * 打码不回显原文。宁可多打：多打只是少看一条参数，漏打是把凭据摆上控制台。
     */
    private static final Pattern ARGUMENTS_CREDENTIAL_SHAPED = Pattern.compile(
            "(?i).*(?:^|[?&;\\s,])(?:password|passwd|pwd|token|secret|credential"
                    + "|access[_-]?key|api[_-]?key|private[_-]?key|authorization"
                    + "|username|user)\\s*[:=].*");
    private static final Pattern ARGUMENTS_USER_INFO = Pattern.compile(
            ".*[^\\s/:]+:[^\\s@]+@[^\\s]+.*");

    private final InfrastructureConnectionResolver resolver;

    /** 2026-11-30：腾讯云 TRABBIT 读链（可选装配）。 */
    private io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader tencentReader;
    /** 云 OpenAPI 元数据服务（可选装配）：为阿里云 AMQP 队列/交换机/实例提供实时属性与指标。 */
    private InfrastructureCloudMetadataService cloudMetadataService;

    private static final class CachedQueueList {
        final List<CloudNamedResource> queues;
        final long expiresAtMillis;

        CachedQueueList(List<CloudNamedResource> queues, long expiresAtMillis) {
            this.queues = queues;
            this.expiresAtMillis = expiresAtMillis;
        }
    }

    private final ConcurrentHashMap<String, CachedQueueList> tencentQueueCache =
            new ConcurrentHashMap<String, CachedQueueList>();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTencentReader(
            io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader reader) {
        this.tencentReader = reader;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCloudMetadataService(InfrastructureCloudMetadataService cloudMetadataService) {
        this.cloudMetadataService = cloudMetadataService;
    }
    private final RabbitMqCatalogDataPlane dataPlane;
    private final InfrastructureModuleProperties properties;

    public InfrastructureRabbitMqDetailPanelProvider(
            InfrastructureConnectionResolver resolver,
            RabbitMqCatalogDataPlane dataPlane,
            InfrastructureModuleProperties properties) {
        if (resolver == null || dataPlane == null || properties == null) {
            throw new IllegalArgumentException("RabbitMQ panel provider dependencies are required");
        }
        this.resolver = resolver;
        this.dataPlane = dataPlane;
        this.properties = properties;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.RABBITMQ);
    }

    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        return Collections.unmodifiableSet(EnumSet.of(
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.QUEUE,
                InfrastructureResourceType.EXCHANGE));
    }

    @Override
    public InfrastructureResourcePanelVO buildPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source == null || target == null) {
            throw new UnsupportedOperationException("RabbitMQ panels require a target");
        }
        if (target.getResourceType() == InfrastructureResourceType.QUEUE) {
            return queuePanels(source, target);
        }
        if (target.getResourceType() == InfrastructureResourceType.EXCHANGE) {
            return exchangePanels(source, target);
        }
        if (target.getResourceType() == InfrastructureResourceType.INSTANCE) {
            return instancePanels(source, target);
        }
        throw new UnsupportedOperationException(
                "RabbitMQ panels support INSTANCE, QUEUE and EXCHANGE only");
    }

    // ───────────────────────── QUEUE ─────────────────────────

    private InfrastructureResourcePanelVO queuePanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
            return tencentQueuePanels(source, target);
        }
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN) {
            if (cloudMetadataService == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            return aliyunQueuePanels(source, target);
        }
        if (source.getProviderType() != InfrastructureProviderType.NACOS) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        String cloudHost = cloudManagedHost(source);
        if (cloudHost != null) {
            return cloudQueuePanels(source, textOrDash(target.getResourceName()), cloudHost);
        }
        return withManagementContext(source, (context, name) -> {
            RabbitMqCatalogDataPlane.QueueDetailSnapshot snapshot = dataPlane.getQueueDetailSnapshot(
                    context.base, context.virtualHost, context.username,
                    context.password, context.timeout, name);
            List<Map<String, String>> queueBindings = dataPlane.listQueueBindings(
                    context.base, context.virtualHost, context.username,
                    context.password, context.timeout, name);
            List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
            sections.add(queueSection(name, snapshot.getDetail()));
            if (!snapshot.getConsumers().isEmpty()) {
                sections.add(queueConsumersSection(snapshot.getConsumers()));
            }
            if (queueBindings != null && !queueBindings.isEmpty()) {
                sections.add(queueBindingsSection(name, queueBindings));
            }
            return new InfrastructureResourcePanelVO(
                    "RABBITMQ_QUEUE", System.currentTimeMillis(), TTL_SECONDS,
                    Collections.unmodifiableList(sections));
        }, target.getResourceName());
    }

    /** 腾讯云 TRABBIT 队列面板：短 TTL 缓存 listRabbitMqQueues 避免同实例重复翻页。 */
    private InfrastructureResourcePanelVO tencentQueuePanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (tencentReader == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "队列", target.getResourceName(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "承载方式", "腾讯云 TDMQ RabbitMQ（云 OpenAPI 只读）", null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        String virtualHost = resolveVirtualHost(source);
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        try {
            for (CloudNamedResource queue
                    : listTencentQueuesCached(credEnv, source.getRegionId(), source.getInstanceId(), virtualHost)) {
                if (queue != null && target.getResourceName() != null
                        && target.getResourceName().equals(queue.getName())) {
                    java.util.List<String> keys =
                            new java.util.ArrayList<>(queue.getAttributes().keySet());
                    java.util.Collections.sort(keys);
                    for (String key : keys) {
                        String value = queue.getAttributes().get(key);
                        if (value != null && !value.isEmpty()) {
                            entries.add(new InfrastructureResourcePanelVO.Entry(
                                    key, value, null,
                                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                        }
                    }
                    break;
                }
            }
        } catch (RuntimeException ignored) {
            // 云读失败时保留身份与承载信息，面板不因此整块失败。
        }
        return new InfrastructureResourcePanelVO(
                "RABBITMQ_QUEUE", System.currentTimeMillis(), TTL_SECONDS,
                Collections.singletonList(new InfrastructureResourcePanelVO.Section(
                        "queue", "队列元信息", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                        entries, null, null, null, null)));
    }

    private List<CloudNamedResource> listTencentQueuesCached(
            String credEnv, String regionId, String instanceId, String virtualHost) {
        String key = (credEnv == null ? "" : credEnv) + "|" + (regionId == null ? "" : regionId)
                + "|" + (instanceId == null ? "" : instanceId) + "|" + (virtualHost == null ? "/" : virtualHost);
        long now = System.currentTimeMillis();
        CachedQueueList cached = tencentQueueCache.get(key);
        if (cached != null && now < cached.expiresAtMillis) {
            return cached.queues;
        }
        List<CloudNamedResource> fetched = tencentReader.listRabbitMqQueues(
                credEnv, regionId, instanceId, virtualHost);
        List<CloudNamedResource> safe = fetched == null ? Collections.<CloudNamedResource>emptyList() : fetched;
        if (tencentQueueCache.size() >= MAX_TENCENT_QUEUE_CACHE_ENTRIES) {
            tencentQueueCache.clear();
        }
        tencentQueueCache.put(key, new CachedQueueList(safe, now + TENCENT_QUEUE_LIST_CACHE_TTL_MS));
        return safe;
    }

    /** 阿里云 AMQP 队列实时面板（经 InfrastructureCloudMetadataService 查 queues 与 queue-metrics）。 */
    private InfrastructureResourcePanelVO aliyunQueuePanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        String virtualHost = resolveVirtualHost(source);
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "队列", target.getResourceName(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "承载方式", "阿里云 AMQP（云 OpenAPI 只读）", null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        addEntry(entries, "实例 ID", source.getInstanceId());
        addEntry(entries, "VirtualHost", virtualHost);
        enrichAliyunAmqpQueueEntries(entries, source, source.getInstanceId(), virtualHost, target.getResourceName());
        return new InfrastructureResourcePanelVO(
                "RABBITMQ_QUEUE", System.currentTimeMillis(), TTL_SECONDS,
                Collections.singletonList(new InfrastructureResourcePanelVO.Section(
                        "queue", "队列元信息（阿里云 AMQP）", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                        entries, null, null, null, null)));
    }

    private void enrichAliyunAmqpQueueEntries(
            List<InfrastructureResourcePanelVO.Entry> entries,
            InfrastructureSource source, String instanceId, String virtualHost, String queueName) {
        if (cloudMetadataService == null || !hasText(instanceId) || !hasText(source.getRegionId())) {
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("region", source.getRegionId());
        args.put("instanceId", instanceId);
        args.put("environment", source.getEnvironment() == null ? "" : source.getEnvironment());
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        if (hasText(credEnv)) {
            args.put("cloudAccountEnv", credEnv);
        }
        args.put("virtualHost", virtualHost);
        args.put("limit", 100);
        try {
            Map<String, Object> resp = cloudMetadataService.query("aliyun", "AMQP", "queues", args);
            Map<?, ?> matched = findAliyunAmqpQueue(resp, queueName);
            if (matched != null) {
                addEntry(entries, "自动删除", booleanText(strObj(firstVal(matched, "autoDeleteState", "AutoDeleteState"))));
                addEntry(entries, "独占队列", booleanText(strObj(firstVal(matched, "exclusiveState", "ExclusiveState"))));
                addEntry(entries, "创建时间", strObj(firstVal(matched, "createTime", "CreateTime")));
                addEntry(entries, "最近消费时间", strObj(firstVal(matched, "lastConsumeTime", "LastConsumeTime")));
            }
        } catch (RuntimeException ignored) {
            // 实时面增强失败不阻断身份面板
        }
        try {
            Map<String, Object> metricsResp = cloudMetadataService.query("aliyun", "AMQP", "queue-metrics", args);
            Object res = metricsResp == null ? null : metricsResp.get("result");
            if (res instanceof Map) {
                Object qMetrics = ((Map<?, ?>) res).get(queueName);
                if (qMetrics instanceof Map) {
                    Map<?, ?> qm = (Map<?, ?>) qMetrics;
                    addEntry(entries, "消息堆积（云监控）", formatCount(strObj(firstVal(qm, "messageAccumulation", "messages", "ready"))));
                    addEntry(entries, "在线消费者（云监控）", strObj(firstVal(qm, "consumers", "consumerCount")));
                }
            }
        } catch (RuntimeException ignored) {
            // 云监控指标可选增强
        }
    }

    private static Map<?, ?> findAliyunAmqpQueue(Map<String, Object> resp, String queueName) {
        if (resp == null || resp.get("code") != null || !(resp.get("result") instanceof Map)) {
            return null;
        }
        Map<?, ?> result = (Map<?, ?>) resp.get("result");
        Object data = firstVal(result, "data", "Data");
        Object queues = data instanceof Map ? firstVal((Map<?, ?>) data, "queues", "Queues") : firstVal(result, "queues", "Queues");
        if (!(queues instanceof List)) {
            return null;
        }
        for (Object item : (List<?>) queues) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) item;
            String name = strObj(firstVal(m, "name", "Name"));
            if (queueName != null && queueName.equals(name)) {
                return m;
            }
        }
        return null;
    }

    private InfrastructureResourcePanelVO.Section queueConsumersSection(List<Map<String, String>> consumers) {
        List<List<String>> rows = new ArrayList<>();
        for (Map<String, String> c : consumers) {
            String host = c.get("peer_host");
            String port = c.get("peer_port");
            String clientAddr = hasText(host) ? (hasText(port) ? host + ":" + port : host) : "—";
            rows.add(Arrays.asList(
                    clientAddr,
                    value(c.get("consumer_tag")),
                    value(c.get("prefetch_count")),
                    booleanText(c.get("ack_required")) == null ? "—" : booleanText(c.get("ack_required")),
                    booleanText(c.get("active")) == null ? "—" : booleanText(c.get("active"))));
        }
        return new InfrastructureResourcePanelVO.Section(
                "consumers", "消费者明细（" + rows.size() + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("客户端地址", "Consumer Tag", "Prefetch", "需要 Ack", "活跃"),
                rows, null);
    }

    private InfrastructureResourcePanelVO.Section queueBindingsSection(
            String queueName, List<Map<String, String>> bindings) {
        List<List<String>> rows = new ArrayList<>();
        int limit = Math.min(bindings.size(), MAX_BINDING_ROWS);
        for (int i = 0; i < limit; i++) {
            Map<String, String> b = bindings.get(i);
            rows.add(Arrays.asList(
                    value(b.get("source")),
                    value(b.get("routing_key")),
                    value(b.get("properties_key"))));
        }
        String note = bindings.size() > MAX_BINDING_ROWS
                ? "共 " + bindings.size() + " 条绑定，仅展示前 " + MAX_BINDING_ROWS + " 条"
                : null;
        return new InfrastructureResourcePanelVO.Section(
                "bindings", "入向绑定关系（来源 Exchange → " + queueName + "）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("来源 Exchange", "Routing Key", "绑定属性键"),
                rows, note);
    }

    private static Object firstVal(Map<?, ?> map, String... keys) {
        if (map == null) {
            return null;
        }
        for (String key : keys) {
            Object v = map.get(key);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private static String strObj(Object value) {
        return value == null ? null : String.valueOf(value).trim();
    }

    private InfrastructureResourcePanelVO.Section queueSection(
            String queueName, Map<String, String> detail) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "队列", queueName, null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        if (detail == null || detail.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "状态", "暂无详列数据（队列可能已删除、管理 API 不可达或凭据无只读权限）",
                    null, InfrastructureResourcePanelVO.EntryState.WARN));
        } else {
            addEntry(entries, "类型", queueTypeText(detail.get("type")));
            addEntry(entries, "运行状态", queueStateText(detail.get("state")));
            addEntry(entries, "消费者数", detail.get("consumers"));
            // 堆积三口径：messages=ready+unacknowledged（官方控制台同款）
            addEntry(entries, "消息堆积", formatCount(detail.get("messages")));
            addEntry(entries, "待投递（ready）", formatCount(detail.get("messages_ready")));
            addEntry(entries, "未确认（unacked）",
                    formatCount(detail.get("messages_unacknowledged")));
            addEntry(entries, "持久化", booleanText(detail.get("durable")));
            addEntry(entries, "自动删除", booleanText(detail.get("auto_delete")));
            addEntry(entries, "独占队列", booleanText(detail.get("exclusive")));
            addEntry(entries, "参数（arguments）", sanitizeArguments(detail.get("arguments")));
        }
        return new InfrastructureResourcePanelVO.Section(
                "queue", "队列元信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null);
    }

    /**
     * 云托管队列的如实面板（阿里云 AMQP / 腾讯 TDMQ）：这些产品**无 15672 管理面**，
     * 但队列已通过云 OpenAPI 枚举入库（2.0.298/2.0.300）。点开不该是 SOURCE_DISABLED，
     * 而是说明「这是云托管队列 + 承载实例 + 实时指标走 cloud-api」，让用户知道下一步。
     */
    private InfrastructureResourcePanelVO cloudQueuePanels(
            InfrastructureSource source, String queueName, String host) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "队列", queueName, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "承载方式", "云托管 RabbitMQ（无标准 15672 管理面）", null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        String carrierInstance = carrierInstanceFromHost(host);
        if (carrierInstance != null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "承载实例", carrierInstance, "云实例 id（队列实际所在实例）",
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "接入主机", maskHost(host), null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        if (cloudMetadataService != null && host != null && host.toLowerCase(Locale.ROOT).contains(".mq-amqp.")
                && carrierInstance != null) {
            enrichAliyunAmqpQueueEntries(entries, source, carrierInstance, resolveVirtualHost(source), queueName);
        } else {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "实时指标", "经云 OpenAPI（cloud-api）读取，不在本面板", null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        InfrastructureResourcePanelVO.Section section = new InfrastructureResourcePanelVO.Section(
                "queue", "队列元信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null,
                "该队列由云 OpenAPI 枚举入库；消费位点/吞吐等实时指标请走资源「实时」卡或 MCP "
                        + "infra_resources(action=detail-panels)（云托管产品不由 15672 管理面提供）。");
        return new InfrastructureResourcePanelVO(
                "RABBITMQ_QUEUE", System.currentTimeMillis(), TTL_SECONDS,
                Collections.singletonList(section));
    }

    /**
     * 从云托管主机取承载实例 id。
     * 阿里云 {@code amqp-cn-zvp2ct6pk004.mq-amqp.…} → 首段即实例 id；
     * 腾讯 TDMQ {@code amqp-zpqokqwp-sh-j23x50ee-…} → 实例 id 只到第二段
     * （{@code amqp-<8字符>}，与扫描器 tdmqInstanceId 同判），不能把整段后缀当实例 id。
     */
    static String carrierInstanceFromHost(String host) {
        if (host == null) {
            return null;
        }
        String value = host.trim();
        int dot = value.indexOf('.');
        String head = dot > 0 ? value.substring(0, dot) : value;
        if (head.isEmpty()) {
            return null;
        }
        if (value.toLowerCase(Locale.ROOT).contains(".amqp.tencenttdmq.com")) {
            String[] parts = head.split("-");
            if (parts.length >= 2 && "amqp".equalsIgnoreCase(parts[0])) {
                return parts[0] + "-" + parts[1];
            }
        }
        return head;
    }

    /** 取连接主机；若为云托管（阿里云 AMQP / 腾讯 TDMQ）返回该 host，否则 null。 */
    private String cloudManagedHost(InfrastructureSource source) {
        if (source.getConnectionLocator() == null) {
            return null;
        }
        try {
            return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
                if (connection == null) {
                    return null;
                }
                String host = connection.getSafeFields().get("host");
                return isCloudManagedHost(host) ? host : null;
            });
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** 云托管判定：阿里云 AMQP（{@code .mq-amqp.…aliyuncs.com}）与腾讯 TDMQ（{@code .amqp.tencenttdmq.com}）。 */
    static boolean isCloudManagedHost(String host) {
        if (host == null) {
            return false;
        }
        String value = host.trim().toLowerCase(Locale.ROOT);
        return value.contains(".mq-amqp.")
                || value.contains(".amqp.tencenttdmq.com");
    }

    private static String textOrDash(String value) {
        return value == null || value.trim().isEmpty() ? "-" : value;
    }

    // ───────────────────────── EXCHANGE ─────────────────────────

    private InfrastructureResourcePanelVO exchangePanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
            List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "交换机", target.getResourceName(), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "实时面", "腾讯 TDMQ 暂无交换机读接口（队列由云清单枚举）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
            return new InfrastructureResourcePanelVO(
                    "RABBITMQ_EXCHANGE", System.currentTimeMillis(), TTL_SECONDS,
                    Collections.singletonList(new InfrastructureResourcePanelVO.Section(
                            "exchange", "交换机元信息", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                            entries, null, null, null, null)));
        }
        // 2026-11-29：云托管交换机（阿里云 ListExchanges 已入库）无 15672 管理面，
        // 点开不该是 SOURCE_DISABLED——给如实面板（交换机名/承载实例/接入主机/绑定关系出口）。
        String cloudHost = cloudManagedHost(source);
        if (cloudHost != null) {
            return cloudExchangePanels(target.getResourceName(), cloudHost);
        }
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN) {
            if (cloudMetadataService == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            return aliyunInstancePanels(source, target);
        }
        if (source.getProviderType() != InfrastructureProviderType.NACOS) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return withManagementContext(source, (context, name) -> {
            List<Map<String, String>> bindings = dataPlane.listExchangeBindings(
                    context.base, context.virtualHost, context.username,
                    context.password, context.timeout, name);
            List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
            sections.add(bindingSection(name, bindings));
            return new InfrastructureResourcePanelVO(
                    "RABBITMQ_EXCHANGE", System.currentTimeMillis(), TTL_SECONDS,
                    Collections.unmodifiableList(sections));
        }, target.getResourceName());
    }

    /** 云托管交换机的如实面板：无 15672，绑定关系请走 cloud-api / MCP。 */
    private InfrastructureResourcePanelVO cloudExchangePanels(String exchangeName, String host) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "交换机", exchangeName, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "承载方式", "云托管 RabbitMQ（无标准 15672 管理面）", null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        String carrierInstance = carrierInstanceFromHost(host);
        if (carrierInstance != null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "承载实例", carrierInstance, "云实例 id（交换机实际所在实例）",
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "接入主机", maskHost(host), null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "绑定关系", "经云 OpenAPI（cloud-api）读取，不在本面板", null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        InfrastructureResourcePanelVO.Section section = new InfrastructureResourcePanelVO.Section(
                "exchange", "交换机元信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null,
                "该交换机由阿里云 ListExchanges 枚举入库；路由/绑定明细请走资源「实时」卡或 MCP "
                        + "infra_resources(action=detail-panels)。");
        return new InfrastructureResourcePanelVO(
                "RABBITMQ_EXCHANGE", System.currentTimeMillis(), TTL_SECONDS,
                Collections.singletonList(section));
    }

    /** 绑定关系子表：source=本 exchange（「消息从这里流向哪些目的地」）。 */
    private InfrastructureResourcePanelVO.Section bindingSection(
            String exchangeName, List<Map<String, String>> bindings) {
        List<String> columns = Arrays.asList("目标", "目标类型", "Routing Key", "绑定属性键");
        List<List<String>> rows = new ArrayList<>();
        List<Map<String, String>> safeBindings =
                bindings == null ? Collections.<Map<String, String>>emptyList() : bindings;
        int limit = Math.min(safeBindings.size(), MAX_BINDING_ROWS);
        for (int index = 0; index < limit; index++) {
            Map<String, String> binding = safeBindings.get(index);
            rows.add(Arrays.asList(
                    value(binding.get("destination")),
                    destinationTypeText(binding.get("destination_type")),
                    value(binding.get("routing_key")),
                    value(binding.get("properties_key"))));
        }
        String note;
        if (safeBindings.isEmpty()) {
            note = "该 exchange 暂无出向绑定（或绑定查询不可用）";
        } else if (safeBindings.size() > MAX_BINDING_ROWS) {
            note = "共 " + safeBindings.size() + " 条绑定，仅展示前 " + MAX_BINDING_ROWS + " 条";
        } else {
            note = null;
        }
        return new InfrastructureResourcePanelVO.Section(
                "bindings", "绑定关系（" + exchangeName + " → 目的地）",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, columns, rows, note);
    }

    // ───────────────────────── INSTANCE ─────────────────────────

    /**
     * 2026-11-21 波10 R183：RabbitMQ INSTANCE 面板——集群概览 KV（read-only
     * {@code GET /api/overview}，集群级端点无 vhost 段）。NACOS-only/TDMQ 判例与
     * QUEUE/EXCHANGE 同款：非 NACOS 来源或 TDMQ 形态 host 一律 SOURCE_DISABLED
     * （管理 API 不可达不装作探测失败）。overview 取不到（管理 API 关闭/权限不足）
     * 出 WARN 条目如实标注，不编造数值。
     */
    private InfrastructureResourcePanelVO instancePanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
            List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "实例", target.getResourceName(), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            for (Map.Entry<String, String> attribute : source.getSafeAttributes().entrySet()) {
                if (attribute.getValue() != null && !attribute.getValue().isEmpty()) {
                    entries.add(new InfrastructureResourcePanelVO.Entry(
                            attribute.getKey(), attribute.getValue(), null,
                            InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                }
            }
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "承载方式", "腾讯云 TDMQ RabbitMQ（云 OpenAPI 只读）", null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            return new InfrastructureResourcePanelVO(
                    "RABBITMQ_INSTANCE", System.currentTimeMillis(), TTL_SECONDS,
                    Collections.singletonList(new InfrastructureResourcePanelVO.Section(
                            "overview", "实例概览",
                            InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                            entries, null, null, null, null)));
        }
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN) {
            if (cloudMetadataService == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            return aliyunInstancePanels(source, target);
        }
        if (source.getProviderType() != InfrastructureProviderType.NACOS) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return withManagementContext(source, (context, name) -> {
            Map<String, String> overview = dataPlane.getOverview(
                    context.base, context.username, context.password, context.timeout);
            List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "实例", name, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            if (overview == null || overview.isEmpty()) {
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "实时面", "暂无集群概览（管理 API 不可达、未开放或凭据无只读权限）",
                        null, InfrastructureResourcePanelVO.EntryState.WARN));
            } else {
                addEntry(entries, "集群名", overview.get("cluster_name"));
                addEntry(entries, "RabbitMQ 版本", overview.get("product_version"));
                addEntry(entries, "队列总数", overview.get("queue_total"));
                addEntry(entries, "消息堆积", formatCount(overview.get("messages")));
                addEntry(entries, "待投递（ready）",
                        formatCount(overview.get("messages_ready")));
                addEntry(entries, "未确认（unacked）",
                        formatCount(overview.get("messages_unacknowledged")));
                addEntry(entries, "发布速率（/s）", overview.get("publish_rate"));
                addEntry(entries, "投递速率（/s）", overview.get("deliver_get_rate"));
            }
            List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
            sections.add(new InfrastructureResourcePanelVO.Section(
                    "overview", "集群概览",
                    InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                    entries, null, null, null, null));
            return new InfrastructureResourcePanelVO(
                    "RABBITMQ_INSTANCE", System.currentTimeMillis(), TTL_SECONDS,
                    Collections.unmodifiableList(sections));
        }, target.getResourceName());
    }

    private InfrastructureResourcePanelVO aliyunInstancePanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "实例", target.getResourceName(), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        for (Map.Entry<String, String> attribute : source.getSafeAttributes().entrySet()) {
            if (attribute.getValue() != null && !attribute.getValue().isEmpty()) {
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        attribute.getKey(), attribute.getValue(), null,
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            }
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "承载方式", "阿里云 AMQP（云 OpenAPI 只读）", null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        List<List<String>> vhostRows = new ArrayList<>();
        if (hasText(source.getRegionId()) && hasText(source.getInstanceId())) {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("region", source.getRegionId());
            args.put("instanceId", source.getInstanceId());
            args.put("environment", source.getEnvironment() == null ? "" : source.getEnvironment());
            String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
            if (hasText(credEnv)) {
                args.put("cloudAccountEnv", credEnv);
            }
            args.put("limit", 100);
            try {
                Map<String, Object> resp = cloudMetadataService.query("aliyun", "AMQP", "virtual-hosts", args);
                if (resp != null && resp.get("code") == null && resp.get("result") instanceof Map) {
                    Map<?, ?> res = (Map<?, ?>) resp.get("result");
                    Object data = firstVal(res, "data", "Data");
                    Object vhosts = data instanceof Map ? firstVal((Map<?, ?>) data, "virtualHosts", "VirtualHosts") : null;
                    if (vhosts instanceof List) {
                        for (Object item : (List<?>) vhosts) {
                            if (item instanceof Map) {
                                String vhName = strObj(firstVal((Map<?, ?>) item, "name", "Name"));
                                if (hasText(vhName)) {
                                    vhostRows.add(Collections.singletonList(vhName));
                                }
                            }
                        }
                    }
                }
            } catch (RuntimeException ignored) {
                // vhost 列表获取失败不阻断实例概览
            }
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "overview", "实例概览（阿里云 AMQP）",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        if (!vhostRows.isEmpty()) {
            sections.add(new InfrastructureResourcePanelVO.Section(
                    "vhosts", "Virtual Hosts（" + vhostRows.size() + "）",
                    InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                    null, null, Collections.singletonList("VirtualHost"), vhostRows, null));
        }
        return new InfrastructureResourcePanelVO(
                "RABBITMQ_INSTANCE", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    // ───────────────────────── 连接上下文（scanner 同判） ─────────────────────────

    /** 管理 API 上下文：base/virtualHost/username/password/timeout（password 用后清零）。 */
    private static final class ManagementContext {
        final String base;
        final String virtualHost;
        final String username;
        final char[] password;
        final int timeout;

        ManagementContext(String base, String virtualHost, String username,
                char[] password, int timeout) {
            this.base = base;
            this.virtualHost = virtualHost;
            this.username = username;
            this.password = password;
            this.timeout = timeout;
        }
    }

    private interface PanelBody {
        InfrastructureResourcePanelVO build(ManagementContext context, String resourceName);
    }

    private InfrastructureResourcePanelVO withManagementContext(
            InfrastructureSource source, PanelBody body, String resourceName) {
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
            if (connection == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            // 与 InfrastructureRabbitMqResourceScanner.nacosDeepScan 同判：
            // host/port 缺失即源不可用；管理端口 ssl→15671 否则 15672。
            Map<String, String> fields = connection.getSafeFields();
            String host = fields.get("host");
            String port = fields.get("port");
            if (!hasText(host) || !digitsOnly(port)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            boolean ssl = "true".equalsIgnoreCase(fields.get("ssl"));
            String managementBase = managementBaseUri(host, port, ssl);
            if (managementBase == null || isTencentTdmq(host)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            String revealed = connection.supportsReveal("password")
                    ? connection.reveal("password") : null;
            char[] password = hasText(revealed) ? revealed.toCharArray() : new char[0];
            String virtualHost = resolveVirtualHost(fields, source.getSafeAttributes());
            try {
                ManagementContext context = new ManagementContext(
                        managementBase, virtualHost, fields.get("username"),
                        password,
                        properties.getVerification().getOperationTimeoutSeconds());
                return body.build(context, resourceName);
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    /** 与 InfrastructureRabbitMqResourceScanner.managementBaseUri 同判（amqp 端口→管理端口推导）。 */
    private static String managementBaseUri(String host, String port, boolean ssl) {
        int amqpPort;
        try {
            amqpPort = Integer.parseInt(port);
        } catch (NumberFormatException exception) {
            return null;
        }
        if (amqpPort < 1 || amqpPort > 65_535) {
            return null;
        }
        int managementPort = ssl ? 15671 : 15672;
        return (ssl ? "https" : "http") + "://" + host + ":" + managementPort;
    }

    /** 与 InfrastructureRabbitMqResourceScanner.isTencentTdmq 同判（无标准管理 API 的兼容形态）。 */
    private static boolean isTencentTdmq(String host) {
        if (host == null || host.trim().isEmpty()) {
            return false;
        }
        String value = host.trim().toLowerCase(Locale.ROOT);
        return value.contains(".amqp.tencenttdmq.com")
                || value.startsWith("amqp-")
                || value.startsWith("amqps-");
    }

    /**
     * 从连接安全字段与来源安全属性解析 vhost（兼容 {@code vhost} 与 {@code virtualHost}），
     * 仅在完全缺失或为空白时回退默认 {@code "/"}。
     */
    static String resolveVirtualHost(
            Map<String, String> connectionFields, Map<String, ?> sourceAttributes) {
        if (connectionFields != null) {
            String vhost = connectionFields.get("vhost");
            if (hasText(vhost)) {
                return vhost.trim();
            }
            String virtualHost = connectionFields.get("virtualHost");
            if (hasText(virtualHost)) {
                return virtualHost.trim();
            }
        }
        if (sourceAttributes != null) {
            Object vhost = sourceAttributes.get("vhost");
            if (vhost != null && hasText(String.valueOf(vhost))) {
                return String.valueOf(vhost).trim();
            }
            Object virtualHost = sourceAttributes.get("virtualHost");
            if (virtualHost != null && hasText(String.valueOf(virtualHost))) {
                return String.valueOf(virtualHost).trim();
            }
        }
        return "/";
    }

    private String resolveVirtualHost(InfrastructureSource source) {
        if (source == null) {
            return "/";
        }
        Map<String, String> fields = null;
        if (source.getConnectionLocator() != null) {
            try {
                fields = resolver.withResolvedConnection(source.getConnectionLocator(),
                        connection -> connection == null ? null : connection.getSafeFields());
            } catch (RuntimeException ignored) {
                fields = null;
            }
        }
        return resolveVirtualHost(fields, source.getSafeAttributes());
    }

    /**
     * 对面板中展示的接入主机做脱敏，绝不暴露原始生产 IP 或完整内网域名：
     * - IPv4 ({@code a.b.c.d}) -> {@code a.*.*.d}
     * - IPv6 -> 首段 + {@code :*** }
     * - 多段 FQDN（>= 3 段）-> 保留首段与末两段，中间全部折叠为 {@code ***}
     * - 两段域名 -> 首段截断打码 + 末段
     * - 单段主机名 -> 最多保留前 3 字符 + {@code ***}
     */
    static String maskHost(String host) {
        if (!hasText(host)) {
            return "***";
        }
        String trimmed = host.trim();
        if (trimmed.matches("^\\d{1,3}(\\.\\d{1,3}){3}$")) {
            String[] octets = trimmed.split("\\.");
            return octets[0] + ".*.*." + octets[3];
        }
        int colon = trimmed.indexOf(':');
        if (colon >= 0) {
            return trimmed.substring(0, Math.min(colon, 4)) + ":***";
        }
        String[] parts = trimmed.split("\\.");
        if (parts.length >= 4) {
            return parts[0] + ".***." + parts[parts.length - 2] + "." + parts[parts.length - 1];
        }
        if (parts.length == 3) {
            return parts[0] + ".***." + parts[2];
        }
        if (parts.length == 2) {
            String head = parts[0];
            String prefix = head.length() > 3 ? head.substring(0, 3) : head.substring(0, 1);
            return prefix + "***." + parts[1];
        }
        String prefix = trimmed.length() > 3 ? trimmed.substring(0, 3) : trimmed.substring(0, 1);
        return prefix + "***";
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static boolean digitsOnly(String value) {
        return hasText(value) && value.matches("[0-9]{1,5}");
    }

    // ───────────────────────── 展示口径 ─────────────────────────

    private static void addEntry(
            List<InfrastructureResourcePanelVO.Entry> entries, String label, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                label, value, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
    }

    /**
     * arguments 出面板前的兜底 sanitize（2026-11-21 波9）：凭据/userinfo/URL 形态
     * 整值打码 {@code ***}（判定见 {@link #ARGUMENTS_CREDENTIAL_SHAPED} 注释），
     * 其余截断到 {@link #MAX_ARGUMENTS_LENGTH} 并加省略尾标。null/空原样返回
     * （addEntry 对 null 自行跳过）。
     */
    private static String sanitizeArguments(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        if (raw.contains("://")
                || ARGUMENTS_USER_INFO.matcher(raw).matches()
                || ARGUMENTS_CREDENTIAL_SHAPED.matcher(raw).matches()) {
            return "***";
        }
        return raw.length() <= MAX_ARGUMENTS_LENGTH ? raw
                : raw.substring(0, MAX_ARGUMENTS_LENGTH) + "…";
    }

    private static String value(String raw) {
        return raw == null || raw.isEmpty() ? "—" : raw;
    }

    /** 千分位；非数字原样返回「—」（展示层兜底，格式化口径在 PanelTextFormats）。 */
    private static String formatCount(String raw) {
        String formatted = PanelTextFormats.formatCount(raw);
        return formatted == null ? "—" : formatted;
    }

    private static String queueTypeText(String type) {
        if (type == null) {
            return null;
        }
        if ("classic".equals(type)) {
            return "classic（经典队列）";
        }
        if ("quorum".equals(type)) {
            return "quorum（仲裁队列）";
        }
        if ("stream".equals(type)) {
            return "stream（流队列）";
        }
        return type;
    }

    private static String queueStateText(String state) {
        if (state == null) {
            return null;
        }
        if ("running".equals(state)) {
            return "运行中";
        }
        if ("flow".equals(state)) {
            return "flow（内存水位受限）";
        }
        if ("down".equals(state)) {
            return "down（已停止）";
        }
        return state;
    }

    private static String destinationTypeText(String type) {
        if ("queue".equals(type)) {
            return "队列";
        }
        if ("exchange".equals(type)) {
            return "Exchange";
        }
        return value(type);
    }

    private static String booleanText(String raw) {
        if ("true".equals(raw)) {
            return "是";
        }
        if ("false".equals(raw)) {
            return "否";
        }
        return null;
    }
}
