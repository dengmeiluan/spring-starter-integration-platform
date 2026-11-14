# 基础设施控制台后端能力增强与 MQ 关系可视化设计

> 设计日期：2026-09-01  
> 设计范围：后端能力深度增强（8 个产品族）+ MQ 关系可视化（DLQ/Retry）  
> 实施周期：15.5 天（3 周）  
> 验收标准：后端测试基线 2504 全绿 + 前端 576 全绿 + 浏览器取证

---

## 一、背景与目标

### 1.1 现状

基础设施控制台已完成四轮产品化（1.0.4 → 1.0.22），覆盖 8 大产品族：
- 数据库：MySQL / PostgreSQL / PolarDB (MySQL/PG)
- 消息队列：Kafka / RocketMQ / RabbitMQ
- 搜索引擎：Elasticsearch
- 向量数据库：Milvus
- 缓存：Redis
- 配置中心：Nacos

但存在三类能力缺口：
1. **定义完整性**：RocketMQ Topic 配置、数据库视图定义、Redis keyspace 分析未落地
2. **消费者可见性**：RocketMQ/RabbitMQ 消费者详情缺失，Kafka 消费组 lag 不够详细
3. **关系可视化**：DLQ/Retry 关系完全不可见，用户需手动搜索关联资源

### 1.2 目标

通过**元信息深度采集 + 关系可视化导航**，提升控制台的产品化完整度：
- 补齐 BACKLOG #15 提到的三个能力缺口（视图定义、RocketMQ Topic 配置、PG 视图列）
- 实现三大 MQ 的消费者详情完整呈现（消费进度、堆积量、客户端列表）
- 可视化 MQ 关系链路（DLQ/Retry），一键导航关联资源

---

## 二、架构设计

### 2.1 关系建模方案

**核心原则**：
- 关系信息存储在 `ScannedInfrastructureResource.safeAttributes`（不扩展 schema）
- 前端通过 `safeAttributes` 中的关系字段渲染导航 chip
- 关系采集失败不影响资源收录（渐进式增强）

**关系类型定义**：

| 关系类型 | 源资源 | 目标资源 | 关系字段 | 示例 |
|---------|--------|---------|---------|------|
| RocketMQ Retry | CONSUMER_GROUP | TOPIC | `retryTopic` | `%RETRY%order-consumer` |
| RocketMQ DLQ | CONSUMER_GROUP | TOPIC | `dlqTopic` | `%DLQ%order-consumer` |
| RabbitMQ DLX | QUEUE | EXCHANGE | `deadLetterExchange` | `amq.dead-letter` |
| Kafka DLT | TOPIC | TOPIC | `deadLetterTopic` | `orders.DLT` |

**safeAttributes 白名单扩展**（SafeResourceAttributeValidator.java）：

```java
// RocketMQ TOPIC
field("topicKind", choice("NORMAL", "RETRY", "DLQ"))
field("consumerGroup", plainText())
field("retryTopic", plainText())

// RabbitMQ QUEUE
field("deadLetterExchange", plainText())
field("deadLetterRoutingKey", plainText())
field("messageTtl", integer(Integer.MAX_VALUE))
field("maxLength", integer(Integer.MAX_VALUE))

// Kafka TOPIC
field("topicKind", choice("NORMAL", "DLT"))
field("originalTopic", plainText())
field("deadLetterTopic", plainText())
```

### 2.2 前端导航模式

复用「查找连接」的跨页导航模式：

```tsx
// 关系 chip 渲染（资源详情「概览」页签）
<Alert type="warning" message="死信队列">
  <Button
    type="link"
    icon={<LinkOutlined />}
    onClick={() => navigateToResource(resource.safeAttributes.deadLetterTopic)}
  >
    查看关联资源
  </Button>
</Alert>
```

**导航逻辑**：
1. 点击导航按钮 → 调用 `navigateToResource(resourceName)`
2. 前端搜索 API 查询目标资源的 `resourceKey`
3. 打开目标资源详情抽屉（复用现有 `ResourceDrawer` 组件）

---

## 三、实施计划（15.5 天）

### Week 1：后端能力深度增强（7 天）

#### Day 1：RocketMQ Topic 配置定义

**目标**：实现 `RocketMqResourceScanner.topicConfigs()`

