package io.github.dengmeiluan.infra.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 腾讯云 MQ 元数据读取器（2026-11-30）。
 *
 * <p>把 {@link InfrastructureCloudMetadataService} 的 tencent 读族收口成扫描器/面板需要的
 * 形状（与 {@code AliyunCloudInventoryGateway} 同名方法语义一致）：TROCKET/CKAFKA 的
 * topics/consumer-groups 全量分页、topic-detail/consumer-detail 单资源属性、TRABBIT 的
 * queues/vhosts。响应形状逐产品已知（生产采样）：</p>
 *
 * <ul>
 *   <li>TROCKET：{@code Response.Data[].Topic} / {@code Response.Data[].ConsumerGroup}；</li>
 *   <li>CKAFKA：{@code Response.Result.TopicList[].TopicName} /
 *       {@code Response.Result.GroupList[].Group}；</li>
 *   <li>TRABBIT：{@code Response.QueueInfoList[].QueueName} /
 *       {@code Response.VirtualHostList[].VirtualHost}。</li>
 * </ul>
 *
 * <p>只读、有界（100/页、≤50 页）；失败返回空列表/空 Optional，由调用方按 PARTIAL 处理。</p>
 */
@Component
public class InfrastructureTencentCloudReader {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureTencentCloudReader.class);

    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 50;
    private static final String PROVIDER = "tencent";

    private final InfrastructureCloudMetadataService cloud;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public InfrastructureTencentCloudReader(InfrastructureCloudMetadataService cloud) {
        if (cloud == null) {
            throw new IllegalArgumentException("Tencent cloud reader requires metadata service");
        }
        this.cloud = cloud;
    }

    // ──── TROCKET ────

    public List<CloudNamedResource> listRocketMqTopics(String environment, String regionId,
                                                       String instanceId) {
        return listAll("TROCKET", environment, regionId, instanceId, "topics", "Topic");
    }

    public List<CloudNamedResource> listRocketMqConsumerGroups(String environment, String regionId,
                                                               String instanceId) {
        return listAll("TROCKET", environment, regionId, instanceId, "consumer-groups",
                "ConsumerGroup");
    }

    public Optional<CloudNamedResource> findRocketMqTopic(String environment, String regionId,
                                                          String instanceId, String topic) {
        return find("TROCKET", environment, regionId, instanceId, "topic-detail",
                "topic", topic, "Topic");
    }

    public Optional<CloudNamedResource> findRocketMqConsumerGroup(String environment, String regionId,
                                                                  String instanceId, String group) {
        return find("TROCKET", environment, regionId, instanceId, "consumer-detail",
                "groupId", group, "ConsumerGroup");
    }

    /**
     * Topic 的订阅 Group 明细（2026-11-30，控制台「订阅 Group」表）：
     * {@code DescribeTopic} 的 {@code SubscriptionData[]} 每项即一行（ConsumerGroup /
     * IsOnline / ConsumeType / SubString / ExpressionType / ConsumerLag）。
     * 只读；找不到 topic 返回空列表。
     */
    public List<Map<String, String>> listRocketMqTopicSubscriptions(
            String environment, String regionId, String instanceId, String topic) {
        return listNested("TROCKET", environment, regionId, instanceId,
                "topic-detail", "topic", topic, "SubscriptionData");
    }

    /**
     * CKafka 消费组在线成员（{@code DescribeGroupInfo}，控制台「客户端连接」表）：
     * 每个 Result[0].Members[] 一行（MemberId/ClientId/ClientHost/Assignment）。
     * 组不在线时 Result[0].Members 为空——如实返回空表，不伪造。
     */
    public List<Map<String, String>> listKafkaGroupMembers(
            String environment, String regionId, String instanceId, String groupId) {
        return listNested("CKAFKA", environment, regionId, instanceId,
                "consumer-members", "groupId", groupId, "Members");
    }

    /**
     * CKAFKA 消费组的订阅明细（{@code DescribeConsumerGroup} 的
     * {@code Result.GroupList[].SubscribedInfo[]}）：TopicName / TopicId / Partition / Offset。
     */
    public List<Map<String, String>> listKafkaGroupSubscriptions(
            String environment, String regionId, String instanceId, String groupId) {
        return listNested("CKAFKA", environment, regionId, instanceId,
                "consumer-detail", "groupId", groupId, "SubscribedInfo");
    }

    /**
     * 嵌套明细数组：先按单资源查详情，再沿给定数组键收集元素（元素内标量铺平为行）。
     * 2026-11-30：控制台式面板需要「订阅 Group / 订阅 Topic」这种**子表**，
     * 而 {@link CloudNamedResource} 只承载标量，子表必须单独取。
     */
    private List<Map<String, String>> listNested(String product, String environment, String regionId,
                                                 String instanceId, String operation,
                                                 String paramName, String paramValue,
                                                 String arrayName) {
        Map<String, Object> args = args(environment, regionId, instanceId, null);
        args.put(paramName, paramValue);
        JsonNode response = query(product, operation, args);
        if (response == null) {
            return Collections.emptyList();
        }
        JsonNode data = detailNode(product, response);
        // 不要先 pickDetailItem：CKAFKA 的 TopicList 与 GroupList 同级，按 "ConsumerGroup"
        // 取名会先命中 TopicList 元素，SubscribedInfo 就永远找不到（2026-11-30 实测）。
        // findArray 自己会沿 Result/GroupList 下钻。
        JsonNode found = findArray(data, arrayName);
        if (found == null || !found.isArray()) {
            return Collections.emptyList();
        }
        List<Map<String, String>> rows = new ArrayList<Map<String, String>>();
        for (JsonNode item : found) {
            Map<String, String> row = new LinkedHashMap<String, String>();
            Iterator<Map.Entry<String, JsonNode>> fields = item.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                JsonNode value = field.getValue();
                if (value == null || value.isNull()) {
                    continue;
                }
                if (value.isValueNode()) {
                    row.put(field.getKey(), value.asText());
                } else if (value.isArray()) {
                    StringBuilder joined = new StringBuilder();
                    for (JsonNode element : value) {
                        if (element.isValueNode()) {
                            if (joined.length() > 0) {
                                joined.append(", ");
                            }
                            joined.append(element.asText());
                        }
                    }
                    if (joined.length() > 0) {
                        row.put(field.getKey(), joined.toString());
                    }
                }
            }
            if (!row.isEmpty()) {
                rows.add(row);
            }
        }
        return rows;
    }

    /** 在节点自身与一层 Result/Response 里找同名数组（CKAFKA 在 Result 内）。 */
    private static JsonNode findArray(JsonNode node, String name) {
        if (node == null) {
            return null;
        }
        JsonNode direct = node.path(name);
        if (direct.isArray()) {
            return direct;
        }
        JsonNode result = node.path("Result").path(name);
        if (result.isArray()) {
            return result;
        }
        // DescribeGroupInfo 的 Result 本身是数组（每元素一个组），Members 在其内。
        JsonNode resultNode = node.path("Result");
        if (resultNode.isArray()) {
            for (JsonNode group : resultNode) {
                JsonNode nested = group.path(name);
                if (nested.isArray()) {
                    return nested;
                }
            }
        }
        for (JsonNode item : node.path("GroupList")) {
            JsonNode nested = item.path(name);
            if (nested.isArray()) {
                return nested;
            }
        }
        return null;
    }

    // ──── CKAFKA ────

    public List<CloudNamedResource> listKafkaTopics(String environment, String regionId,
                                                    String instanceId) {
        return listAll("CKAFKA", environment, regionId, instanceId, "topics", "TopicName");
    }

    public List<CloudNamedResource> listKafkaConsumerGroups(String environment, String regionId,
                                                            String instanceId) {
        return listAll("CKAFKA", environment, regionId, instanceId, "consumer-groups", "Group");
    }

    public Optional<CloudNamedResource> findKafkaTopic(String environment, String regionId,
                                                       String instanceId, String topic) {
        return find("CKAFKA", environment, regionId, instanceId, "topic-detail",
                "topic", topic, "TopicName");
    }

    public Optional<CloudNamedResource> findKafkaConsumerGroup(String environment, String regionId,
                                                               String instanceId, String group) {
        return find("CKAFKA", environment, regionId, instanceId, "consumer-detail",
                "groupId", group, "Group");
    }

    // ──── TRABBIT ────

    public List<CloudNamedResource> listRabbitMqQueues(String environment, String regionId,
                                                       String instanceId, String virtualHost) {
        return listAll("TRABBIT", environment, regionId, instanceId, "queues", "QueueName",
                virtualHost);
    }

    public List<String> listRabbitMqVirtualHosts(String environment, String regionId,
                                                 String instanceId) {
        List<CloudNamedResource> vhosts = listAll("TRABBIT", environment, regionId, instanceId,
                "virtual-hosts", "VirtualHost");
        List<String> names = new ArrayList<String>(vhosts.size());
        for (CloudNamedResource vhost : vhosts) {
            if (vhost.getName() != null && !vhost.getName().isEmpty()) {
                names.add(vhost.getName());
            }
        }
        return names;
    }

    /** 单实例查找（KAFKA/ROCKETMQ 的 verify 用）：按产品实例列表逐页匹配 id。 */
    public Optional<CloudNamedResource> findInstance(String product, String environment,
                                                     String regionId, String instanceId) {
        List<CloudNamedResource> all = listAll(product, environment, regionId, null,
                "instances", "InstanceId");
        for (CloudNamedResource instance : all) {
            if (instance != null && instanceId != null
                    && instanceId.equalsIgnoreCase(instance.getName())) {
                return Optional.of(instance);
            }
        }
        return Optional.empty();
    }

    // ──── implementation ────

    private List<CloudNamedResource> listAll(String product, String environment, String regionId,
                                             String instanceId, String operation, String nameField) {
        return listAll(product, environment, regionId, instanceId, operation, nameField, null);
    }

    private List<CloudNamedResource> listAll(String product, String environment, String regionId,
                                             String instanceId, String operation, String nameField,
                                             String virtualHost) {
        List<CloudNamedResource> all = new ArrayList<CloudNamedResource>();
        Set<String> seen = new HashSet<String>();
        for (int page = 0; page < MAX_PAGES; page++) {
            Map<String, Object> args = args(environment, regionId, instanceId, virtualHost);
            args.put("limit", PAGE_SIZE);
            args.put("offset", page * PAGE_SIZE);
            JsonNode response = query(product, operation, args);
            if (response == null) {
                log.warn("[TENCENT-READER] page unavailable product={} operation={} instance={} "
                        + "offset={} fetched={}", product, operation, instanceId,
                        page * PAGE_SIZE, all.size());
                return all;
            }
            JsonNode list = listNode(product, operation, response);
            if (list == null || !list.isArray()) {
                warnShortPagination(product, operation, instanceId, all.size(), longValue(response, "TotalCount"));
                return all;
            }
            int added = 0;
            for (JsonNode item : list) {
                String name = text(item, nameField);
                if (name == null || name.isEmpty() || !seen.add(name)) {
                    continue;
                }
                all.add(new CloudNamedResource(name,
                        listAttributes(product, operation, item)));
                added++;
            }
            long total = totalCount(product, response);
            if (added == 0 || list.size() < PAGE_SIZE
                    || (total >= 0 && all.size() >= total)) {
                warnShortPagination(product, operation, instanceId, all.size(), total);
                return all;
            }
        }
        return all;
    }

    /** CKAFKA 的 TotalCount 在 Result 内，其余产品在 Response 顶层。 */
    private static long totalCount(String product, JsonNode response) {
        if ("CKAFKA".equals(product)) {
            long resultTotal = longValue(response.path("Result"), "TotalCount");
            if (resultTotal >= 0) {
                return resultTotal;
            }
        }
        return longValue(response, "TotalCount");
    }

    /** 分页被上限/空页截断时如实留痕（此前只入前 300 条、日志无痕）。 */
    private static void warnShortPagination(String product, String operation, String instanceId,
                                            int fetched, long total) {
        if (total >= 0 && fetched < total) {
            log.warn("[TENCENT-READER] pagination short product={} operation={} instance={} "
                    + "fetched={} total={}（目录会缺行，检查分页上限/云 API 返回）",
                    product, operation, instanceId, fetched, total);
        }
    }

    private Optional<CloudNamedResource> find(String product, String environment, String regionId,
                                              String instanceId, String operation,
                                              String paramName, String paramValue,
                                              String nameField) {
        Map<String, Object> args = args(environment, regionId, instanceId, null);
        args.put(paramName, paramValue);
        JsonNode response = query(product, operation, args);
        if (response == null) {
            return Optional.empty();
        }
        JsonNode data = detailNode(product, response);
        if (data == null || data.isMissingNode() || data.isNull()) {
            return Optional.empty();
        }
        data = pickDetailItem(product, operation, data, paramValue, nameField);
        String name = text(data, nameField);
        if (name == null || name.isEmpty()) {
            name = paramValue;
        }
        return Optional.of(new CloudNamedResource(name, scalarAttributes(data, nameField)));
    }

    /**
     * CKafka 单资源详情的外层是 {@code Result.TopicList[]}（topic）或
     * {@code Result.GroupList[]/TopicList[]}（消费组）。此前直接对 Result 取标量，
     * 面板只剩 RequestId（2026-11-30 生产实测）。这里下钻到匹配元素；找不到时退回原节点。
     */
    private static JsonNode pickDetailItem(String product, String operation, JsonNode data,
                                           String wanted, String nameField) {
        if (!"CKAFKA".equals(product)) {
            return data;
        }
        for (String arrayName : new String[]{"TopicList", "GroupList"}) {
            JsonNode list = data.path(arrayName);
            if (!list.isArray() || list.size() == 0) {
                continue;
            }
            for (JsonNode item : list) {
                if (wanted != null && wanted.equals(text(item, nameField))) {
                    return item;
                }
            }
            return list.get(0);
        }
        return data;
    }

    /** 云查询外层 result 是 {@code {RequestId, Response:{...}}}。 */
    private JsonNode query(String product, String operation, Map<String, Object> args) {
        Map<String, Object> out;
        try {
            out = cloud.query(PROVIDER, product, operation, args);
        } catch (RuntimeException failure) {
            return null;
        }
        if (out == null || !Boolean.TRUE.equals(out.get("available")) || out.get("code") != null) {
            log.warn("[TENCENT-READER] cloud query failed product={} operation={} code={} msg={}",
                    product, operation,
                    out == null ? "null" : out.get("code"),
                    out == null ? "null" : out.get("message"));
            return null;
        }
        JsonNode root;
        try {
            root = objectMapper.valueToTree(out.get("result"));
        } catch (IllegalArgumentException failure) {
            return null;
        }
        JsonNode response = root.path("Response");
        if (response.isMissingNode() || response.isNull()) {
            response = root.path("result").path("Response");
        }
        return response.isMissingNode() || response.isNull() ? null : response;
    }

    private static JsonNode listNode(String product, String operation, JsonNode response) {
        if ("CKAFKA".equals(product)) {
            JsonNode result = response.path("Result");
            if ("instances".equals(operation)) {
                return result.path("InstanceList");
            }
            return "topics".equals(operation) ? result.path("TopicList") : result.path("GroupList");
        }
        if ("instances".equals(operation)) {
            return response.path("Instances");
        }
        if ("TRABBIT".equals(product)) {
            return "queues".equals(operation)
                    ? response.path("QueueInfoList") : response.path("VirtualHostList");
        }
        return response.path("Data");
    }

    private static JsonNode detailNode(String product, JsonNode response) {
        if ("CKAFKA".equals(product)) {
            JsonNode result = response.path("Result");
            // DescribeGroupInfo 的 Result 是数组：保留外层，让 findArray 能遍历元素。
            if (result.isArray()) {
                return response;
            }
            return result.isMissingNode() || result.isNull() ? response : result;
        }
        return response;
    }

    private static Map<String, Object> args(String environment, String regionId,
                                            String instanceId, String virtualHost) {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("environment", environment);
        args.put("region", regionId);
        if (instanceId != null && !instanceId.isEmpty()) {
            args.put("instanceId", instanceId);
        }
        if (virtualHost != null && !virtualHost.isEmpty()) {
            args.put("virtualHost", virtualHost);
        }
        return args;
    }

    /**
     * 2026-11-30 生产事故：列表项此前把**全部标量字段**原样塞进 attributes
     * （TopicType/MsgTTL/Remark/InstanceId...）。目录落库前 SafeResourceAttributeValidator
     * 按产品×类型白名单校验，未知键直接 invalidRequest —— 每个 TOPIC/CONSUMER_GROUP 都被
     * 判非法丢弃，扫描日志「enumerated=125/291」而目录只有 INSTANCE 1 条。
     *
     * <p>列表只输出白名单内的规范键（QueueNum→queueNum、SubscribeTopicNum→subscriptionCount）；
     * 详情/面板仍用 {@link #scalarAttributes} 保留完整字段。CKAFKA/TRABBIT 列表项没有
     * 可入库的数值字段（TopicId/Protocol/QueueType 等不在白名单），返回空属性。</p>
     */
    private static Map<String, String> listAttributes(String product, String operation,
                                                      JsonNode item) {
        Map<String, String> attributes = new LinkedHashMap<String, String>();
        if ("TROCKET".equals(product) && "topics".equals(operation)) {
            copyInteger(attributes, item, "QueueNum", "queueNum");
        } else if ("TROCKET".equals(product) && "consumer-groups".equals(operation)) {
            copyInteger(attributes, item, "SubscribeTopicNum", "subscriptionCount");
        }
        return attributes;
    }

    private static void copyInteger(Map<String, String> out, JsonNode item,
                                    String sourceField, String targetField) {
        JsonNode value = item.path(sourceField);
        if (value.isMissingNode() || value.isNull()) {
            return;
        }
        String text = value.asText();
        if (text != null && text.matches("0|[1-9][0-9]{0,8}")) {
            out.put(targetField, text);
        }
    }

    /** 单资源属性：只收标量字段（跳过 name 字段自身/对象数组），值为字符串。 */
    private static Map<String, String> scalarAttributes(JsonNode node, String nameField) {
        Map<String, String> attributes = new LinkedHashMap<String, String>();
        if (node == null || !node.isObject()) {
            return attributes;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (nameField.equals(field.getKey())) {
                continue;
            }
            JsonNode value = field.getValue();
            if (value == null || value.isNull() || !value.isValueNode()) {
                continue;
            }
            attributes.put(field.getKey(), value.asText());
        }
        return attributes;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }

    private static long longValue(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? -1L : value.asLong(-1L);
    }

    private static String lower(String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ROOT);
    }
}