**实现**：
```java
@Override
public InfrastructureResourceDefinitionVO topicConfigs(
        InfrastructureSource source,
        InfrastructureVerificationTarget target) {
    
    String topicName = target.getPhysicalResourceName();
    DefaultMQAdminExt admin = buildAdminClient(source);
    
    try {
        admin.start();
        TopicConfig config = admin.examineTopicConfig(
            getBrokerAddr(admin), topicName);
        
        Map<String, String> configs = new LinkedHashMap<>();
        configs.put("writeQueueNums", String.valueOf(config.getWriteQueueNums()));
        configs.put("readQueueNums", String.valueOf(config.getReadQueueNums()));
        configs.put("perm", String.valueOf(config.getPerm()));
        configs.put("order", String.valueOf(config.isOrder()));
        
        String content = configs.entrySet().stream()
            .map(e -> e.getKey() + " = " + e.getValue())
            .collect(Collectors.joining("\n"));
        
        return new InfrastructureResourceDefinitionVO(content);
    } finally {
        admin.shutdown();
    }
}
```

**验收**：
- 单元测试：`RocketMqResourceScannerTest.topicConfigs_success()`
- 前端验证：资源详情「配置定义」页签显示 KV 文本

---

#### Day 2-3：数据库视图定义文本

**目标**：提取 VIEW/MATERIALIZED_VIEW 的 DDL 定义

**实现**（DatabaseResourceScanner.java）：

```java
// 新增 SQL 常量
public static final String MYSQL_VIEW_DEFINITION_SQL =
    "SELECT VIEW_DEFINITION FROM information_schema.VIEWS " +
    "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?";

public static final String POSTGRES_VIEW_DEFINITION_SQL =
    "SELECT definition FROM pg_views " +
    "WHERE schemaname = ? AND viewname = ?";

public static final String POSTGRES_MATVIEW_DEFINITION_SQL =
    "SELECT definition FROM pg_matviews " +
    "WHERE schemaname = ? AND matviewname = ?";

// 扩展 tableMetadata() 方法
@Override
public InfrastructureTableMetadataVO tableMetadata(
        InfrastructureSource source,
        InfrastructureVerificationTarget target) {
    
    InfrastructureTableMetadataVO metadata = ... // 既有实现
    
    String relationKind = target.getSafeAttributes().get("relationKind");
    if ("VIEW".equals(relationKind) || "MATERIALIZED_VIEW".equals(relationKind)) {
        String viewDef = extractViewDefinition(source, target, relationKind);
        if (viewDef != null) {
            metadata = metadata.toBuilder()
                .viewDefinition(viewDef)
                .build();
        }
    }
    
    return metadata;
}

private String extractViewDefinition(...) {
    // 实现视图定义提取，超过 10KB 截断
}
```

**VO 扩展**（InfrastructureTableMetadataVO.java）：

```java
@Data
@Builder(toBuilder = true)
public class InfrastructureTableMetadataVO {
    private List<ColumnMetadata> columns;
    private List<IndexMetadata> indexes;
    private String viewDefinition;  // 新增字段
}
```

**前端适配**（ResourceDrawer.tsx）：

```tsx
{metadata.viewDefinition && (
  <Card title="视图定义" size="small">
    <Typography.Paragraph
      code
      copyable
      style={{
        maxHeight: 400,
        overflow: 'auto',
        fontFamily: 'var(--infra-font-mono)',
      }}
    >
      {metadata.viewDefinition}
    </Typography.Paragraph>
  </Card>
)}
```

**验收**：
- MySQL VIEW 和 PG VIEW/MATERIALIZED_VIEW 定义正确显示
- 超过 10KB 的定义被截断，末尾显示 `[TRUNCATED]`

---

#### Day 4：PostgreSQL 视图列结构快照

**目标**：支持 PG VIEW/MATERIALIZED_VIEW 的列元数据提取

**实现**（DatabaseResourceScanner.java）：

```java
public static final String POSTGRES_VIEW_COLUMNS_SQL =
    "SELECT " +
    "  a.attname AS column_name, " +
    "  format_type(a.atttypid, a.atttypmod) AS data_type, " +
    "  a.attnotnull AS is_not_null, " +
    "  pg_get_expr(d.adbin, d.adrelid) AS column_default, " +
    "  col_description(c.oid, a.attnum) AS column_comment " +
    "FROM pg_class c " +
    "JOIN pg_namespace n ON n.oid = c.relnamespace " +
    "JOIN pg_attribute a ON a.attrelid = c.oid " +
    "LEFT JOIN pg_attrdef d ON d.adrelid = c.oid AND d.adnum = a.attnum " +
    "WHERE n.nspname = ? AND c.relname = ? " +
    "  AND a.attnum > 0 AND NOT a.attisdropped " +
    "  AND c.relkind IN ('v', 'm') " +
    "ORDER BY a.attnum";
```

**验收**：
- PG VIEW 的列结构在「结构」页签正常显示
- 列名/类型/注释与实际 DDL 一致

---

#### Day 5-6：Redis Keyspace 分析

**目标**：实现 `RedisMetadataScanner.tableMetadata()`

**实现**：

```java
@Override
public InfrastructureTableMetadataVO tableMetadata(
        InfrastructureSource source,
        InfrastructureVerificationTarget target) {
    
    Jedis jedis = buildJedisClient(source);
    
    try {
        String info = jedis.info("keyspace");
        
        List<ColumnMetadata> databases = new ArrayList<>();
        for (String line : info.split("\n")) {
            if (line.startsWith("db")) {
                // 解析 "db0:keys=1234,expires=56"
                String[] parts = line.split(":");
                String dbName = parts[0];
                Map<String, String> stats = parseKeyValuePairs(parts[1]);
                
                databases.add(ColumnMetadata.builder()
                    .name(dbName)
                    .type("DATABASE")
                    .comment(String.format("keys=%s, expires=%s",
                        stats.get("keys"), stats.get("expires")))
                    .build());
            }
        }
        
        return InfrastructureTableMetadataVO.builder()
            .columns(databases)
            .build();
            
    } finally {
        jedis.close();
    }
}
```

**前端呈现**：
- Redis 实例详情「结构」页签显示 DB 列表表格
- 每行：`db0` / `keys=1234, expires=56`

---

#### Day 7：Milvus Collection 分区信息

**目标**：提取 Milvus collection 的分区列表 + 行数

**实现**（MilvusResourceScanner.java）：

```java
@Override
public InfrastructureTableMetadataVO tableMetadata(
        InfrastructureSource source,
        InfrastructureVerificationTarget target) {
    
    MilvusClient client = buildMilvusClient(source);
    String collectionName = target.getPhysicalResourceName();
    
    R<ShowPartitionsResponse> r = client.showPartitions(
        ShowPartitionsParam.newBuilder()
            .withCollectionName(collectionName)
            .build());
    
    List<ColumnMetadata> partitions = new ArrayList<>();
    for (String partitionName : r.getData().getPartitionNames()) {
        R<GetPartitionStatisticsResponse> statR = client.getPartitionStatistics(
            GetPartitionStatisticsParam.newBuilder()
                .withCollectionName(collectionName)
                .withPartitionName(partitionName)
                .build());
        
        long rowCount = Long.parseLong(
            statR.getData().getStats().get("row_count"));
        
        partitions.add(ColumnMetadata.builder()
            .name(partitionName)
            .type("PARTITION")
            .comment(String.format("rows=%,d", rowCount))
            .build());
    }
    
    return InfrastructureTableMetadataVO.builder()
        .columns(partitions)
        .build();
}
```

---

### Week 2：MQ 消费者详情（4 天）

#### Day 8-9：RocketMQ 消费组详情

**目标**：实现 `RocketMqResourceScanner.consumerGroupDetails()`

**实现**：

```java
@Override
public InfrastructureResourceDefinitionVO consumerGroupDetails(
        InfrastructureSource source,
        InfrastructureVerificationTarget target) {
    
    String groupName = target.getPhysicalResourceName();
    DefaultMQAdminExt admin = buildAdminClient(source);
    
    try {
        admin.start();
        ConsumerConnection conn = admin.examineConsumerConnectionInfo(groupName);
        
        StringBuilder sb = new StringBuilder();
        sb.append("=== Consumer Group Information ===\n");
        sb.append("Group Name: ").append(groupName).append("\n");
        sb.append("Consume Type: ").append(conn.getConsumeType()).append("\n");
        sb.append("Message Model: ").append(conn.getMessageModel()).append("\n");
        sb.append("Client Count: ").append(conn.getConnectionSet().size()).append("\n\n");
        
        sb.append("=== Client List ===\n");
        for (Connection client : conn.getConnectionSet()) {
            sb.append("- ").append(client.getClientAddr())
              .append(" (").append(client.getVersion()).append(")\n");
        }
        
        sb.append("\n=== Subscription & Offset ===\n");
        for (SubscriptionData sub : conn.getSubscriptionTable().values()) {
            sb.append("Topic: ").append(sub.getTopic()).append("\n");
            
            ConsumerRunningInfo runningInfo = admin.getConsumerRunningInfo(
                groupName,
                conn.getConnectionSet().iterator().next().getClientId(),
                false);
            
            if (runningInfo != null) {
                for (Map.Entry<MessageQueue, ProcessQueueInfo> entry :
                     runningInfo.getMqTable().entrySet()) {
                    ProcessQueueInfo pq = entry.getValue();
                    sb.append("  Queue ").append(entry.getKey().getQueueId())
                      .append(": offset=").append(pq.getCommitOffset())
                      .append(", lag=").append(pq.getCachedMsgCount())
                      .append("\n");
                }
            }
        }
        
        return new InfrastructureResourceDefinitionVO(sb.toString());
    } finally {
        admin.shutdown();
    }
}
```

---

#### Day 10-11：RabbitMQ 消费者信息

**目标**：实现队列级消费者快照（`RabbitMqResourceScanner.consumerGroupDetails()`）

**实现**（调用 Management API `/queues/{vhost}/{name}`）：

```java
@Override
public InfrastructureResourceDefinitionVO consumerGroupDetails(
        InfrastructureSource source,
        InfrastructureVerificationTarget target) {
    
    String queueName = target.getPhysicalResourceName();
    String vhost = target.getSafeAttributes().getOrDefault("vhost", "/");
    
    // 调用 Management HTTP API
    String url = String.format("http://%s:15672/api/queues/%s/%s",
        host, URLEncoder.encode(vhost, "UTF-8"),
        URLEncoder.encode(queueName, "UTF-8"));
    
    // 解析 JSON 提取消费者详情
    JsonNode queueInfo = fetchQueueInfo(url, username, password);
    
    StringBuilder sb = new StringBuilder();
    sb.append("=== Queue Information ===\n");
    sb.append("Messages Ready: ").append(queueInfo.get("messages_ready").asLong()).append("\n");
    sb.append("Messages Unacked: ").append(queueInfo.get("messages_unacknowledged").asLong()).append("\n");
    sb.append("Consumer Count: ").append(queueInfo.get("consumers").asInt()).append("\n\n");
    
    sb.append("=== Active Consumers ===\n");
    if (queueInfo.has("consumer_details")) {
        for (JsonNode consumer : queueInfo.get("consumer_details")) {
            sb.append("- Consumer Tag: ").append(consumer.get("consumer_tag").asText()).append("\n");
            sb.append("  Prefetch: ").append(consumer.get("prefetch_count").asInt()).append("\n\n");
        }
    }
    
    return new InfrastructureResourceDefinitionVO(sb.toString());
}
```

---

#### Day 12：Kafka 消费组 lag 增强

**目标**：增强 `KafkaResourceScanner.consumerGroupDetails()`，添加 partition 级 lag 计算

**实现**（已有方法基础上扩展）：

```java
// 获取 partition 的 high watermark
Map<TopicPartition, Long> endOffsets = consumer.endOffsets(offsets.keySet());

// 计算每个 partition 的 lag
sb.append("=== Partition Lag ===\n");
for (Map.Entry<TopicPartition, OffsetAndMetadata> entry : offsets.entrySet()) {
    TopicPartition tp = entry.getKey();
    long currentOffset = entry.getValue().offset();
    long endOffset = endOffsets.get(tp);
    long lag = endOffset - currentOffset;
    
    sb.append(String.format("%s-%d: offset=%d, end=%d, lag=%d\n",
        tp.topic(), tp.partition(), currentOffset, endOffset, lag));
}
```

---

### Week 3：MQ 关系可视化（4.5 天）

#### Day 13-14：RocketMQ Retry/DLQ 关系

**目标**：识别 `%RETRY%{group}` 和 `%DLQ%{group}` 命名模式

**实现**（RocketMqResourceScanner.java）：

```java
// scan() 方法中识别 topic 类型
private void appendTopics(...) {
    for (String topicName : topicNames) {
        Map<String, String> attrs = new LinkedHashMap<>();
        
        if (topicName.startsWith("%RETRY%")) {
            attrs.put("topicKind", "RETRY");
            attrs.put("consumerGroup", topicName.substring(7));
        } else if (topicName.startsWith("%DLQ%")) {
            attrs.put("topicKind", "DLQ");
            String groupName = topicName.substring(5);
            attrs.put("consumerGroup", groupName);
            
            String retryTopic = "%RETRY%" + groupName;
            if (topicNames.contains(retryTopic)) {
                attrs.put("retryTopic", retryTopic);
            }
        } else {
            attrs.put("topicKind", "NORMAL");
        }
        
        // ... 后续资源构建
    }
}
```

**前端关系可视化**（ResourceDrawer.tsx）：

```tsx
{resource.safeAttributes?.topicKind === 'RETRY' && (
  <Alert type="info" showIcon icon={<RedoOutlined />} message="重试队列">
    消费组 <Tag>{resource.safeAttributes.consumerGroup}</Tag> 的重试队列
  </Alert>
)}

{resource.safeAttributes?.topicKind === 'DLQ' && (
  <Alert type="warning" showIcon message="死信队列">
    {resource.safeAttributes.retryTopic && (
      <Button
        type="link"
        icon={<LinkOutlined />}
        onClick={() => navigateToResource(resource.safeAttributes.retryTopic)}
      >
        查看关联的重试队列
      </Button>
    )}
  </Alert>
)}
```

---

#### Day 15-16：RabbitMQ DLX 关系

**目标**：提取队列的 `x-dead-letter-exchange` 参数

**实现**（扩展 RabbitMqCatalogDataPlane）：

```java
// 新增接口方法
List<RabbitMqQueueDetail> listQueuesWithDetails(...);

@Value
class RabbitMqQueueDetail {
    String name;
    String vhost;
    Map<String, Object> arguments;
}
```

**Scanner 调用**：

```java
// scan() 方法中解析 DLX 参数
for (RabbitMqQueueDetail detail : queueDetails) {
    Map<String, String> attrs = new LinkedHashMap<>();
    
    if (detail.getArguments().containsKey("x-dead-letter-exchange")) {
        attrs.put("deadLetterExchange",
            String.valueOf(detail.getArguments().get("x-dead-letter-exchange")));
        attrs.put("deadLetterRoutingKey",
            String.valueOf(detail.getArguments().get("x-dead-letter-routing-key")));
    }
    
    // ... 后续资源构建
}
```

**前端关系可视化**：

```tsx
{resource.safeAttributes?.deadLetterExchange && (
  <Alert type="info" message="死信交换机已配置">
    <Space direction="vertical">
      <div>
        交换机：<Tag>{resource.safeAttributes.deadLetterExchange}</Tag>
      </div>
      <Button
        type="link"
        icon={<LinkOutlined />}
        onClick={() => searchExchange(resource.safeAttributes.deadLetterExchange)}
      >
        查看死信交换机
      </Button>
    </Space>
  </Alert>
)}
```

---

#### Day 17：Kafka DLT 关系

**目标**：识别 `.DLT` / `-dlt` / `_dead_letter` 命名模式

**实现**（KafkaResourceScanner.java）：

```java
// scan() 方法中识别 DLT 模式
private void appendTopics(...) {
    Map<String, String> topicToDlt = new LinkedHashMap<>();
    for (String topicName : topicNames) {
        if (topicNames.contains(topicName + ".DLT")) {
            topicToDlt.put(topicName, topicName + ".DLT");
        } else if (topicNames.contains(topicName + "-dlt")) {
            topicToDlt.put(topicName, topicName + "-dlt");
        }
    }
    
    for (String topicName : topicNames) {
        Map<String, String> attrs = new LinkedHashMap<>();
        
        if (topicName.endsWith(".DLT")) {
            attrs.put("topicKind", "DLT");
            attrs.put("originalTopic", topicName.substring(0, topicName.length() - 4));
        } else {
            attrs.put("topicKind", "NORMAL");
            if (topicToDlt.containsKey(topicName)) {
                attrs.put("deadLetterTopic", topicToDlt.get(topicName));
            }
        }
        
        // ... 后续资源构建
    }
}
```

**前端关系可视化**：

```tsx
{resource.safeAttributes?.topicKind === 'DLT' && (
  <Alert type="warning" message="死信队列">
    <Button
      type="link"
      onClick={() => navigateToResource(resource.safeAttributes.originalTopic)}
    >
      查看原始 Topic: {resource.safeAttributes.originalTopic}
    </Button>
  </Alert>
)}

{resource.safeAttributes?.deadLetterTopic && (
  <Descriptions.Item label="死信队列">
    <Space>
      <Tag color="orange">{resource.safeAttributes.deadLetterTopic}</Tag>
      <Button
        type="link"
        icon={<LinkOutlined />}
        onClick={() => navigateToResource(resource.safeAttributes.deadLetterTopic)}
      >
        查看
      </Button>
    </Space>
  </Descriptions.Item>
)}
```

---

## 四、验收标准

### 4.1 测试基线

- 后端：2504 个单元测试全绿
- 前端：576 个单元测试全绿
- TypeScript：tsc 编译无错误

### 4.2 功能验收

**后端能力深度**：
1. RocketMQ Topic 配置：资源详情「配置定义」页签显示 writeQueueNums / readQueueNums 等 KV 文本
2. 数据库视图定义：MySQL VIEW 和 PG VIEW/MATERIALIZED_VIEW 在「结构」页签显示完整定义（超 10KB 截断）
3. PG 视图列：PG 视图的列结构在「结构」页签正常显示（列名/类型/注释）
4. Redis Keyspace：Redis 实例详情显示各 DB 的 keys/expires 统计
5. Milvus 分区：Milvus collection 详情显示分区列表及每个分区的行数

**MQ 消费者详情**：
1. RocketMQ 消费组：显示订阅 topic / 消费模式 / 客户端列表 / 每个队列的 offset 和堆积量
2. RabbitMQ 队列消费者：显示活跃消费者数 / consumer_tag / prefetch_count / 队列堆积量
3. Kafka 消费组 lag：每个 partition 的 current offset / end offset / lag

**MQ 关系可视化**：
1. RocketMQ Retry Topic：详情显示「重试队列」告警卡 + 关联消费组
2. RocketMQ DLQ Topic：详情显示「死信队列」告警卡 + 关联 Retry Topic 导航按钮
3. RabbitMQ Queue DLX：详情显示 DLX 配置告警卡 + 死信交换机导航按钮
4. Kafka DLT Topic：详情显示「死信队列」告警卡 + 原始 Topic 导航按钮
5. 关系导航：点击导航按钮后，跳转到目标资源详情（复用「查找连接」的导航逻辑）

### 4.3 浏览器取证

- MutationObserver 帧序列 + a11y 快照
- 覆盖 iframe 嵌入形态
- 暗色主题下对比度达标（WCAG AA 4.5:1 正文 / 3:1 大字）

---

## 五、风险与缓解

### 5.1 风险

1. **RocketMQ Admin API 不稳定**：`examineTopicConfig` 在某些版本可能不支持
2. **RabbitMQ Management API 权限**：部分宿主可能未开启 Management 插件
3. **Kafka DLT 命名变体**：实际项目可能使用其他命名模式（如 `_failed` / `.errors`）

### 5.2 缓解措施

1. RocketMQ：try-catch 捕获 `UnsupportedOperationException`，降级到只显示基本元信息
2. RabbitMQ：检测 Management API 可达性，不可达时跳过 DLX 采集
3. Kafka：白名单支持自定义模式（配置项 `infrastructure.kafka.dlt-suffixes`）

---

## 六、后续演进方向

1. **关系图可视化**：将关系 chip 升级为拓扑图（D3.js / Mermaid）
2. **消息轨迹**：Kafka/RocketMQ 消息追踪（traceId 查询）
3. **消费组管理**：重置 offset / 删除消费组（需评估写权限策略）
4. **跨环境对拍**：DLQ 堆积量跨环境对比（qa vs prod）

---

**设计审核**：待用户确认后进入实施阶段  
**实施责任人**：Claude (Opus 5)  
**验收负责人**：用户
