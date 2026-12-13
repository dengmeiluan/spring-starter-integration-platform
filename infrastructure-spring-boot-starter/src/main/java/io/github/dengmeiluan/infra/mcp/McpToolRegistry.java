package io.github.dengmeiluan.infra.mcp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import io.github.dengmeiluan.infra.mcp.key.McpKeyRole;

/**
 * MCP 工具面（action 型分组）。只登记**已实现**的 action——声明了却没实现的工具会让
 * 工具契约 parity 失真，是外部接入方踩坑的源头。
 *
 * <p>只读切片覆盖三中心 + 会话：infra_connections(list)、infra_resources(search)、
 * infra_platform_links(list)、infra_session(session)。连接/资源的写动作（refresh）
 * 按 allow-write + 权限 + confirm 放行；verify/live-search 是只读探针（2026-11-21
 * 波9 起随 REST /resource-locator 双权语义暴露，欠账回收——探活不发写、不吃 allow-write）。
 */
public class McpToolRegistry {

    private final Map<String, McpToolDefinition> tools = new LinkedHashMap<String, McpToolDefinition>();

    public McpToolRegistry() {
        register("infra_connections",
                "连接中心：连接目录分页检索/筛选（list，只读）+ 按连接 id 单查（get，只读：connectionId "
                        + "必填，返回 connection 行 + credentialScope 回显，行内凭据坐标与 list 同款"
                        + "口径裁剪——受限档的 null 是「本 key 无权看」，不是「该连接没有」）"
                        + "+ 触发全量刷新（refresh，写：需 allow-write + "
                        + "infra:connection:refresh + confirm=true 显式确认）。"
                        + "refresh 必须显式给出 environments 且不得含生产——留空等于全环境（含生产），一律拒绝。"
                        + "生产只读观测不受影响：list 可筛 prod。"
                        + "2026-11-19 起 list 支持游标续页：响应带 nextCursor（null=翻完），"
                        + "原值回传 cursor 参数取下一页（与 pageNum 互斥）——带 sortBy 时是真键分页"
                        + "（抗数据漂移，推荐），默认序下只是尽力防重。"
                        + "2026-11-20 起响应带 credentialScope（本 key 的凭据口径，四档 full/"
                        + "endpoint-account/endpoint/meta）：受限档下行内 endpointSummary/"
                        + "principalSummary 可能被置 null、detailFields 置空、reveal/copy 能力位清空"
                        + "——null 是「本 key 无权看」，不是「该连接没有」。"
                        + "verification-history（只读）查单连接的历次校验留档"
                        + "（connectivityStatus/耗时/失败原因码，与 REST "
                        + "/{connectionId}/verification-history 同源）；"
                        + "status 非 AVAILABLE 时 records 为空是「留档面不可用」，不是「没校验过」。"
                        + "redis-key-probe（只读）对 REDIS 连接做单 key 探活：EXISTS/TYPE/TTL 三个"
                        + "O(1) 只读命令（传 connectionId+key，或省略 connectionId 用 environment/keyword 定位可见 Redis 连接，"
                        + "与 REST /{connectionId}/redis-key/probe 同一条链）；只发单键命令、"
                        + "绝不发 KEYS/SCAN 等枚举命令，**生产连接绝不读取键值内容**（只读元数据不触碰生产红线），"
                        + "返回 cardinality（集合/哈希/列表/ZSet 元素数，生产只读安全）；"
                        + "环境空白/未知仍 fail-closed 返回 outcome=POLICY_BLOCKED。"
                        + "outcome 七态：FOUND/NOT_FOUND/AUTH_FAILED/PERMISSION_LIMITED/"
                        + "UNREACHABLE/POLICY_BLOCKED/CONNECTION_NOT_FOUND（多匹配回 AMBIGUOUS_CONNECTION 候选列表）。"
                        + "cloud-api（只读，2026-11-27）云 OpenAPI 兜底取证：控制台/直连不可达时用厂商"
                        + " OpenAPI 拿元数据。operation=availability 回四域配置态（只回布尔，无密钥）；"
                        + "其余 operation 需 provider（aliyun|tencent）+ product："
                        + "aliyun: ROCKETMQ5/ONS(instances/topics/consumer-groups，另有 topic-detail/consumer-detail/consumer-lag 深查)、AMQP(instances/virtual-hosts/queues/queue-metrics 云监控指标)、"
                        + "ALIKAFKA(instances/topics/consumer-groups)，ONS/ALIKAFKA 另有 topic-detail（带 topic）回分区/队列数、"
                        + "consumer-detail（带 groupId）回在线状态/堆积量；consumer-lag（带 groupId，可带 topic）统一回实时位点；consumer-connections（带 groupId）回消费者实例与客户端 IP（ROCKETMQ5 ListConsumerConnections / TROCKET DescribeConsumerClientList / ONS OnsConsumerGetConnection），consumer-client-topics（TROCKET 逐客户端聚合订阅 Topic+堆积）；"
                        + "VERVERICA(Flink 工作空间 deployments/jobs，另有 deployment-detail/job-detail；需 workspace，可带 namespace/deploymentId/jobId)、"
                        + "tencent: TROCKET(instances/topics/consumer-groups，另有 topic-detail/consumer-detail/consumer-lag)、"
                        + "CKAFKA(instances/topics/consumer-groups/topic-detail/consumer-detail/consumer-lag)、"
                        + "TRABBIT(instances/virtual-hosts/queues/consumers)。region 必填（如 cn-shanghai / ap-shanghai），"
                        + "部分操作需 instanceId（AMQP queues 可再带 virtualHost），limit≤200。"
                        + "凭据按 environment 取域（prod/prd→prod，其余→test），未配置时结构化返回 "
                        + "available:false + code=CLOUD_API_NOT_CONFIGURED（不是报错，更不是空列表）。"
                        + "纯只读：不吃 allow-write/confirm，也不触达生产写入路径。"
                        + "census（只读）连接×资源清册：一次调用列出每条连接的 resourceCount +"
                        + " resourceStatus（GENERATED/ZERO/UNKNOWN）+ healthState + reachable，"
                        + "行内 metadataGroups 给七组元数据存在位（identity/coordinates/environment/"
                        + "endpoint/health/credential/resource，只报有没有、不含值），"
                        + "summary.composition 汇总 full7/partial/missingByGroup；"
                        + "行内 scan 给最近一次扫描事实（scanStatus/lastSuccessAt/scanAgeSeconds/"
                        + "nextAttemptAfter/structureAgeSeconds；只读目录、不触达中间件），"
                        + "summary.freshness 给 fresh/stale/neverScanned/failing 与 partial/failed 分列计数"
                        + "（freshnessWindowSeconds 默认 1800；fresh 含最近成功的 PARTIAL，"
                        + "scan.freshBasis 标明 SUCCESS/PARTIAL/RETRY）；"
                        + "并按环境/产品汇总——取代逐条 related 的 N 次往返；"
                        + "resourceCount=null 即 UNKNOWN（无资源读权/未入物化表），不是 0。"
                        + "maxConnections 默认 500、最大 2000，超限时 summary.truncated=true。"
                        + "dbx-config（只读）把当前 key 可见的连接导出成 DBX 原生可直导的"
                        + " {format:\"dbx-config\"} 载荷：按 库型+host+port+database 去重、环境标签进名称、"
                        + "显式生产连接带 read_only+is_production、未标环境按只读兜底；"
                        + "**文件永不含密码**；端点不可见/泛称产品/RabbitMQ 缺管理端口进 skipped 并说明。"
                        + "生产行默认不导出（omittedProduction 如实计数）：需要时须开启 production-export.enabled "
                        + "且命中 IP CIDR 白名单，由超级管理员签发一次性 exportToken（audience=mcp，120s），"
                        + "或开启 allow-mcp-production-export；支持可选 encryptForKeyId 用授权机器 RSA 公钥做混合加密。"
                        + "connection-impact（只读）一站式连接逆向影响面分析：传 connectionId（可选 includeConfigRefs/limit），"
                        + "汇总按产品/环境分组的托管资源（relatedResourcesPage）、定义该连接的 Nacos 配置坐标，"
                        + "并在有 infra:config:view 时在严格 1,500ms 预算内脱敏反查引用该连接的业务 Nacos DataId（绝不泄露隐藏端点或明文密码）。",
                Arrays.asList("list", "instances", "get", "related", "verify", "census", "refresh",
                        "verification-history", "redis-key-probe", "cloud-api", "dbx-config", "connection-impact"), false,
                connectionProperties(), connectionOutputSchema());
        register("infra_resources",
                "资源中心：资源目录（库/表/Topic/索引等）BM25 检索/筛选（search，只读）+ 按资源键单查详情"
                        + "（get，只读：resourceKey 必填，返回 resource 分组行 + locations 所在位置"
                        + "+ 结构变体/扫描态，与资源面 infra://resources/{resourceKey} 同一条 detail 链）"
                        + "+ 刷新单个资源"
                        + "（refresh-single，写：需 allow-write + infra:resource-locator:config + confirm=true + resourceKey，"
                        + "受理回执包 {message}——2026-11-21 起结构化返回一律对象）。"
                        + "refresh-single 按资源**实际所在位置**判定：任一位置在生产即拒绝，查不到位置也拒绝。"
                        + "2026-11-25 起新增 refresh-stale（写；dryRun=true 时只读计划）：按扫描状态只刷"
                        + "**元数据陈旧**的来源——无状态行=从未扫描也算旧，最旧优先限量重扫"
                        + "（olderThanSeconds 默认 1800、maxSources 默认 5/上限 20），"
                        + "退避中的失败源跳过（skippedBackoff）；回执给 candidates/selected/refreshed/"
                        + "partial/failed/skippedFresh/skippedBackoff 与逐行 outcome——"
                        + "「哪条旧了、这次刷了哪些、结果如何」一次答全。"
                        + "**生产写禁令**：environments 只允许 dev/qa/uat（prod/未知 → -32003）；"
                        + "生产元数据由只读观测节奏负责，本动作绝不对生产数据面发起操作。"
                        + "2026-11-19 起 search 支持游标续页：响应带 nextCursor（null=翻完），"
                        + "原值回传 cursor 参数取下一页（与 pageNum 互斥）——带 sortBy 时是真键分页"
                        + "（抗数据漂移，推荐），默认序（BM25 打分序）下只是尽力防重。"
                        + "2026-11-21 波9 起 search 支持位置健康过滤 locationHealth"
                        + "（HEALTHY/DEGRADED/BLOCKED/UNKNOWN，单值或数组）：语义是「只看挂在"
                        + "（不）健康来源上的资源」——组内任一位置的连接健康态命中即入选，"
                        + "排障常用 DEGRADED+BLOCKED 组合圈出异常来源上的资源。"
                        + "sources（只读）列出授权来源的注册事实与匹配规则"
                        + "（sourceId/keywordFields/rules/scanStatus 等，与 REST /resource-locator/sources 同源），"
                        + "可选 sourceId 精确过滤（MCP 侧内存过滤：来源表是小表，无命中 items 为空；"
                        + "返回 {items,count} 信封）。"
                        + "refresh-policy（只读，2026-11-28）返回刷新策略快照（staleRefreshEnabled/"
                        + "olderThanSeconds/productionObservation 白名单/hint），回答「QUEUE/连接为何"
                        + "不自动更新」——与 REST /sources 的 refreshPolicy 同一组件。"
                        + "2026-11-21 起资源详情面板族五个懒加载面全部暴露（只读，均与 REST "
                        + "/resource-locator/{resourceKey}/… 同一条 service 链，权限同 search/get 的 "
                        + "infra:resource-locator:view）：table-metadata（TABLE 的列/索引/DDL + estimatedRows 估算行数 + "
                        + "dataBytes/indexBytes/totalBytes 存储字节；structureVariantId 可选，缺省由服务端自动解析）、"
                        + "table-inspect（一站式表排障：传 resourceKey 或 tableName + 可选 environment/database，"
                        + "一次返回托管实例、安全脱敏连接摘要、估算行数、存储字节、列、索引与 DDL，绝不暴露生产写凭据）、"
                        + "topic-health（一站式 Topic 健康诊断：传 resourceKey 或 topicName + 可选 environment/refresh，"
                        + "一次返回分区数、关联/在线消费组数、总堆积、归一化健康状态、托管实例与消费组明细含 onlineClients/lag/state）、"
                        + "consumer-group-inspect（一站式消费组诊断：传 resourceKey 或 groupId + 可选 environment/refresh，"
                        + "融合自建 Kafka/RocketMQ 面板与云 OpenAPI 视图，返回在线状态、在线客户端 IP、订阅 Topic、总堆积、Top 堆积分区与托管连接）、"
                        + "table-schema-diff（跨环境/跨结构变体表结构并行 Diff：传 resourceKey 或 tableName + leftEnvironment/rightEnvironment "
                        + "或 leftVariantId/rightVariantId，只读并行拉取两侧元数据，返回 columnDiff/indexDiff/rowCountDiff/storageBytesDiff/identical 与有界 ddlDiff）、"
                        + "database-inspect（一站式数据库巡检：传 resourceKey 或 databaseName + 可选 environment/keyword/pageNum/pageSize/refresh，"
                        + "返回库状态/面板摘要、经凭据口径裁剪的托管连接与归属该库的分页表清单）、"
                        + "index-inspect（一站式索引/向量集合诊断：传 resourceKey 或 indexName/collectionName + 可选 environment/refresh，"
                        + "同时支持 Elasticsearch INDEX 健康/分片/文档/存储/settings/mapping/别名 与 Milvus COLLECTION loadState/entityCount/vectorDimension/metricType/indexType/schema/分区）、"
                        + "topic-config（TOPIC 配置定义 KV 文本）、"
                        + "consumer-group-detail（CONSUMER_GROUP 的 state/成员/lag 快照）、"
                        + "index-mapping（ES INDEX 的 mapping JSON 原文，支持可选 environment 并在含 _settings 时回传分片/副本配置）、"
                        + "detail-panels（每产品近实时元信息面板 sections，支持 refresh=true 绕过缓存实时回源）。"
                        + "**跨环境对比**：table-metadata / detail-panels / index-mapping / table-inspect / topic-health 可带 environment 只取该环境"
                        + "的位置（空=族内 fail-over）——「生产这张表多少行、和测试差多少」就分别用"
                        + "prod 与 qa 各调一次；无该环境位置回 SOURCE_DISABLED。每个动作只对各自资源类型开放——类型不符或"
                        + "resourceKey 不存在按 -32602 报（语义与 REST 400/404 对齐），可先用 "
                        + "infra_resources.get 确认 resourceType。"
                        + "2026-11-21 波9 起只读探针族三支（与 REST POST /resource-locator 的 "
                        + "verify/live-search/console-link 同一条 service 链）：verify（资源探活，"
                        + "resourceKey+scope 必填——scope=RESOURCE_ONLY 只探资源本身、"
                        + "ALL_LOCATIONS 探全部所在位置；回 status/success/failed/timeout 计数"
                        + "+errorCode，权限 view+config 双权同 REST）、live-search（按环境/产品/"
                        + "类型实时探测候选资源，**仅限 dev/qa/uat**——prod 是结构性非法值，"
                        + "MCP 层 -32602 拒下、service 层 SCOPE_FORBIDDEN 兜底，两层都不放行生产；"
                        + "权限同 verify 的双权）、console-link（人类可点的资源控制台跳转链接，"
                        + "resourceKey+pageType 必填——pageType=INSTANCE/TOPIC/CONSUMER_GROUP/"
                        + "INDEX/ALIAS/DATA_STREAM；零风险只读，权限仅 view；"
                        + "ALIYUN 资源目录与 SELF_HOSTED 集群返回**厂商控制台直链**；"
                        + "Nacos 配置解析来的资源在宿主配置 infrastructure.console-base-url 时返回"
                        + "**本控制台资源详情深链**（…?resourceKey=…），未配置则如实报 "
                        + "CONSOLE_LINK_UNAVAILABLE——回答「在哪个实例」请用 get 返回的 locations[]"
                        + "（instanceId/instanceName/namespaceId/group/dataId/connectionId））。"
                        + "三个动作都是只读探针：不吃 allow-write、不收 confirm。"
                        + "cloud-detail（只读，2026-11-27）把已入库 TOPIC/消费组/**QUEUE** 资源接到厂商 OpenAPI 实时位点："
                        + "resourceKey 定位云坐标（regionId/instanceId/环境）→ topic-detail/consumer-lag/"
                        + "topics/consumer-groups/**queues**（RabbitMQ 队列；AMQP/TRABBIT 候选）；"
                        + "无云坐标返回 CLOUD_LOCATION_NOT_FOUND 且不发起云调用。"
                        + "hosting（只读，2026-11-27）回答「这个资源在哪个实例」：位置分 direct（真实直连实例）"
                        + "与 configDerived（位置登记在配置中心）；并结合 relatedConnections 给 connections 清单与 "
                        + "verdict=DIRECT|CONNECTED|CONFIG_ONLY|UNKNOWN——CONNECTED 表示由某条连接解析且可达，"
                        + "回答实例要用连接名/连接端点，providerType=NACOS 只是「连接定义登记在配置中心」，"
                        + "不是承载实例。",
                Arrays.asList("search", "get", "hosting", "refresh-single", "refresh-stale", "sources",
                        "refresh-policy",
                        "table-metadata", "table-inspect", "topic-health",
                        "consumer-group-inspect", "table-schema-diff", "database-inspect", "index-inspect",
                        "topic-config", "consumer-group-detail",
                        "index-mapping", "detail-panels", "cloud-detail",
                        "verify", "live-search", "console-link"), false,
                resourceProperties(), resourceOutputSchema());
        register("infra_platform_links",
                "平台链接：公司内部平台的跳转地址与凭据目录。list 只读（支持 keyword/environment/platformGroup"
                        + " 过滤 + 分页 + 排序，返回 records/total/totalReliable 分页形态）；"
                        + "get 只读按 id 单查（返回行字段同 list，秘钥面纪律不变：凭据只有 hasSecret 位）；"
                        + "create/update/delete 为写操作（需 allow-write + infra:resource-locator:config + confirm=true）。"
                        + "秘钥明文不返回。写操作在生产上被硬禁：目标环境或既有行落在生产即拒绝"
                        + "（把生产行改到 qa 也算写生产）。",
                Arrays.asList("list", "get", "create", "update", "delete"), false,
                platformLinkProperties(), platformLinkOutputSchema());
        register("infra_session",
                "当前 MCP 调用主体的身份与权限回显（session，只读）+ 统一基础设施安全审计查询（security-audit，只读："
                        + "需 infra:mcp:overview 权限，汇总 UI 页面操作 / WS / AI-Agent MCP 全通道安全事件与防篡改封签）。"
                        + "2026-11-20 起 session 回显 credentialScope（本 key 的凭据口径，四档 full/"
                        + "endpoint-account/endpoint/meta）：受限档下各工具返回里的凭据坐标字段为 null"
                        + " 是「本 key 无权看」不是「没有」；配置内容（原文/diff/历史）在受限档"
                        + " 无论命名空间一律按生产纪律脱敏（masked=true 如实标注）。",
                Arrays.asList("session", "security-audit"), true, sessionProperties(), sessionOutputSchema());
        register("infra_config_center",
                "服务配置中心：按命名空间/分组浏览 Nacos 配置文件并读取原文。"
                        + "list-namespaces 返回可见命名空间（带 scope=REGISTERED|ALL，"
                        + "让调用方知道看到的是全集还是子集）；list-configs 列出某命名空间下的 Data ID；"
                        + "get-config 读取单份原文（超长会截断并标记 truncated）；"
                        + "get-configs 批量取原文（排障对比 5-10 份配置：dataIds 1~10 条，"
                        + "逐项隔离失败——某条 404/分组白名单拒只落该项 error 短码、绝不整批连坐，"
                        + "errors 字段计失败数；守卫逐项走 get-config 同链路，配额按一次调用计）；"
                        + "diff 跨环境对比两份配置（rightDataId 可空＝按同名/去环境前后缀自动配对；"
                        + "返回 paired=false 表示没配上对——绝不可当成「两边一样」）；"
                        + "diff 可选 ignoreWhitespace/ignoreComments（缺省 false）："
                        + "分别让行首尾空白差异（含 \\t）/行首 # 或 // 注释行（允许前置空白）"
                        + "不算作差异——被消解的行按 unchanged 计数、行文本仍回原文，"
                        + "排障时用于过滤注释漂移只看真实键值差异；"
                        + "diff-group 组级跨环境对比：两侧目录按严格同名 dataId 配对，"
                        + "返回 both/leftOnly/rightOnly 三组清单与计数（各组前 30 条字典序，"
                        + "超出 truncated=true）——双侧都在的**不自动逐份 diff**（N 份原文拉取量"
                        + "不可控），拿到配对清单后用 get-configs + diff 逐份对比；注意 leftOnly/"
                        + "rightOnly 里可能存在单文件 diff 能按「去环境前后缀」自动配上对的文件；"
                        + "search-content 按内容找配置（改了密码/域名，想知道哪些文件里有）："
                        + "候选集=可选 namespaceId（缺省=全部可见命名空间）×可选 group，"
                        + "逐份读原文做大小写不敏感子串匹配，命中只回坐标+行号+前后 40 字符片段"
                        + "（不整份返回原文）；疑似密钥行（key 名或行内含 password/secret/token/"
                        + "tokenKey/apiKey，不区分大小写——jdbc url 内嵌 password= 的行也算）"
                        + "只回坐标不回片段；单次扫描上限 500 份，"
                        + "候选超限如实 truncated 并提示收窄。"
                        + "2026-11-20 起凭据口径纪律：credentialScope 非 full 的 key，"
                        + "get-config/get-configs/diff/get-history 与配置资源的原文出参"
                        + "无论命名空间一律按生产纪律脱敏（masked=true 如实标注）；"
                        + "受限档的凭据坐标字段为 null 是「无权看」不是「没有」（口径见 infra_session）。"
                        + "list-history 列某份配置的变更历史（Nacos v1 history，回 nid/"
                        + "lastModifiedAt/md5/srcUser/srcIp/opType 版本记录，不含原文——"
                        + "操作人三件可空，null=数据面没记录，不伪造占位）；get-history 按 nid 取"
                        + "该版本原文（生产环境同链脱敏）——历史端点在数据面上是否开放"
                        + "不确定：不可用时这两个 action **结构化返回 available:false + "
                        + "code=HISTORY_NOT_AVAILABLE**（不是报错也不是空列表），"
                        + "调用方须如实转述「该数据面不支持历史查询」；"
                        + "list-listeners 查某份配置当前的监听实例（「改了配置哪些实例"
                        + "还没收到」——排障配置推送延迟/漏更：行含 ip/appName/agent/md5/"
                        + "status，客户端 md5 与服务端不一致=该实例还没收到最新配置），"
                        + "监听端点同样不确定：不可用时**结构化返回 available:false + "
                        + "code=LISTENER_NOT_AVAILABLE**（不是报错也不是空列表——空列表会"
                        + "被读成「没有实例在监听」，把推送故障误判成正常）。"
                        + "2026-11-21 起写动作 publish-config 发布一份配置全文："
                        + "需 allow-write + infra:config:write + confirm=true + "
                        + "namespaceId/dataId/content/baseMd5（baseMd5 乐观锁＝get-config/"
                        + "get-configs 回执的 md5 字段——REST 走 ETag 头，MCP 走字段，同值）；"
                        + "远端已被他人修改 → PUBLISH_CONFLICT（-32603 如实带码，"
                        + "语义是「重新 get-config 取新 md5 再试」，不是失败要报告人）；"
                        + "生产命名空间与 public 命名空间在 MCP 面一律硬禁止写入（McpProductionGuard，无视宿主开关）；"
                        + "受限凭据档读到的是打码内容、其 md5 与远端原文必不等 → 发布恒冲突"
                        + "（没看到全文就不该能覆盖写，fail-closed 是设计）；"
                        + "content 绝不进审计留档（argsDigest 整值打码，坐标照记）。"
                        + "2026-11-21 波10 起另一写动作 delete-config 删除一份配置："
                        + "需 allow-write + infra:config:write + confirm=true + "
                        + "namespaceId/dataId/expectedMd5（**MCP 面必传**防误删——REST 面"
                        + "可空是 UI 流程的明知而为，模型调用没有这个语境；取码通道与 publish "
                        + "同源：get-config/get-configs 回执的 md5）；"
                        + "想删的版本已被他人修改 → DELETE_CONFLICT（-32603 如实带码，"
                        + "重取 md5 再试或放弃）；删除后服务端回读校验，没删掉如实 DELETE_REJECTED"
                        + "绝不报成功；生产命名空间默认拒删（PRODUCTION_DELETE_FORBIDDEN -32003，"
                        + "独立开关 allow-delete-production——与发布开关刻意分开：删除不可逆、"
                        + "恢复只能去数据面控制台捞 history）；public 命名空间无条件拒删"
                        + "（删除就是写入，红线一体）。审计 opType=DELETE 与发布分流。"
                        + "2026-11-22 波14 起第三写动作 rollback-config 一键回滚：把历史版本"
                        + " nid 的原文以 CAS 发布为当前内容——需 allow-write + "
                        + "infra:config:write + confirm=true + namespaceId/dataId/nid/"
                        + "expectedMd5（必填，取码通道=get-config 回执的 md5；回滚是覆盖写，"
                        + "没有无锁形态）；守卫链全复用 REST /rollback（public 两道红线/"
                        + "组白名单/生产开关与发布同门 allow-publish-production）；"
                        + "ROLLBACK_CONFLICT=想覆盖的基线已被改，重取 md5 再试（-32603 带码）；"
                        + "内容源在服务端直达数据面 history，不回显不往返；审计 opType=ROLLBACK。"
                        + "同批两个只读 action：publish-audit 按坐标（namespaceId/group/dataId"
                        + " 均可选）查发布审计流水（时间倒序，行含 atEpochMs/operator/success/"
                        + "reasonCode/opType——PUBLISH/DELETE/ROLLBACK，contentMd5 只是摘要、"
                        + "绝无原文；宿主无内置审计表时结构化 available:false，与「没有流水」"
                        + "区分）；referencing-resources 反查「这份配置被哪些资源位置引用」"
                        + "（dataId 精确匹配，limit 默认 20 上限 50；key 无资源读权限"
                        + "infra:resource-locator:view 时 accessible=false 诚实降级——"
                        + "「看不了资源目录」≠「没有引用」）；"
                        + "namespace-drift（只读）跨命名空间配置漂移扫描：传 leftNamespaceId + rightNamespaceId（可选 group/keyword/limit≤200），"
                        + "并行拉取两侧目录按存在性与 MD5 比对输出 onlyInLeft/onlyInRight/contentChanged/identicalCount/truncated，零明文凭据。"
                        + "其余十四个 action 只读。",
                Arrays.asList("list-namespaces", "list-groups", "list-configs", "get-config",
                        "get-configs", "diff", "diff-group", "search-content",
                        "list-history", "get-history", "list-listeners", "publish-config",
                        "delete-config", "rollback-config", "publish-audit",
                        "referencing-resources", "namespace-drift"),
                false,
                configCenterProperties(), configCenterOutputSchema());
        /*
         * 2026-11-19 P0：REST /api/infrastructure/search（命令面板）的 MCP 暴露。
         * 为什么值得单独一个工具：跨中心定位对象时，外部 agent 只能
         * infra_connections + infra_platform_links 各查一次再自己对齐关键词口径；
         * 统一搜索一张投影表一次出全（title 精确档 + search_text 分词档双路召回）。
         * 2026-11-22 RESOURCE/SOURCE 行级判据接线：此前 MCP 面刻意 fail-closed 丢弃
         * 这两类行（判据链需要把 key 权限串推导成 AccessScope，见 invoker 接线注释）；
         * 现按与 REST 面同源的授权 source_key 集下推放行——授权外来源的行不出现，
         * 判据不可得时两组仍整段不出现（fail-closed 不放大），深度资源检索仍用
         * infra_resources.search。
         */
        register("infra_unified_search",
                "统一搜索：一次输入同时检索连接目录、配置坐标、平台链接、资源与来源，"
                        + "按 objectType 分组、"
                        + "以 {groups:[...],count:N} 对象信封返回（2026-11-20 起信封化，"
                        + "count=groups 内条目总数；search，只读；title 精确匹配置顶，"
                        + "search_text 分词模糊召回）。"
                        + "门禁是 infra:connection:view / infra:config:view / "
                        + "infra:resource-locator:view 任一（2026-11-21 起补第三权："
                        + "config-only 用户同权放行），"
                        + "结果再按本 key 的权限裁剪分组：只有连接权看不到 PLATFORM_LINK 分组，"
                        + "只有配置权看不到 CONNECTION/PLATFORM_LINK，"
                        + "无资源定位权看不到 RESOURCE/SOURCE 分组——"
                        + "空结果可能是「无命中」也可能是「无对应域查看权」，先 infra_session 自检。"
                        + "RESOURCE/SOURCE 分组行级授权（2026-11-22 起）：持资源定位权的 key "
                        + "也只看到授权来源内的行（授权外 sourceKey 的行不出现；行级判据不可得时"
                        + "该两组整段不出现，fail-closed 而非放行）。"
                        + "找库/表/Topic 的深度检索与过滤仍请用 infra_resources.search。"
                        + "CONFIG 走活桥（2026-11-21 起）："
                        + "配置坐标不进投影表，命中时实时查配置中心目录（仅坐标不触内容——"
                        + "title=dataId、subtitle=namespaceId/group；命中顺序=命名空间登记序，"
                        + "无相关性信号；活桥命中上限 20 条，翻尽该组为空≠全局翻尽）。"
                        + "q 空白/超长返回 {groups:[],count:0} 而非报错"
                        + "（与命令面板一致）；"
                        + "limit 收敛到 [1,20]；offset 翻页（默认 0，offset+limit≤200）。",
                Arrays.asList("search"), true, unifiedSearchProperties(), unifiedSearchOutputSchema());
        /*
         * 2026-11-19 刀3：面向 ADMIN key 的审计查询工具（与 REST /keys/calls 同源语义）。
         * 为什么值得 MCP 化：外部 agent 排障「某把 key 最近都在调什么/为什么 429」时，
         * 只有 ADMIN 持有者能自查——REST 面板要登录态，MCP key 天然就是这条链的身份。
         * 权限门是双保险：tools/list 列表层按 ADMIN 角色收窄（非 ADMIN 看不到这个工具，
         * 不会「看到一个调不动的工具然后每次撞 403」——与白名单收窄同一条判例）；
         * 执行层 invoker 再判一次（防白名单显式加了工具名、或列表层被绕过的路径）。
         * 2026-11-20 起不再纯只读：keys-rotate / keys-revoke 是写动作（confirm 显式确认），
         * 工具整体 readOnly=false（协议 annotations 如实报 destructiveHint）。
         */
        register("infra_mcp_admin",
                "MCP 运营审计与密钥台账（仅 ADMIN 角色 key 可见可调）：calls 查询调用留档"
                        + "（method/tool/IP/UA/HTTP/requestId/时刻/耗时/ok，2026-11-20 起每行"
                        + "另带 argsDigest=本次 tools/call 的参数留档 JSON——敏感键（password/"
                        + "secret/token/apikey/authorization，不区分大小写与分隔符）已整值打码为 ***、"
                        + "超长截断到 512 字符带 …(truncated) 尾标；升级前的存量留档与非 tools/call "
                        + "调用该列为 null——null 是「没记」，不是「空参数」），与 REST 面板"
                        + " /api/infrastructure/mcp/keys/calls 同源同语义（同一份 McpCallFilter 筛选、"
                        + "同一份越权判定，不复制第二套口径）。window/status 取值与面板下拉框"
                        + "逐字一致；limit 默认 20、上限 200（比面板的 2000 收紧：模型一页消费不了更多，"
                        + "超限直接报错而不是静默收敛——审计导出是典型滥用面）；offset 翻页（跳过最近 N 条）。"
                        + "call-stats 返回同一筛选口径下的三份聚合（byKey 调用量倒序 / byTool 最大耗时倒序 / "
                        + "byHour UTC 小时升序——与 REST 面板同一份 summarizeBy* 计算），参数只收五个筛选位"
                        + "（keyId/window/status/minMs/keyword）；聚合按窗口内口径（覆盖最近最多 2000 条留档，"
                        + "rows/truncated 如实标明覆盖范围），要逐条翻留档用 calls。"
                + "keys-list 分页查看密钥台账（redacted：永不含明文/哈希；keyword 匹配"
                + " name/owner/prefix；每行含 credentialScope 口径与 allowedTools/permissions 边界，"
                + "2026-11-21 起另回显 fieldAllowlist（字段白名单）与 namespaces"
                + "（命名空间作用域）——凭据策略三件套在同一行可查，空=不限制）；"
                        + "keys-get 按 keyId 单查；keys-rotate 轮换（写：confirm=true；新明文 secret "
                        + "只随本次响应出现一次，旧明文立即失效）；keys-revoke 撤销（写：confirm=true，"
                        + "不可逆）。三个按 keyId 的动作与 REST /keys 同一条 McpKeyService 链。",
                Arrays.asList("calls", "call-stats", "keys-list", "keys-get", "keys-rotate", "keys-revoke"),
                false, mcpAdminProperties(), mcpAdminOutputSchema(), true);
    }

    /**
     * 审计查询与密钥台账的参数集（与 REST /keys 的查询参数同名同义）。
     * 前五个筛选位 calls / call-stats 共用；limit/offset 只属于 calls
     * （call-stats 不翻页——聚合窗口由服务端取最宽，见 invoker 的 ADMIN_STATS_WINDOW）；
     * pageNum/pageSize 属于 keys-list；confirm 属于 keys-rotate / keys-revoke。
     */
    private static Map<String, Object> mcpAdminProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("keyId", property("string",
                "按 key 记录 id 过滤（calls/call-stats 可空=全部；keys-get/keys-rotate/keys-revoke 必填）"));
        properties.put("window", property("string",
                "时间窗：all|1h|24h|7d（与面板下拉框逐字一致，默认 all）"));
        properties.put("status", property("string", "状态过滤：ok|fail|all（默认 all）"));
        properties.put("minMs", property("integer", "耗时下限毫秒（只看慢调用；≤0 或缺省 = 不过滤）"));
        properties.put("keyword", property("string",
                "关键字子串匹配：tool/method/ip/remoteIp/requestId/keyName 六路（与面板一致）；keys-list 里匹配 name/owner/prefix"));
        properties.put("limit", property("integer", "本页条数（仅 calls），默认 20，上限 200"));
        properties.put("offset", property("integer", "跳过最近 N 条（仅 calls，翻页），默认 0，≥0"));
        // 2026-11-20：keys-list 的分页（与 calls 的 limit/offset 不同名——它是 key 台账的
        // 过滤分页，与 REST /keys 的 list 形态对齐，不与审计留档混用一套参数名）。
        properties.put("pageNum", property("integer",
                "页码，从 1 开始（仅 keys-list）"));
        properties.put("pageSize", property("integer",
                "每页条数（仅 keys-list），默认 20，上限 200"));
        properties.put("confirm", booleanProperty(
                "写动作显式确认（仅 keys-rotate / keys-revoke：必须 true）"));
        return properties;
    }

    /**
     * 审计查询与密钥台账的返回形状（calls=records + total + 翻页/来源诚实位；
     * call-stats=三份聚合；keys-*=台账分页/单查/轮换/撤销回执，按 action 六选一）。
     *
     * <p>calls 行字段与 REST 的 calls 行同源（McpCallAudit#toMap）——方法/工具/IP/UA/
     * HTTP/requestId/时刻(at)/耗时(ms)/ok，外加 keyId/keyName/billable。calls 刻意不带
     * byKey/byTool/byHour 聚合：让模型对分页 records 自算聚合会与窗口口径漂移，
     * 聚合单独收在 call-stats action（同一份 McpKeyService#calls 服务端计算，零第二套口径），
     * 各自的 outputSchema 也按 action 分开声明，互不翻倍。
     */
    private static Map<String, Object> mcpAdminOutputSchema() {
        Map<String, Object> rowProperties = new LinkedHashMap<String, Object>();
        rowProperties.put("method", property("string", "JSON-RPC 方法名（tools/call / initialize …）"));
        rowProperties.put("tool", property("string", "工具名（非工具调用回填 method）"));
        rowProperties.put("at", integerProperty("发生时刻 epoch 毫秒（UTC）"));
        rowProperties.put("ok", booleanProperty("调用是否成功"));
        rowProperties.put("ms", integerProperty("耗时毫秒"));
        rowProperties.put("billable", booleanProperty("是否计入配额（tools/call 与 resources/read）"));
        rowProperties.put("requestId", property("string", "请求 id（与响应头 X-Request-Id 同源）"));
        rowProperties.put("ip", property("string", "客户端 IP（X-Forwarded-For 首跳）"));
        rowProperties.put("remoteIp", property("string", "直连对端地址"));
        rowProperties.put("ua", property("string", "User-Agent"));
        rowProperties.put("http", property("string", "HTTP 方法与路径（如 POST /mcp）"));
        rowProperties.put("origin", property("string", "Origin 头（可空）"));
        rowProperties.put("transport", property("string", "传输形态（streamable-http）"));
        rowProperties.put("keyId", property("string", "store key 主键（无 key 归属的调用为 null）"));
        rowProperties.put("keyName", property("string", "key 名称（可空）"));
        rowProperties.put("argsDigest", property("string",
                "本次 tools/call 的参数留档 JSON（敏感键值已打码 ***、超长截断到 512 字符带尾标）；"
                        + "存量留档与非 tools/call 调用为 null——null 是「没记」，不是「空参数」"));
        Map<String, Object> callsProperties = new LinkedHashMap<String, Object>();
        callsProperties.put("records", arrayOfObjects(rowProperties, "一条调用留档",
                "action=calls：当前页留档行（按时间倒序）"));
        callsProperties.put("total", integerProperty("本页条数（窗口口径；筛选后条数变少不代表账本到头，看 truncated）"));
        callsProperties.put("truncated", booleanProperty("取满 limit 即 true——「可能还有更多」"));
        callsProperties.put("limit", integerProperty("生效的本页条数"));
        callsProperties.put("offset", integerProperty("生效的跳过条数"));
        callsProperties.put("source", property("string", "审计存储来源（persistent / memory）"));
        callsProperties.put("durable", booleanProperty("审计是否跨重启（memory 档为 false）"));
        Map<String, Object> calls = objectSchema(callsProperties, "action=calls：调用留档分页查询结果");
        // call-stats：三份聚合行与 McpKeyService#summarizeBy* 的输出键逐字同源
        //（keyId/keyName/count/failed/avgMs/maxMs 等六键，排序口径见各 description）。
        Map<String, Object> byKeyRow = new LinkedHashMap<String, Object>();
        byKeyRow.put("keyId", property("string", "store key 主键（无 key 归属的调用为 null）"));
        byKeyRow.put("keyName", property("string", "key 名称（可空）"));
        byKeyRow.put("count", integerProperty("调用次数"));
        byKeyRow.put("failed", integerProperty("失败次数"));
        byKeyRow.put("avgMs", integerProperty("平均耗时毫秒"));
        byKeyRow.put("maxMs", integerProperty("最大耗时毫秒"));
        Map<String, Object> byToolRow = new LinkedHashMap<String, Object>();
        byToolRow.put("tool", property("string", "工具名（unknown=无工具归属的调用）"));
        byToolRow.put("method", property("string", "JSON-RPC 方法名"));
        byToolRow.put("count", integerProperty("调用次数"));
        byToolRow.put("failed", integerProperty("失败次数"));
        byToolRow.put("avgMs", integerProperty("平均耗时毫秒"));
        byToolRow.put("maxMs", integerProperty("最大耗时毫秒"));
        Map<String, Object> byHourRow = new LinkedHashMap<String, Object>();
        byHourRow.put("hour", integerProperty("UTC 整点桶起点 epoch 毫秒（只列出现过的小时，不补空柱）"));
        byHourRow.put("count", integerProperty("调用次数"));
        byHourRow.put("failed", integerProperty("失败次数"));
        byHourRow.put("avgMs", integerProperty("平均耗时毫秒"));
        byHourRow.put("maxMs", integerProperty("最大耗时毫秒"));
        Map<String, Object> statsProperties = new LinkedHashMap<String, Object>();
        statsProperties.put("byKey", arrayOfObjects(byKeyRow, "按 key 聚合行",
                "按 key 的调用量/失败/耗时聚合（调用量倒序——先看谁在打最多）"));
        statsProperties.put("byTool", arrayOfObjects(byToolRow, "按工具聚合行",
                "按工具的调用量/失败/耗时聚合（最大耗时倒序——先看哪个最慢）"));
        statsProperties.put("byHour", arrayOfObjects(byHourRow, "按小时聚合行",
                "按 UTC 小时的调用量/失败/耗时聚合（小时升序——读时间走向）"));
        statsProperties.put("scope", property("string",
                "聚合口径：window=只统计窗口内留档行（不是全量账本）"));
        statsProperties.put("rows", integerProperty("聚合覆盖的留档行数（窗口内）"));
        statsProperties.put("truncated", booleanProperty("窗口取满即 true——更早的历史不在本次聚合里"));
        statsProperties.put("source", property("string", "审计存储来源（persistent / memory）"));
        statsProperties.put("durable", booleanProperty("审计是否跨重启（memory 档为 false）"));
        Map<String, Object> stats = objectSchema(statsProperties,
                "action=call-stats：byKey/byTool/byHour 三份聚合（与 REST 面板同一份服务端计算）");
        // 2026-11-20：keys-* 四支。台账行是 McpKeyRecord#redacted 的白名单视图（几十键、
        // 演进快），按「宁粗勿假」用 opaque object，只把 credentialScope 单列点出——
        // 它是本批新增的口径位，调用方要能在行里直接找到。
        Map<String, Object> keyRow = new LinkedHashMap<String, Object>();
        keyRow.put("id", property("string", "key 记录 id（keys-get/keys-rotate/keys-revoke 的 keyId）"));
        keyRow.put("credentialScope", property("string",
                "凭据口径：full / endpoint-account / endpoint / meta（控制该 key 在 MCP 连接面"
                        + "能看到的凭据坐标，null/存量一律 full）；行内另回显 fieldAllowlist"
                        + "（字段级白名单，空=不限制）与 namespaces（命名空间作用域，空=不限制）"
                        + "——同一策略三件套，只收不放（allowlist 永不比所在档更宽）"));
        Map<String, Object> keysListProperties = new LinkedHashMap<String, Object>();
        keysListProperties.put("records", arrayOfObjects(keyRow, "密钥台账行（redacted 白名单视图）",
                "action=keys-list：当前页台账（keyword 过滤 name/owner/prefix 后分页）"));
        keysListProperties.put("total", integerProperty("过滤命中总数（分页前口径）"));
        keysListProperties.put("pageNum", integerProperty("生效页码"));
        keysListProperties.put("pageSize", integerProperty("生效页大小"));
        Map<String, Object> keysList = objectSchema(keysListProperties,
                "action=keys-list：密钥台账分页（与 REST GET /keys 同一条链，永不回显明文/哈希）");
        Map<String, Object> keyDetailProperties = new LinkedHashMap<String, Object>();
        keyDetailProperties.put("key", objectSchema(keyRow,
                "action=keys-get：按 keyId 单查的 redacted 视图（行字段同 keys-list）"));
        Map<String, Object> keyDetail = objectSchema(keyDetailProperties, "action=keys-get：单条密钥台账");
        Map<String, Object> rotateProperties = new LinkedHashMap<String, Object>();
        rotateProperties.put("secret", property("string",
                "轮换后的完整明文——只随本次响应出现一次，调用方必须当场交付给使用者，不落日志"));
        rotateProperties.put("key", objectSchema(keyRow,
                "action=keys-rotate：轮换后的台账行（redacted；旧明文已立即失效——认证只认哈希）"));
        Map<String, Object> rotate = objectSchema(rotateProperties,
                "action=keys-rotate：轮换结果（明文一次性回显；需 confirm=true）");
        Map<String, Object> revokeProperties = new LinkedHashMap<String, Object>();
        revokeProperties.put("key", objectSchema(keyRow,
                "action=keys-revoke：撤销后的台账行（enabled=false、含 revokedAt；不可逆）"));
        Map<String, Object> revoke = objectSchema(revokeProperties, "action=keys-revoke：撤销回执");
        List<Map<String, Object>> variants = new ArrayList<Map<String, Object>>();
        variants.add(calls);
        variants.add(stats);
        variants.add(keysList);
        variants.add(keyDetail);
        variants.add(rotate);
        variants.add(revoke);
        return oneOfSchema(variants, "按 action 六选一（calls/call-stats/keys-list/keys-get 只读；keys-rotate/keys-revoke 写、需 confirm）");
    }

    /** 统一搜索的参数集（与 REST 端点 q/limit 同名同义；offset 是 MCP 侧翻页扩展）。 */
    private static Map<String, Object> unifiedSearchProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("q", property("string", "检索关键词（必填；空白/超长返回空分组而非报错）"));
        properties.put("limit", property("integer", "条目总数上限，默认 8，上限 20"));
        // 2026-11-19：offset 翻页——语义为先按既有全序取满 offset+limit 窗口再切片；
        // 窗口上限 200，本页条目数 < limit 即翻完。
        properties.put("offset", property("integer",
                "跳过前 N 条（翻页），默认 0，≥0；offset+limit ≤ 200；越过命中数返回空分组"));
        return properties;
    }

    /**
     * 平台链接各 action 的参数并集（2026-11-19 P1；2026-11-20 补齐写动作字段）。
     * schema 是全动作并集的扁平表（additionalProperties:true），create/update 与 list
     * 的同名字段（environment/platformGroup）只登记一次——描述按 list 的过滤语义写，
     * 其余写动作专属字段（id/url/confirm 等）按赋值/确认语义登记；
     * KNOWN_ARGUMENTS 按动作收窄才是真正的校验面。
     */
    private static Map<String, Object> platformLinkProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("keyword", property("string",
                "关键词子串过滤：linkName/platformGroup/url 三路、大小写不敏感（仅 list；空=不过滤）"));
        properties.put("environment", property("string",
                "环境精确过滤，大小写敏感（仅 list；空=不过滤；create/update 为赋值语义）"));
        properties.put("platformGroup", property("string",
                "平台分组精确过滤，大小写敏感（仅 list；空=不过滤；create/update 为赋值语义）"));
        properties.put("pageNum", property("integer", "页码，从 1 开始（仅 list）"));
        properties.put("pageSize", property("integer", "每页条数，默认 20，上限 200（仅 list）"));
        properties.put("sortBy", property("string",
                "排序字段：linkName/platformGroup/environment/sortNo（仅 list；非法值报错带合法值全集）"));
        properties.put("sortOrder", property("string", "排序方向：asc|desc（仅 list）"));
        // 2026-11-20 契约补齐：create/update/delete 的专属参数此前只在 KNOWN_ARGUMENTS
        // 白名单里、inputSchema 未声明——调用方按 schema 填参时根本看不到这些字段。
        // password 只作入参声明，返回面结构性不含凭据（platformLinkRowProperties 只有 hasSecret 位）。
        properties.put("id", integerProperty("记录 id（get / update / delete 必填）"));
        properties.put("linkName", property("string", "链接名（create/update 赋值）"));
        properties.put("url", property("string", "跳转地址（create/update 赋值）"));
        properties.put("account", property("string", "账号（create/update 赋值，可空）"));
        properties.put("password", property("string",
                "凭据（create/update 赋值，可空；只写不读——返回面只有 hasSecret 位）"));
        properties.put("remark", property("string", "备注（create/update 赋值，可空）"));
        properties.put("sortNo", integerProperty("排序号（create/update 赋值，可空，缺省 0）"));
        properties.put("confirm", booleanProperty("写动作显式确认（create/update/delete 必须 true）"));
        return properties;
    }

    /** 服务配置中心各 action 的参数集。 */
    private static Map<String, Object> configCenterProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("namespaceId", property("string", "命名空间 ID（list-configs / get-config / list-history / get-history / publish-config / delete-config / rollback-config 必填；search-content / publish-audit / referencing-resources 可选=缺省不限命名空间）"));
        properties.put("group", property("string", "分组名，可空表示不限（search-content / publish-audit / referencing-resources / namespace-drift 里是收窄范围的过滤；list-history / get-history 里是定位配置的坐标之一）"));
        properties.put("dataId", property("string", "Data ID（get-config / list-history / get-history / publish-config / delete-config / rollback-config / referencing-resources 必填；publish-audit 可选=精确过滤）"));
        // 2026-11-19 刀2：批量取原文（get-configs 必填，1~10 条，逐项隔离失败）。
        properties.put("dataIds", arrayOfStrings("Data ID 数组（get-configs 必填，1~10 条；逐项隔离失败，某条读不到只落该项 error）"));
        properties.put("keyword", property("string", "子串过滤：list-configs / namespace-drift 过滤 Data ID，list-groups 过滤分组名；search-content 里匹配配置原文（大小写不敏感）"));
        properties.put("pageNum", property("integer", "页码，默认 1（list-configs / list-history / publish-audit）"));
        properties.put("pageSize", property("integer", "每页条数：list-configs 默认 50、上限 200；list-history 默认 10、上限 100；search-content 默认 20、上限 50；publish-audit 默认 10、上限 100（超限 -32602）"));
        // 2026-11-20：配置历史——nid 是历史版本记录的主键（list-history 的 records 里带回）。
        properties.put("nid", integerProperty("历史版本记录 id（get-history / rollback-config 必填；来自 list-history 返回的 records[].nid——rollback-config 把该版本原文滚回当前）"));
        properties.put("leftNamespaceId", property("string", "对比左侧命名空间 ID（diff / diff-group / namespace-drift 必填）"));
        properties.put("leftGroup", property("string", "对比左侧分组：diff 可空；diff-group 必填"));
        properties.put("leftDataId", property("string", "对比左侧 Data ID（diff 必填）"));
        properties.put("rightNamespaceId", property("string", "对比右侧命名空间 ID（diff / diff-group / namespace-drift 必填）"));
        properties.put("rightGroup", property("string", "对比右侧分组：diff 可空；diff-group 必填"));
        properties.put("rightDataId", property("string", "对比右侧 Data ID；为空则自动配对"));
        // 2026-11-21 R149：diff 的「不算差异」开关（与 REST /diff 同名同义，缺省 false）。
        properties.put("ignoreWhitespace", booleanProperty(
                "diff 可选，默认 false：行首尾空白（含 \\t）差异不算差异——被消解的行按 unchanged 计数，行文本仍回原文"));
        properties.put("ignoreComments", booleanProperty(
                "diff 可选，默认 false：行首 # 或 // 起头（允许前置空白）的注释行不算差异——两侧注释文案漂移不进 +/- 列表"));
        // 2026-11-21 配置写路径（publish-config）：content/baseMd5/confirm 三个写动作专属参数。
        // content 只作入参声明（全文进、回执只回坐标+新 md5，绝不回显原文）。
        properties.put("content", property("string",
                "要发布的配置全文（仅 publish-config 必填）——发布的就是全文不是增量补丁；"
                        + "绝不进审计留档（argsDigest 整值打码）"));
        properties.put("baseMd5", property("string",
                "乐观锁前置条件 MD5（仅 publish-config 必填）——来自 get-config/get-configs 回执的 "
                + "md5 字段（REST 面等价物是 GET /config 的 ETag 头，同值）；"
                + "远端已被他人修改 → PUBLISH_CONFLICT，重新取 md5 再试"));
        // 2026-11-22 灰度发布（betaIps 全链）：可选灰度 IP 列表（与 REST POST /publish 的
        // body 字段同名同义）。空=正式发布；守卫链对灰度同样生效（灰度也是写）。
        properties.put("betaIps", property("string",
                "灰度发布 IP 列表（仅 publish-config 可选）——逗号分隔的 IPv4 点分形态，"
                        + "非空条目，上限 20 条；缺省=正式发布。灰度只对列表内 IP 的客户端生效，"
                        + "正式内容不动；守卫（public 红线/生产开关）对灰度同样生效，"
                        + "审计 reason_code 落 PUBLISH_BETA"));
        // 2026-11-21 波10 DELETE 链：delete-config 的乐观锁码（与 baseMd5 同来源同算法，
        // 不同名——语义是「想删的这个版本的码」，不是「编辑基线的码」）。
        properties.put("expectedMd5", property("string",
                "删除/回滚的乐观锁前置条件 MD5（delete-config 与 rollback-config 均必填——"
                        + "MCP 面刻意必传防误删/防盲滚）——想删/想覆盖基线的那个版本的"
                        + "当前内容 MD5，来自 get-config/get-configs 回执的 md5 字段；"
                        + "远端已被他人修改 → DELETE_CONFLICT / ROLLBACK_CONFLICT，重取 md5 再试"));
        properties.put("confirm", booleanProperty(
                "写动作显式确认（仅 publish-config / delete-config / rollback-config：必须 true）"));
        // 2026-11-22 波14 W-J3：referencing-resources（上限 50）与 namespace-drift（上限 200）的返回条数上限。
        properties.put("limit", integerProperty(
                "返回条数上限：referencing-resources 默认 20、上限 50；namespace-drift 默认 100、上限 200"
                        + "（超限 -32602 而非收敛——收敛等于把模型要的页换成另一页）"));
        return properties;
    }

    private void register(String name, String description, List<String> actions,
                          boolean readOnly, Map<String, Object> extraProperties,
                          Map<String, Object> outputSchema) {
        register(name, description, actions, readOnly, extraProperties, outputSchema, false);
    }

    private void register(String name, String description, List<String> actions,
                          boolean readOnly, Map<String, Object> extraProperties,
                          Map<String, Object> outputSchema, boolean adminOnly) {
        tools.put(name, new McpToolDefinition(name, description,
                new LinkedHashSet<String>(actions), readOnly, schema(actions, extraProperties),
                outputSchema, adminOnly));
    }

    /**
     * 按调用主体收窄后的工具描述符：**工具白名单 + ADMIN 角色**两个维度在同一处判定，
     * {@code tools/list}（{@code McpJsonRpcHandler#visibleTools}）与服务卡
     * （{@code McpServerCard#tools}）共用本方法——两处各写一份过滤清单必然漂移。
     *
     * <p>ADMIN 角色推导用 {@link McpKeyRole#of}（权限串 → 角色，本仓唯一角色来源），
     * store key 与 yml bootstrap key 同一判定：签发时给了 {@code infra:mcp:key:manage-all}
     * 的 key 才看得到/调得动 infra_mcp_admin。principal 为 null（匿名发现）时
     * adminOnly 工具一律不可见。
     */
    public List<Map<String, Object>> descriptorsVisibleTo(McpPrincipal principal) {
        List<Map<String, Object>> visible = new ArrayList<Map<String, Object>>();
        for (McpToolDefinition definition : tools.values()) {
            if (!visibleTo(definition, principal)) {
                continue;
            }
            if (principal != null && !principal.getAllowedTools().isEmpty()
                    && !principal.allowsTool(definition.getName())) {
                continue;
            }
            visible.add(definition.toDescriptor());
        }
        return visible;
    }

    /** adminOnly 工具只对 ADMIN 角色 key 可见（判定依据见 {@link #descriptorsVisibleTo}）。 */
    static boolean visibleTo(McpToolDefinition definition, McpPrincipal principal) {
        if (!definition.isAdminOnly()) {
            return true;
        }
        return principal != null
                && McpKeyRole.of(principal.getPermissions()) == McpKeyRole.ADMIN;
    }

    static Map<String, Object> schema(List<String> actions, Map<String, Object> extraProperties) {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        Map<String, Object> actionProp = new LinkedHashMap<String, Object>();
        actionProp.put("type", "string");
        actionProp.put("enum", actions);
        actionProp.put("description", "动作");
        properties.put("action", actionProp);
        properties.putAll(extraProperties);
        Map<String, Object> inputSchema = new LinkedHashMap<String, Object>();
        inputSchema.put("type", "object");
        inputSchema.put("properties", properties);
        inputSchema.put("required", Collections.singletonList("action"));
        inputSchema.put("additionalProperties", true);
        return inputSchema;
    }

    private static Map<String, Object> connectionProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("keyword", property("string", "连接名/实例坐标/Data ID 关键词"));
        properties.put("pageNum", property("integer", "页码，从 1 开始"));
        properties.put("pageSize", property("integer", "每页条数（默认 20）"));
        properties.put("sortBy", property("string", "排序字段（name/verifiedAt/latency）"));
        properties.put("sortOrder", property("string", "asc|desc"));
        // 2026-11-19 R34：AI 排障「只看 DEGRADED 的连接」需要按健康结论过滤（仅 list）。
        properties.put("healthState", property("string", "健康状态过滤（HEALTHY/DEGRADED/BLOCKED/UNKNOWN，仅 list）"));
        properties.put("environments", arrayOfStrings("环境过滤"));
        properties.put("productTypes", arrayOfStrings("产品类型过滤"));
        // 2026-11-19 刀1：游标续页（仅 list，与 pageNum 互斥）。
        properties.put("cursor", property("string",
                "续页游标＝上一响应 nextCursor 的原值（与 pageNum 互斥；带 sortBy 用游标是真键分页，默认序只是尽力防重）"));
        // 2026-11-20 契约补齐：confirm（refresh 的写确认）与 connectionId
        //（verification-history 的必填参数）此前只在 KNOWN_ARGUMENTS 白名单里，
        // inputSchema 没有声明——schema 是调用方填参的第一现场，缺声明的参数
        // 只能靠猜（四同步的 schema 半边）。
        properties.put("confirm", booleanProperty("写动作显式确认（仅 refresh：必须 true）"));
        properties.put("connectionId", property("string",
                "连接 id（get / related / verify / connection-impact / verification-history 必填；redis-key-probe 可省略并用 environment/keyword 定位）"));
        // 2026-11-27 云 OpenAPI 兜底（cloud-api）参数
        properties.put("operation", property("string",
                "cloud-api 操作：availability|instances|topics|consumer-groups|topic-detail|consumer-detail|consumer-lag|queues|virtual-hosts|consumers|deployments|jobs|deployment-detail|job-detail|queue-metrics|consumer-connections|consumer-client-topics"));
        properties.put("provider", property("string", "cloud-api 提供商：aliyun|tencent"));
        properties.put("product", property("string", "cloud-api 产品：ROCKETMQ5|ONS|AMQP|ALIKAFKA|VERVERICA|TROCKET|CKAFKA|TRABBIT"));
        properties.put("workspace", property("string", "Ververica 工作空间名（VERVERICA 的 deployments/jobs/详情必填）"));
        properties.put("namespace", property("string", "Ververica 项目空间（VERVERICA 必填；官方 API 要求）"));
        properties.put("deploymentId", property("string", "Ververica Deployment id（deployment-detail 必填；jobs 可选过滤）"));
        properties.put("jobId", property("string", "Ververica Job id（job-detail 必填）"));
        properties.put("topic", property("string", "Topic 名称（ONS/ALIKAFKA 的 topics 过滤或 topic-detail 必填）"));
        properties.put("groupId", property("string", "消费组 id 过滤（ONS/ALIKAFKA 的 consumer-groups 可选）"));
        properties.put("region", property("string", "云地域，如 cn-shanghai / ap-shanghai（cloud-api 必填）"));
        properties.put("instanceId", property("string", "云实例 id（cloud-api 部分操作必填）"));
        properties.put("virtualHost", property("string", "AMQP 虚拟主机（queues / queue-metrics 可选，缺省 /）"));
        properties.put("limit", property("integer", "每页条数（cloud-api，默认 20，上限 200）"));
        properties.put("offset", property("integer", "偏移（cloud-api，默认 0）"));
        properties.put("environment", property("string", "凭据域选择：prod/prd→prod，其余→test"));
        // 2026-11-25：related 回包上限（不设上限时单条大库连接可回 273MB + 远超 2s）
        properties.put("limit", property("integer",
                "related 回包资源行上限，默认 200、最大 500（超限截断并回 resourcesTruncated=true）"));
        // 2026-11-25：census 行数上限（默认 500，最大 2000；超限 summary.truncated=true）。
        properties.put("maxConnections", property("integer",
                "census 扫描的连接条数上限，默认 500、最大 2000（超限时 summary.truncated=true）"));
        // 2026-11-25 2.0.158：census 新鲜度窗口（行内 scan.fresh 的判定阈值）。
        properties.put("freshnessWindowSeconds", property("integer",
                "census 元数据新鲜度窗口秒数：scan.fresh = 最近成功且年龄 ≤ 该值（默认 1800，范围 60–86400）"));
        // 2026-11-21 波9：redis-key-probe 的单 key 探活参数（与 REST body 的 key 同名同义；
        // 只读命令 EXISTS/TYPE/TTL，测试环境限定由 service 承担——prod 连接返回 POLICY_BLOCKED）。
        properties.put("key", property("string",
                "要探活的 Redis key（仅 redis-key-probe 必填，≤512 字符）：EXISTS/TYPE/TTL 单键只读探活，"
                        + "绝不发 KEYS/SCAN 等枚举命令"));
        // 2026-11-24：dbx-config 的生产行授权令牌（控制台签发，audience=mcp，120s 一次性）。
        // 不带它时只导出测试域行，载荷里 omittedProduction 如实写明省略了多少生产行。
        properties.put("exportToken", property("string",
                "生产导出授权令牌（仅 dbx-config）：超级管理员在控制台签发的一次性 token（120s），"
                        + "不带则只导出测试域连接"));
        properties.put("encryptForKeyId", property("string",
                "授权伙伴机器 RSA 公钥 id（仅 dbx-config 可选）：传入后载荷用 RSA-OAEP-256 + AES-256-GCM 混合加密返回，"
                        + "仅持对应私钥的授权机器可解开；未注册 keyId fail-closed 拒绝，绝不降级返回明文"));
        properties.put("includeConfigRefs", booleanProperty(
                "是否反查引用该连接的业务 Nacos DataId（仅 connection-impact 可选，默认 true；严格 1,500ms 预算内脱敏扫描）"));
        return properties;
    }

    private static Map<String, Object> resourceProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("keyword", property("string", "资源名/表名/关键字（BM25）"));
        properties.put("matchMode", property("string", "匹配模式（枚举名）"));
        properties.put("parentPath", property("string", "父级路径精确过滤（库包含表）"));
        properties.put("environments", arrayOfStrings("环境过滤"));
        properties.put("productTypes", arrayOfStrings("产品类型枚举名数组"));
        properties.put("resourceTypes", arrayOfStrings("资源类型枚举名数组"));
        properties.put("structureStatuses", arrayOfStrings("结构状态枚举名数组"));
        // 2026-11-21 波9 W-J3：位置健康过滤（仅 search）——值域与连接 healthState 同集
        // （大写四态 HEALTHY/DEGRADED/BLOCKED/UNKNOWN），但语义是「资源组任一位置的
        // 连接健康态」（组内任一位置命中即入选），不是资源结构状态。
        properties.put("locationHealth", arrayOfStrings(
                "位置健康过滤（仅 search）：HEALTHY/DEGRADED/BLOCKED/UNKNOWN（单值或数组，"
                        + "大写归一；语义=资源组任一位置的连接健康态命中即入选）"));
        properties.put("pageNum", property("integer", "页码，从 1 开始"));
        properties.put("pageSize", property("integer", "每页条数（默认 20）"));
        // 2026-11-19：与 REST 侧排序能力同源（服务端 resourceOrderByOf 白名单）。
        // 与连接/平台链接的 sortBy 是不同集合，跨工具带值会被 -32602 拒下。
        properties.put("sortBy", property("string",
                "排序字段：instanceCount/lastSeenAt/displayName（仅 search；显式排序覆盖 BM25 打分序；"
                        + "非法值报错带合法值全集）"));
        properties.put("sortOrder", property("string", "排序方向：asc|desc（仅 search；缺省 asc）"));
        // 2026-11-19 刀1：游标续页（仅 search，与 pageNum 互斥）。
        properties.put("cursor", property("string",
                "续页游标＝上一响应 nextCursor 的原值（与 pageNum 互斥；带 sortBy 用游标是真键分页，默认序只是尽力防重）"));
        // 2026-11-20 契约补齐：confirm/resourceKey（refresh-single）与 sourceId（sources）
        // 此前只在 KNOWN_ARGUMENTS 白名单里，inputSchema 未声明（四同步的 schema 半边）。
        // 2026-11-27：cloud-detail 资源级实时参数（topic/groupId 由动作按需使用）。
        properties.put("operation", property("string",
                "cloud-detail 操作：topics|consumer-groups|topic-detail|consumer-detail|consumer-lag|queues|consumers|queue-metrics|consumer-connections|consumer-client-topics（缺省按资源类型自动：CONSUMER_GROUP→consumer-lag，QUEUE→queues，其余→topic-detail）"));
        properties.put("provider", property("string", "cloud-detail 厂商覆盖：aliyun|tencent（同环境多云时必须显式指定，否则返回 CLOUD_LOCATION_AMBIGUOUS）"));
        properties.put("product", property("string",
                "cloud-detail 产品覆盖：ROCKETMQ5|ONS|ALIKAFKA|AMQP|VERVERICA|TROCKET|CKAFKA|TRABBIT（缺省随 provider 候选；AMQP/TRABBIT 用于 RabbitMQ 队列）"));
        properties.put("environment", property("string", "cloud-detail 云凭据域：prod/prd→prod，其余→test（缺省取资源位置环境）"));
        properties.put("topic", property("string", "Topic 名称（cloud-detail 的 topic-detail 可选覆盖）"));
        properties.put("groupId", property("string", "消费组 id（cloud-detail 的 consumer-detail/consumer-lag 必填；TOPIC 面板按行带上）"));
        properties.put("confirm", booleanProperty("写动作显式确认（refresh-single / refresh-stale 必须 true）"));
        // 2.0.159：refresh-stale 参数（与 REST POST /resource-locator/refresh-stale 同义）。
        properties.put("olderThanSeconds", property("integer",
                "陈旧阈值秒数（仅 refresh-stale；默认 1800，范围 60–86400）："
                        + "lastSuccessAt 早于 now-该值（或从未成功/从未扫描）才入选"));
        properties.put("maxSources", property("integer",
                "本次最多重扫来源数（仅 refresh-stale；默认 5，上限 20）：按最旧优先截断，"
                        + "回执 truncated 标记是否还有剩余"));
        properties.put("sourceIds", arrayOfStrings(
                "来源键白名单（仅 refresh-stale）：只在这些 sourceId 里选陈旧源；缺省=授权来源全集"));
        properties.put("dryRun", booleanProperty(
                "只给计划不执行（仅 refresh-stale）：true 时只读（不进写闸门），返回将入选的来源与年龄"));
        properties.put("resourceKey", property("string",
                "资源键（get / refresh-single / table-metadata / topic-config / "
                        + "consumer-group-detail / index-mapping / detail-panels 必填；"
                        + "table-inspect / topic-health / consumer-group-inspect / table-schema-diff / "
                        + "database-inspect / index-inspect 可选，缺省时按对应名称参数解析）"));
        properties.put("sourceId", property("string", "来源键精确过滤（仅 sources；空=全部来源）"));
        properties.put("structureVariantId", property("string",
                "结构变体 id（table-metadata / table-inspect 可选）：缺省由服务端自动解析默认变体，"
                        + "也可显式传 get 返回的 structureVariants[].structureVariantId 或 unfingerprinted"));
        properties.put("tableName", property("string",
                "表名（table-inspect / table-schema-diff：未传 resourceKey 时必填，按名称定位 TABLE 资源）"));
        properties.put("database", property("string",
                "库名/Schema 过滤（table-inspect / table-schema-diff 可选，多库同名表收敛用）"));
        properties.put("topicName", property("string",
                "Topic 名（仅 topic-health：未传 resourceKey 时必填，按名称定位 TOPIC 资源）"));
        properties.put("leftEnvironment", property("string",
                "表结构对比左侧环境（仅 table-schema-diff：跨环境对比时与 rightEnvironment 成对必填）"));
        properties.put("rightEnvironment", property("string",
                "表结构对比右侧环境（仅 table-schema-diff：跨环境对比时与 leftEnvironment 成对必填）"));
        properties.put("leftVariantId", property("string",
                "表结构对比左侧结构变体 id（仅 table-schema-diff：跨结构变体对比时与 rightVariantId 成对必填）"));
        properties.put("rightVariantId", property("string",
                "表结构对比右侧结构变体 id（仅 table-schema-diff：跨结构变体对比时与 leftVariantId 成对必填）"));
        properties.put("databaseName", property("string",
                "数据库/Schema 名（仅 database-inspect：未传 resourceKey 时必填，按名称定位 DATABASE/SCHEMA 资源）"));
        properties.put("indexName", property("string",
                "Elasticsearch 索引名（仅 index-inspect：未传 resourceKey/collectionName 时必填）"));
        properties.put("collectionName", property("string",
                "Milvus 集合名（仅 index-inspect：未传 resourceKey/indexName 时必填）"));
        properties.put("refresh", booleanProperty(
                "强制跳过短 TTL 缓存实时回源（detail-panels / topic-health / consumer-group-inspect / database-inspect / index-inspect 可选，默认 false）"));
        /*
         * 2026-11-21 波9 W-J2：只读探针族三支的参数（与 REST POST /resource-locator/
         * {verify,live-search,console-link} 的 body 字段同名同义）。environment/productType/
         * resourceType 是 live-search 的单数形态（精确一个值），与 search 的复数过滤参数
         * （environments/productTypes/resourceTypes，多值筛选）语义不同——参数名单复数
         * 即语义边界，白名单按动作收窄。
         */
        properties.put("scope", property("string",
                "探活范围（仅 verify 必填）：RESOURCE_ONLY=只探资源本身 / ALL_LOCATIONS=探全部所在位置"));
        properties.put("environment", property("string",
                "环境：live-search 必填（dev|qa|uat——实时探测是非生产动作，prod 一律拒绝）；"
                        + "table-metadata / table-inspect / topic-health / detail-panels / index-mapping 为可选过滤——"
                        + "空=族内自动 fail-over，非空只取该环境的位置（跨环境对比用，如 qa 与 prod 各调一次）"));
        properties.put("productType", property("string",
                "产品类型枚举名（仅 live-search 必填，单值）：如 MYSQL/KAFKA/ELASTICSEARCH/REDIS"));
        properties.put("resourceType", property("string",
                "资源类型枚举名（仅 live-search 必填，单值）：如 TABLE/TOPIC/INDEX/INSTANCE"));
        properties.put("pageType", property("string",
                "控制台页面类型（仅 console-link 必填）：INSTANCE/TOPIC/CONSUMER_GROUP/INDEX/ALIAS/DATA_STREAM"));
        return properties;
    }

    private static Map<String, Object> property(String type, String description) {
        Map<String, Object> property = new LinkedHashMap<String, Object>();
        property.put("type", type);
        property.put("description", description);
        return property;
    }

    private static Map<String, Object> arrayOfStrings(String description) {
        Map<String, Object> property = property("array", description);
        Map<String, Object> items = new LinkedHashMap<String, Object>();
        items.put("type", "string");
        property.put("items", items);
        return property;
    }

    // ═══ 2026-11-19 R21：outputSchema（返回结构声明，MCP 规范的 tools/list 字段） ═══
    //
    // 原则「宁粗勿假」：字段名/类型按 McpToolInvoker 各分支的**真实返回**写实声明
    // （连接/资源/平台链接/配置中心/统一搜索/会话的 VO 字段），深层结构只到
    // 「调用方能据此解析返回」的粒度——records 里连接行有几十个字段，逐字段铺开
    // 只会让 schema 比 description 还长，且每次 VO 加字段都要同步（漂移成本高）；
    // 顶层形状（分页/分组/回执）才是调用方解析时真正需要的契约。
    // 多 action 工具返回不同形状时用 oneOf 逐动作列，不用一个含糊的 object 吞掉。
    // 契约测试（McpToolingTests.McpOutputSchemaTest）用「序列化真实返回对象 →
    // 字段名对账」钉住 schema 与实现的漂移。

    private static Map<String, Object> objectSchema(Map<String, Object> properties, String description) {
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("description", description);
        return schema;
    }

    /**
     * oneOf 变体：每个变体自带 description 指明是哪个动作的形状。
     *
     * <p>2026-11-20 协议合规：顶层必须带 {@code type:"object"}——MCP 规范 2025-03-26+
     * 规定 outputSchema 顶层只能是 object，官方 SDK 的 zod 严格校验（zcode 真机 E2E
     * 实测断连判例：顶层只有 oneOf+description 被 {@code expected "object"} 拒收）。
     * type 与 oneOf 合法共存：type 约束整体形态，oneOf 逐动作细分。</p>
     *
     * <p>2026-11-21 判例补严：每个变体也必须是 object 形——「Tool 声明了 outputSchema
     * 则 tools/call 必须带 structuredContent」（zcode 实测断连），string/array 形状的
     * 变体意味着该 action 的返回根不是对象，structuredContent 对不上 schema。此前的
     * refresh-single（string 回执）与 sources/list-namespaces/list-groups（裸数组）
     * 四个分支已全部信封化。</p>
     */
    private static Map<String, Object> oneOfSchema(List<Map<String, Object>> variants, String description) {
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("oneOf", variants);
        schema.put("description", description);
        return schema;
    }

    private static Map<String, Object> integerProperty(String description) {
        return property("integer", description);
    }

    private static Map<String, Object> booleanProperty(String description) {
        return property("boolean", description);
    }

    /** items 为结构化对象的数组（list 类动作的返回形状）。 */
    private static Map<String, Object> arrayOfObjects(Map<String, Object> itemProperties,
                                                      String itemDescription, String description) {
        Map<String, Object> property = property("array", description);
        property.put("items", objectSchema(itemProperties, itemDescription));
        return property;
    }

    /** items 粗粒度（type:object，不逐字段）的数组——行内字段多且演进快，只承诺「对象数组」。 */
    private static Map<String, Object> arrayOfOpaqueObjects(String itemDescription, String description) {
        Map<String, Object> property = property("array", description);
        Map<String, Object> items = new LinkedHashMap<String, Object>();
        items.put("type", "object");
        items.put("description", itemDescription);
        property.put("items", items);
        return property;
    }

    /**
     * 连接工具的返回形状（list/refresh 同型分页目录 + verification-history 校验留档 +
     * get 单连接行 + redis-key-probe 单 key 探活结果，按 action 四选一）。
     * list/refresh 是 InfrastructureConnectionListVO 的顶层字段。
     */
    private static Map<String, Object> connectionOutputSchema() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("records", arrayOfOpaqueObjects("连接行（字段见连接目录 VO：name/productType/"
                + "environment/坐标/健康与校验状态等）", "当前页连接列表"));
        properties.put("total", integerProperty("筛选命中总数（服务端 count，分页前口径）"));
        properties.put("fromCache", booleanProperty("本次结果是否来自缓存快照"));
        properties.put("warnings", arrayOfStrings("装配警告（无则空数组）"));
        properties.put("options", property("object", "筛选项/枚举提示（可空）"));
        properties.put("facets", property("object", "投影五维 facets：environments/products/parseStatuses/"
                + "credentialStatuses/architectures 各为 值→计数 的对象"));
        properties.put("scopeSummary", property("object", "筛选范围 KPI 聚合（超阈值或异常路径为 null）"));
        properties.put("sourceStatuses", arrayOfOpaqueObjects("数据源状态行", "各数据源最近采集状态（可空数组）"));
        properties.put("cacheExpiresAt", property("string", "缓存过期时刻 ISO-8601（可空）"));
        properties.put("snapshotVersion", property("string", "快照版本（可空）"));
        properties.put("lastAttemptAt", property("string", "最近一次刷新尝试 ISO-8601（可空）"));
        properties.put("lastSuccessfulRefreshAt", property("string", "最近一次成功刷新 ISO-8601（可空）"));
        // 2026-11-19 刀1：游标续页（仅 list；refresh 是重写动作，刷完从头翻才有意义，不带此字段）。
        properties.put("nextCursor", property("string",
                "下一页游标（仅 list）：原值回传 cursor 参数续页；null=没有更多；不翻页可忽略"));
        // 2026-11-20：凭据口径回显——受限档的行内 null 是「本 key 无权看」，不是「没有」。
        properties.put("credentialScope", property("string",
                "本 key 的凭据口径：full/endpoint-account/endpoint/meta（list 与 refresh 都带）；"
                        + "受限档行内 endpointSummary/principalSummary 可能 null、detailFields 空、"
                        + "allowedRevealFields/allowedCopyFormats 清空"));
        Map<String, Object> page = objectSchema(properties, "action=list / refresh：连接目录分页结果（refresh 后为刷新到的"
                + "新目录，同一形状；nextCursor 仅 list 出现）");
        // 2026-11-20：verification-history（InfrastructureVerificationHistoryResultVO 的三个字段，
        // 行字段与 InfrastructureConnectionVerificationHistoryVO 同集）。
        Map<String, Object> historyRow = new LinkedHashMap<String, Object>();
        historyRow.put("connectivityStatus", property("string", "该次校验的连通结论"));
        historyRow.put("reasonCode", property("string", "失败原因码（成功时为 null）"));
        historyRow.put("verifiedAt", property("string", "校验时刻 ISO-8601"));
        historyRow.put("latencyMs", integerProperty("耗时毫秒（可空）"));
        historyRow.put("sourceLabel", property("string", "校验来源标记（可空）"));
        Map<String, Object> historyProperties = new LinkedHashMap<String, Object>();
        historyProperties.put("records", arrayOfObjects(historyRow, "一次校验留档",
                "action=verification-history：该连接的历次校验结果"));
        historyProperties.put("status", property("string", "留档面可用性：AVAILABLE / NOT_CONFIGURED / "
                + "STORAGE_UNAVAILABLE / DISABLED——非 AVAILABLE 时 records 为空，是「留档不可读」"
                + "不是「没校验过」"));
        historyProperties.put("reasonCode", property("string", "留档面不可用原因码（status=AVAILABLE 时为 null）"));
        Map<String, Object> history = objectSchema(historyProperties,
                "action=verification-history：单连接校验历史（与 REST /{connectionId}/verification-history 同源）");
        // 2026-11-20：get（单连接行 + 口径回显；行字段同 list 的 records 行）。
        Map<String, Object> getProperties = new LinkedHashMap<String, Object>();
        getProperties.put("connection", property("object",
                "单条连接行（字段同 list 的 records 行：名称/产品类型/环境/坐标/健康与校验状态等；"
                        + "凭据坐标按本 key 的 credentialScope 裁剪——受限档的 null 是「无权看」不是「没有」）"));
        getProperties.put("credentialScope", property("string",
                "本 key 的凭据口径（与 list 信封同源）：full/endpoint-account/endpoint/meta"));
        Map<String, Object> get = objectSchema(getProperties,
                "action=get：按 connectionId 单查的单条连接（行内凭据坐标与 list 同款口径裁剪）");
        /*
         * 2026-11-21 波9：redis-key-probe（只读单 key 探活）。行字段与 RedisKeyProbeResultVO
         * 同集（controller 同款 toVO 形状）；outcome 是七态结论枚举（FOUND/NOT_FOUND/
         * AUTH_FAILED/PERMISSION_LIMITED/UNREACHABLE/POLICY_BLOCKED/CONNECTION_NOT_FOUND）
         * ——POLICY_BLOCKED/CONNECTION_NOT_FOUND 也是合法结果不是错误，如实转述。
         */
        Map<String, Object> probeProperties = new LinkedHashMap<String, Object>();
        probeProperties.put("connectionId", property("string", "探活目标连接 id（回显请求参数）"));
        probeProperties.put("key", property("string", "被探活的 Redis key（回显请求参数）"));
        probeProperties.put("outcome", property("string",
                "探活结论七态：FOUND=存在 / NOT_FOUND=不存在 / AUTH_FAILED=认证失败 / "
                        + "PERMISSION_LIMITED=权限不足 / UNREACHABLE=网络不可达 / "
                        + "POLICY_BLOCKED=策略拒绝（生产连接）/ CONNECTION_NOT_FOUND=连接不存在"));
        probeProperties.put("type", property("string", "key 的 Redis 类型（string/hash/list/set/zstream 等；"
                + "NOT_FOUND 等失败态为 null）"));
        probeProperties.put("ttlSeconds", property("integer", "剩余 TTL 秒（-1=永不过期，-2=不存在；"
                + "失败态为 null）"));
        probeProperties.put("value", property("string", "键值预览（仅非生产测试连接可见；生产恒 null，绝不执行 GET）"));
        probeProperties.put("valueTruncated", booleanProperty("键值预览是否被截断"));
        probeProperties.put("cardinality", property("integer",
                "集合/哈希/列表/ZSet 元素数量（HLEN/LLEN/SCARD/ZCARD 等 O(1) 只读元数据；非容器类型或失败态为 null）"));
        probeProperties.put("message", property("string", "结论的人类可读补充（可空）"));
        Map<String, Object> probe = objectSchema(probeProperties,
                "action=redis-key-probe：单 key 探活结果（EXISTS/TYPE/TTL 只读三连；与 REST "
                        + "/{connectionId}/redis-key/probe 同源）");
        Map<String, Object> impactProperties = new LinkedHashMap<String, Object>();
        impactProperties.put("connectionId", property("string", "连接 ID"));
        impactProperties.put("connection", property("object", "按凭据口径裁剪的连接安全摘要（生产绝不暴露写账号）"));
        impactProperties.put("credentialScope", property("string", "调用方凭据口径"));
        impactProperties.put("relationAvailable", booleanProperty("关系反查服务是否可用"));
        impactProperties.put("impactLevel", property("string", "归一化影响级别：HIGH/MEDIUM/LOW/UNKNOWN"));
        impactProperties.put("hostedResources", property("object", "按产品类型与环境聚合的托管资源分布与明细"));
        impactProperties.put("definingConfigs", arrayOfOpaqueObjects("定义配置坐标", "定义该连接的 Nacos 配置坐标列表"));
        impactProperties.put("businessConfigRefs", property("object", "1,500ms 预算内脱敏反查的业务 Nacos DataId 引用清单"));
        impactProperties.put("notes", arrayOfStrings("降级或补充说明（可空）"));
        Map<String, Object> impact = objectSchema(impactProperties,
                "action=connection-impact：连接逆向影响面分析（托管资源分布 + 定义配置 + 脱敏业务 Nacos 引用）");
        List<Map<String, Object>> variants = new ArrayList<Map<String, Object>>();
        variants.add(page);
        variants.add(history);
        variants.add(get);
        variants.add(probe);
        variants.add(impact);
        return oneOfSchema(variants, "按 action 五选一");
    }

    /**
     * 资源工具的返回形状（search 为 PageResult 分组分页；refresh-single 为 {message}
     * 受理回执信封（2026-11-21 判例：结构化返回一律对象）；sources 为 {items,count}
     * 来源声明信封——行字段是 InfrastructureSourceDescriptorVO 全字段；get 为 detail VO；
     * 2026-11-21 起再加详情面板族三支：table-metadata（表结构 VO 全字段）、
     * topic-config/consumer-group-detail/index-mapping 共用的 {definitionText}、
     * detail-panels（面板 sections）；2026-11-21 波9 再加只读探针族三支：
     * verify（探活回执 VO 全字段）、live-search（实时探测 VO）、console-link（{url}）
     * ——按 action 十二选一。
     */
    private static Map<String, Object> resourceOutputSchema() {
        Map<String, Object> pageProperties = new LinkedHashMap<String, Object>();
        pageProperties.put("total", integerProperty("筛选命中资源分组总数"));
        pageProperties.put("totalReliable", booleanProperty("total 是否精确计数"));
        pageProperties.put("records", arrayOfOpaqueObjects("资源分组行（resourceKey/resourceName/"
                + "logicalResourceName/productType/resourceType/environments/instanceCount/"
                + "structureStatus 等）", "当前页资源分组"));
        // 2026-11-19 刀1：游标续页（与连接侧同语义）。
        pageProperties.put("nextCursor", property("string",
                "下一页游标：原值回传 cursor 参数续页；null=没有更多；不翻页可忽略"));
        Map<String, Object> page = objectSchema(pageProperties, "action=search：BM25 检索分页结果");
        // 2026-11-21 判例：回执字符串包 {message}（裸字符串挂不出 structuredContent）。
        Map<String, Object> receiptProperties = new LinkedHashMap<String, Object>();
        receiptProperties.put("message", property("string",
                "受理回执（如 QUEUED，实际结果异步落资源目录）"));
        Map<String, Object> receipt = objectSchema(receiptProperties,
                "action=refresh-single：刷新受理回执（{message} 信封）");
        // 2026-11-20：sources（来源声明行，字段与 InfrastructureSourceDescriptorVO 同集——
        // VO 加字段两处同步，契约测试按反射钉住）。rules 的 value 是任意 JSON 形态，
        // 刻意不声明 type（宁粗勿假：声明成 string/object 都会在数组/数字值上说谎）。
        Map<String, Object> ruleRow = new LinkedHashMap<String, Object>();
        ruleRow.put("field", property("string", "命中字段"));
        ruleRow.put("op", property("string", "操作符"));
        Map<String, Object> ruleValue = new LinkedHashMap<String, Object>();
        ruleValue.put("description", "比较值（任意形态：字符串/数字/数组都合法）");
        ruleRow.put("value", ruleValue);
        Map<String, Object> sourceRow = new LinkedHashMap<String, Object>();
        sourceRow.put("sourceId", property("string", "来源键（opaque，扫描状态/审计/契约共用同一个值）"));
        sourceRow.put("sourceLabel", property("string", "来源展示名"));
        sourceRow.put("priority", integerProperty("合并顺序，数字小的先命中"));
        sourceRow.put("itemCount", integerProperty("该来源登记的资源条数"));
        sourceRow.put("keywordFields", arrayOfStrings("关键词命中的字段列表"));
        sourceRow.put("keywordMode", property("string", "关键词匹配方式"));
        sourceRow.put("rules", arrayOfObjects(ruleRow, "命中条件", "可读的匹配规则列表（field/op/value）"));
        sourceRow.put("contract", property("string", "去掉数据的 YAML 契约骨架（接入方复制成自己适配器的起点）"));
        sourceRow.put("scanStatus", property("string", "扫描状态：SUCCESS/PARTIAL/FAILED（未扫描为 null）"));
        sourceRow.put("lastSuccessAt", property("string", "最近一次成功扫描 ISO-8601（可空）"));
        // 2026-11-21 波9 W-J2（P2）：扫描退避三件——回答「这个源为什么 FAILED/什么时候重试」。
        // 三字段来自扫描状态表（error_code/next_attempt_after/consecutive_failures），
        // 服务侧填充点接线前出参为 null——null=未填充，不是「没有故障」。
        sourceRow.put("errorCode", property("string",
                "扫描失败原因码（InfrastructureCatalogErrorCode 枚举名）：为什么 FAILED；"
                        + "成功/未扫描/未填充为 null"));
        sourceRow.put("nextAttemptAt", property("string",
                "退避到期时间 ISO-8601：什么时候重试（null=不在退避期或未填充，不是「马上重试」）"));
        sourceRow.put("consecutiveFailures", property("integer",
                "连续失败次数（指数退避依据，成功复位 0）：区分瞬时抖动与持续故障；null=未记录"));
        // 2026-11-22 波14 W-J4（S4 缺口）：扫描轮实况三件——回答「上次什么时候试的/
        // 扫了多久/扫到几个」（scan_state 的 last_attempt_at/duration_millis/resource_count）。
        sourceRow.put("lastAttemptAt", property("string",
                "最近一次扫描尝试 ISO-8601（失败轮也有值；未扫描为 null）"));
        sourceRow.put("durationMillis", property("integer",
                "最近一轮扫描耗时毫秒；null=未记录"));
        sourceRow.put("resourceCount", property("integer",
                "最近一轮扫描上报的资源数；null=未记录（与 itemCount 同源但语义各自声明）"));
        sourceRow.put("ruleDeclared", booleanProperty("匹配规则是否来自宿主自定义（false=展示的是内置默认值）"));
        sourceRow.put("matchEnabled", booleanProperty("该来源是否参与检索（false=规则声明了但不生效）"));
        sourceRow.put("matchRuleKey", property("string", "自定义规则对应的 yml 键（可空）"));
        sourceRow.put("matchRuleYaml", property("string", "自定义规则的 yml 片段（可空，非生效规则的转录）"));
        sourceRow.put("instanceNames", property("array",
                "本来源在目录里出现过的实例名（active 资源行的 instance_name，去重）；"
                        + "控制台用它把连接与来源对上——注册表只有 instance_id（mse-*）与别名，"
                        + "都对不上连接的 instanceName。数组元素为 string"));
        // 2026-11-28：结构化产品/环境。sourceLabel 用全角「·」拼接，宿主响应头又没带 charset，
        // 浏览器解码后形如「MYSQL 乱码 uat」，前端按分隔符拆分必失败——解析不能依赖展示串。
        sourceRow.put("productType", property("string",
                "来源的产品类型（注册表 product_type，如 MYSQL / KAFKA / RABBITMQ）"));
        sourceRow.put("environment", property("string",
                "来源的环境（注册表 environment，如 qa / uat / prod）"));
        // 2026-11-21 判例：来源清单包 {items,count} 信封（裸数组挂不出 structuredContent）。
        Map<String, Object> sourcesProperties = new LinkedHashMap<String, Object>();
        sourcesProperties.put("items", arrayOfObjects(sourceRow, "来源声明行",
                "授权来源注册事实（可选 sourceId 精确过滤，无命中为空数组）"));
        sourcesProperties.put("count", integerProperty("items 内条目数（无命中为 0）"));
        Map<String, Object> sources = objectSchema(sourcesProperties,
                "action=sources：来源声明清单（{items,count} 信封）");
        // 2026-11-20：get（detail VO 本体六键；resource 行字段与 search 的 records 行同集，
        // locations/structureVariants/scanStates 是详情独有的下钻面——「宁粗勿假」用 opaque object）。
        Map<String, Object> getProperties = new LinkedHashMap<String, Object>();
        getProperties.put("resource", property("object",
                "资源分组行（字段同 search 的 records 行：resourceKey/resourceName/logicalResourceName/"
                        + "productType/resourceType/environments/instanceCount/structureStatus 等）"));
        getProperties.put("structureVariants", arrayOfOpaqueObjects("结构变体行",
                "同名逻辑资源在不同实例上的结构差异（建表语句漂移的定位面）"));
        getProperties.put("locations", arrayOfOpaqueObjects("所在位置行",
                "该资源落在哪些环境/实例（environment/instanceName/parentPath/safeAttributes 等）"));
        getProperties.put("scanStates", arrayOfOpaqueObjects("扫描状态行",
                "各来源对该资源的最近扫描事实（来源键/时刻/状态）"));
        getProperties.put("capabilities", property("object",
                "该资源可执行的动作能力位（可空——数据面未提供时为 null）"));
        getProperties.put("locationHealth", arrayOfOpaqueObjects("位置健康行",
                "各位置的健康/连通状态（可空数组）"));
        // 2026-11-21 波10 R184：资源→连接反查行（id/name/provider，无凭据字段是契约）。
        // null=反查不可得（快照面未装配/降级），空数组=查过但无连接引用——两态语义不同。
        getProperties.put("relatedConnections", arrayOfOpaqueObjects("关联连接行",
                "引用该资源的连接（id/name/provider；null=反查不可得，空数组=无引用）"));
        // 2026-11-22 V21：用户标注（infra_resource_note）随 detail 下发；缺席=null 未标注。
        // schema 顶层字段与 detail VO 字段同集（resourcesGetSchemaMatchesVoFieldsByReflection 钉住）。
        getProperties.put("ownerName", property("string",
                "用户标注的资源负责人（null=未标注——自由文本，非身份系统外键）"));
        getProperties.put("note", property("string",
                "用户备注（null=无备注；≤1024 自由文本）"));
        Map<String, Object> get = objectSchema(getProperties,
                "action=get：按 resourceKey 单查的资源详情（与资源面 infra://resources/{resourceKey} 同一条 detail 链）");
        /*
         * 2026-11-21：资源详情面板族五支（REST detail-panels/table-metadata/topic-config/
         * consumer-group-detail/index-mapping 的 MCP 暴露）。table-metadata 逐字段对齐
         * InfrastructureTableMetadataVO（含 columns/indexes 行内字段，@JsonInclude(NON_NULL)
         * 下可空字段 null 不序列化）；三个定义面共用 InfrastructureResourceDefinitionVO 的
         * {definitionText} 单键形状；detail-panels 对齐 InfrastructureResourcePanelVO
         * （sections 三型 kv-table/child-table/metrics，值一律服务端格式化字符串）。
         */
        Map<String, Object> columnRow = new LinkedHashMap<String, Object>();
        columnRow.put("name", property("string", "列名"));
        columnRow.put("type", property("string", "数据类型"));
        columnRow.put("length", integerProperty("长度（可空）"));
        columnRow.put("precision", integerProperty("精度（可空）"));
        columnRow.put("scale", integerProperty("小数位（可空）"));
        columnRow.put("nullable", booleanProperty("是否可空"));
        columnRow.put("defaultValue", property("string", "默认值（可空）"));
        columnRow.put("primaryKeyPosition", integerProperty("主键位置（非主键为 null）"));
        columnRow.put("generated", booleanProperty("是否生成列"));
        columnRow.put("autoIncrement", booleanProperty("是否自增"));
        columnRow.put("comment", property("string", "列注释（可空）"));
        Map<String, Object> indexRow = new LinkedHashMap<String, Object>();
        indexRow.put("name", property("string", "索引名"));
        indexRow.put("primary", booleanProperty("是否主键索引"));
        indexRow.put("unique", booleanProperty("是否唯一索引"));
        indexRow.put("columns", arrayOfStrings("索引列（顺序即索引定义序）"));
        indexRow.put("prefixLengths", property("array",
                "各列前缀长度（可空数组；items 为 integer）"));
        Map<String, Object> ddlSectionRow = new LinkedHashMap<String, Object>();
        ddlSectionRow.put("name", property("string", "段名（如触发器/规则/RLS）"));
        ddlSectionRow.put("text", property("string", "段定义文本"));
        Map<String, Object> tableProperties = new LinkedHashMap<String, Object>();
        tableProperties.put("physicalResourceName", property("string", "物理资源名"));
        tableProperties.put("environment", property("string", "环境"));
        tableProperties.put("providerType", property("string", "提供者类型"));
        tableProperties.put("instanceId", property("string", "实例 id"));
        tableProperties.put("instanceName", property("string", "实例名"));
        tableProperties.put("parentPath", property("string", "父级路径（库名）"));
        tableProperties.put("inspectedAt", property("string", "取样时刻 ISO-8601（可空）"));
        tableProperties.put("tableComment", property("string", "表注释（可空）"));
        tableProperties.put("columns", arrayOfObjects(columnRow, "列定义行",
                "表的列清单（名称/类型/可空/默认值/注释等）"));
        tableProperties.put("indexes", arrayOfObjects(indexRow, "索引定义行",
                "表的索引清单（主键/唯一/组合列序）"));
        tableProperties.put("ddl", property("string",
                "完整 DDL 原文（拉取失败为 null——留白不断链，可先重试 refresh-single）"));
        tableProperties.put("ddlSections", arrayOfObjects(ddlSectionRow, "附加定义段",
                "PG 附加定义段（触发器/规则/RLS；非 PG 或无则为 null）"));
        tableProperties.put("ddlTruncated", booleanProperty("DDL 超 512KB 截断标记"));
        // v3.3：数据量估算三件（用户问「这个表预估数据量多少」）。宁可缺字段也不能
        // 让 schema 与 VO 脱节——本仓用反射对账两者字段集，加字段必须两处同步。
        tableProperties.put("estimatedRows", property("integer",
                "数据量**估算**（statistics 目录口径：MySQL information_schema.TABLE_ROWS / "
                        + "PG pg_class.reltuples；不是 COUNT(*) 精确值；可空=统计不可得，不是 0）"));
        tableProperties.put("estimatedRowsSource", property("string",
                "估算口径名（如 information_schema.tables.TABLE_ROWS；可空）"));
        tableProperties.put("statisticsUpdatedAt", property("string",
                "PG 上次 ANALYZE/VACUUM 时刻 ISO-8601（MySQL/未统计为 null）"));
        tableProperties.put("dataBytes", property("integer",
                "表数据占用字节数（可空=统计不可得；MySQL DATA_LENGTH / PG pg_relation_size 等）"));
        tableProperties.put("indexBytes", property("integer",
                "表索引占用字节数（可空=统计不可得；MySQL INDEX_LENGTH / PG pg_indexes_size 等）"));
        tableProperties.put("totalBytes", property("integer",
                "表总占用字节数（可空=统计不可得；dataBytes + indexBytes 或 pg_total_relation_size）"));
        Map<String, Object> tableMetadata = objectSchema(tableProperties,
                "action=table-metadata：表结构元数据（列/索引/DDL/估算行数/存储字节，与 REST "
                        + "/{resourceKey}/table-metadata 同源；structureVariantId 可选自动解析）");
        Map<String, Object> definitionProperties = new LinkedHashMap<String, Object>();
        definitionProperties.put("definitionText", property("string",
                "定义等价物全文：topic-config=白名单 KV 等宽行、index-mapping=JSON 原文、"
                        + "consumer-group-detail=state/成员/lag 快照 KV——原样透传不解析"));
        Map<String, Object> definition = objectSchema(definitionProperties,
                "action=topic-config / consumer-group-detail / index-mapping：资源定义文本"
                        + "（三个动作共用 {definitionText} 单键形状，与 REST 对应端点同源）");
        Map<String, Object> panelEntry = new LinkedHashMap<String, Object>();
        panelEntry.put("label", property("string", "条目标签"));
        panelEntry.put("value", property("string", "条目值（服务端已格式化成字符串）"));
        panelEntry.put("hint", property("string", "补充说明（可空）"));
        panelEntry.put("state", property("string", "状态色：OK/WARN/ERROR/NEUTRAL（可空）"));
        Map<String, Object> panelMetric = new LinkedHashMap<String, Object>();
        panelMetric.put("label", property("string", "指标名"));
        panelMetric.put("value", property("string", "指标值（服务端已格式化）"));
        panelMetric.put("unit", property("string", "单位（可空）"));
        panelMetric.put("hint", property("string", "补充说明（可空）"));
        panelMetric.put("state", property("string", "状态色：OK/WARN/ERROR/NEUTRAL（可空）"));
        Map<String, Object> sectionProperties = new LinkedHashMap<String, Object>();
        sectionProperties.put("key", property("string", "区块键"));
        sectionProperties.put("title", property("string", "区块标题"));
        sectionProperties.put("type", property("string", "区块类型：KV_TABLE/CHILD_TABLE/METRICS"));
        sectionProperties.put("entries", arrayOfObjects(panelEntry, "键值行",
                "KV_TABLE 型区块的 label/value 行（其余型为 null）"));
        sectionProperties.put("metrics", arrayOfObjects(panelMetric, "指标块",
                "METRICS 型区块的指标行（其余型为 null）"));
        sectionProperties.put("columns", arrayOfStrings("CHILD_TABLE 型区块的列名（顺序即展示序；其余型为 null）"));
        Map<String, Object> rowsProperty = property("array",
                "CHILD_TABLE 型区块的行：每行是与 columns 等长的字符串列表（其余型为 null）");
        Map<String, Object> rowsItems = new LinkedHashMap<String, Object>();
        rowsItems.put("type", "array");
        Map<String, Object> rowsItemsItems = new LinkedHashMap<String, Object>();
        rowsItemsItems.put("type", "string");
        rowsItems.put("items", rowsItemsItems);
        rowsProperty.put("items", rowsItems);
        sectionProperties.put("rows", rowsProperty);
        sectionProperties.put("note", property("string", "截断/口径说明（可空）"));
        Map<String, Object> panelProperties = new LinkedHashMap<String, Object>();
        panelProperties.put("panelKind", property("string", "面板类型（每类资源一个）"));
        panelProperties.put("generatedAtEpochMs", integerProperty("面板生成时刻 epoch 毫秒"));
        panelProperties.put("ttlSeconds", integerProperty("前端建议刷新间隔秒"));
        panelProperties.put("sections", arrayOfObjects(sectionProperties, "面板区块",
                "结构化区块列表（实时取数，驱动通用渲染器）"));
        Map<String, Object> detailPanels = objectSchema(panelProperties,
                "action=detail-panels：资源实时元信息面板（与 REST /{resourceKey}/detail-panels 同源）");
        /*
         * 2026-11-21 波9 W-J2：只读探针族三支。verify/live-search 逐字段对齐
         * InfrastructureResourceVerifyVO / InfrastructureResourceLiveSearchVO；
         * console-link 对齐 InfrastructureConsoleLinkVO 的 {url} 单键形状。
         * verify/live-search 需要 view+config 双权（同 REST @PreAuthorize），
         * console-link 仅 view——三个都是只读探针，不吃 allow-write。
         */
        Map<String, Object> verifyProperties = new LinkedHashMap<String, Object>();
        verifyProperties.put("resourceKey", property("string", "被探活的资源键（回显请求参数）"));
        verifyProperties.put("status", property("string", "探活总结论：SUCCESS/PARTIAL/FAILED"));
        verifyProperties.put("successCount", integerProperty("探活成功的位置数"));
        verifyProperties.put("failedCount", integerProperty("探活失败的位置数"));
        verifyProperties.put("timeoutCount", integerProperty("探活超时的位置数"));
        verifyProperties.put("errorCode", property("string",
                "首个失败原因码（InfrastructureCatalogErrorCode 枚举名；全部成功为 null；"
                        + "多处不同错误时为 SOURCE_PARTIAL）"));
        verifyProperties.put("verifiedAt", property("string", "探活时刻 ISO-8601（服务端时钟）"));
        Map<String, Object> verify = objectSchema(verifyProperties,
                "action=verify：资源只读探活回执（与 REST POST /resource-locator/verify 同源；"
                        + "view+config 双权；scope=RESOURCE_ONLY/ALL_LOCATIONS 必填）");
        Map<String, Object> liveSearchProperties = new LinkedHashMap<String, Object>();
        liveSearchProperties.put("status", property("string", "探测总结论：SUCCESS/PARTIAL/FAILED"));
        liveSearchProperties.put("candidateCount", integerProperty("探测的候选实例/来源数"));
        liveSearchProperties.put("records", arrayOfOpaqueObjects("资源分组行（字段同 search 的 records 行）",
                "实时探测命中的资源分组（不走索引目录，是数据面实况）"));
        liveSearchProperties.put("errorCode", property("string",
                "失败原因码（InfrastructureCatalogErrorCode 枚举名；全部成功为 null）"));
        Map<String, Object> liveSearch = objectSchema(liveSearchProperties,
                "action=live-search：非生产环境实时探测（与 REST POST /resource-locator/live-search 同源；"
                        + "view+config 双权；**仅限 dev/qa/uat**——prod 一律拒绝）");
        Map<String, Object> consoleLinkProperties = new LinkedHashMap<String, Object>();
        consoleLinkProperties.put("url", property("string",
                "资源控制台跳转链接（人类可点；给 agent 的用法是转述给用户，不是自己访问）"));
        Map<String, Object> consoleLink = objectSchema(consoleLinkProperties,
                "action=console-link：资源控制台链接（与 REST POST /resource-locator/console-link 同源；"
                        + "零风险只读，权限仅 view）");
        Map<String, Object> tableInspectProperties = new LinkedHashMap<String, Object>();
        tableInspectProperties.put("resourceKey", property("string", "解析后的资源键"));
        tableInspectProperties.put("tableName", property("string", "表名"));
        tableInspectProperties.put("productType", property("string", "数据库产品类型"));
        tableInspectProperties.put("environment", property("string", "生效环境"));
        tableInspectProperties.put("database", property("string", "所属库/Schema"));
        tableInspectProperties.put("hosting", arrayOfOpaqueObjects("托管实例定位行", "承载实例位置清单（无凭据）"));
        tableInspectProperties.put("connections", arrayOfOpaqueObjects("安全脱敏连接摘要", "关联连接只读摘要（按口径裁剪，绝不含生产写凭据）"));
        tableInspectProperties.put("structureVariantId", property("string", "结构变体 ID"));
        tableInspectProperties.put("tableComment", property("string", "表注释（可空）"));
        tableInspectProperties.put("estimatedRows", integerProperty("估算行数（可空）"));
        tableInspectProperties.put("estimatedRowsSource", property("string", "估算口径来源（可空）"));
        tableInspectProperties.put("statisticsUpdatedAt", property("string", "统计更新时间（可空）"));
        tableInspectProperties.put("dataBytes", integerProperty("表数据字节数（可空）"));
        tableInspectProperties.put("indexBytes", integerProperty("表索引字节数（可空）"));
        tableInspectProperties.put("totalBytes", integerProperty("表总字节数（可空）"));
        tableInspectProperties.put("columns", arrayOfObjects(columnRow, "列定义行", "列清单"));
        tableInspectProperties.put("indexes", arrayOfObjects(indexRow, "索引定义行", "索引清单"));
        tableInspectProperties.put("ddl", property("string", "DDL 原文（可空）"));
        tableInspectProperties.put("ddlTruncated", booleanProperty("DDL 是否截断"));
        tableInspectProperties.put("ddlSections", arrayOfObjects(ddlSectionRow, "附加定义段", "PG 附加段（可空）"));
        Map<String, Object> tableInspect = objectSchema(tableInspectProperties,
                "action=table-inspect：一站式表结构+统计+存储+承载实例+脱敏连接摘要");
        Map<String, Object> topicHealthProperties = new LinkedHashMap<String, Object>();
        topicHealthProperties.put("resourceKey", property("string", "解析后的资源键"));
        topicHealthProperties.put("topicName", property("string", "Topic 名称"));
        topicHealthProperties.put("productType", property("string", "消息队列产品类型（KAFKA/ROCKETMQ 等）"));
        topicHealthProperties.put("environment", property("string", "生效环境"));
        topicHealthProperties.put("partitionCount", integerProperty("分区/队列数（可空）"));
        topicHealthProperties.put("consumerGroupCount", integerProperty("关联消费组数（可空）"));
        topicHealthProperties.put("onlineConsumerCount", integerProperty("在线消费组数（可空）"));
        topicHealthProperties.put("totalLag", integerProperty("消费总堆积（可空）"));
        topicHealthProperties.put("healthStatus", property("string",
                "归一化健康状态：HEALTHY/LAGGING/NO_ONLINE_CONSUMERS/NO_CONSUMERS/DEGRADED/UNKNOWN"));
        topicHealthProperties.put("healthDetail", property("string", "人类可读健康说明（可空）"));
        topicHealthProperties.put("hosting", arrayOfOpaqueObjects("托管实例定位行", "承载实例位置清单（无凭据）"));
        topicHealthProperties.put("connections", arrayOfOpaqueObjects("安全脱敏连接摘要", "关联连接只读摘要（绝不含生产写凭据）"));
        topicHealthProperties.put("consumerGroups", arrayOfOpaqueObjects("消费组明细行", "各消费组状态/成员/堆积明细"));
        topicHealthProperties.put("panelSource", property("string", "实时面板提供者标识（可空）"));
        topicHealthProperties.put("notes", arrayOfStrings("降级或补充说明（可空）"));
        Map<String, Object> topicHealth = objectSchema(topicHealthProperties,
                "action=topic-health：一站式 Topic 分区/消费组/堆积/健康状态汇总");
        Map<String, Object> cgInspectProps = new LinkedHashMap<String, Object>();
        cgInspectProps.put("resourceKey", property("string", "解析后的资源键"));
        cgInspectProps.put("groupId", property("string", "消费组 ID"));
        cgInspectProps.put("productType", property("string", "消息队列产品类型"));
        cgInspectProps.put("environment", property("string", "生效环境"));
        cgInspectProps.put("healthStatus", property("string", "归一化健康状态：HEALTHY/LAGGING/OFFLINE/DEGRADED/UNKNOWN"));
        cgInspectProps.put("state", property("string", "消费组状态（可空）"));
        cgInspectProps.put("online", booleanProperty("消费组是否在线"));
        cgInspectProps.put("memberCount", integerProperty("在线成员数（可空）"));
        cgInspectProps.put("onlineClients", arrayOfStrings("在线客户端 IP 列表"));
        cgInspectProps.put("subscribedTopics", arrayOfStrings("订阅的 Topic 列表"));
        cgInspectProps.put("subscribedTopicCount", integerProperty("订阅 Topic 数量"));
        cgInspectProps.put("totalLag", integerProperty("消费总堆积（可空）"));
        cgInspectProps.put("topLaggingPartitions", arrayOfOpaqueObjects("堆积分区/队列行", "按堆积倒序 Top 20 分区/队列"));
        cgInspectProps.put("totalPartitionCount", integerProperty("采样的分区/队列总数"));
        cgInspectProps.put("hosting", arrayOfOpaqueObjects("托管实例定位行", "承载实例位置清单（无凭据）"));
        cgInspectProps.put("connections", arrayOfOpaqueObjects("安全脱敏连接摘要", "关联连接只读摘要"));
        cgInspectProps.put("panelSource", property("string", "实时面板提供者标识（可空）"));
        cgInspectProps.put("cloudAvailable", booleanProperty("是否命中云 OpenAPI 实时视图"));
        cgInspectProps.put("notes", arrayOfStrings("降级或补充说明（可空）"));
        Map<String, Object> cgInspect = objectSchema(cgInspectProps,
                "action=consumer-group-inspect：一站式消费组健康/在线客户端/订阅 Topic/总堆积/Top 堆积分区诊断");

        Map<String, Object> schemaDiffProps = new LinkedHashMap<String, Object>();
        schemaDiffProps.put("resourceKey", property("string", "解析后的资源键"));
        schemaDiffProps.put("tableName", property("string", "表名"));
        schemaDiffProps.put("identical", booleanProperty("列与索引结构是否完全一致"));
        schemaDiffProps.put("left", property("object", "左侧表摘要（环境/变体/列数/索引数/估算行数/字节数）"));
        schemaDiffProps.put("right", property("object", "右侧表摘要（环境/变体/列数/索引数/估算行数/字节数）"));
        schemaDiffProps.put("columnDiff", property("object", "列差异：{identical, added, removed, changed}"));
        schemaDiffProps.put("indexDiff", property("object", "索引差异：{identical, added, removed, changed}"));
        schemaDiffProps.put("rowCountDiff", property("object", "估算行数差：{leftEstimatedRows, rightEstimatedRows, delta}"));
        schemaDiffProps.put("storageBytesDiff", property("object", "存储字节差（data/index/total 两侧及 delta）"));
        schemaDiffProps.put("ddlDiff", property("object", "有界 DDL 行级 Diff：{available, identical, addedLineCount, removedLineCount, truncated, unified}"));
        Map<String, Object> schemaDiff = objectSchema(schemaDiffProps,
                "action=table-schema-diff：跨环境或跨结构变体表结构并行 Diff");

        Map<String, Object> dbInspectProps = new LinkedHashMap<String, Object>();
        dbInspectProps.put("resourceKey", property("string", "解析后的资源键"));
        dbInspectProps.put("databaseName", property("string", "数据库/Schema 名"));
        dbInspectProps.put("resourceType", property("string", "资源类型（DATABASE/SCHEMA）"));
        dbInspectProps.put("productType", property("string", "数据库产品类型"));
        dbInspectProps.put("environment", property("string", "生效环境"));
        dbInspectProps.put("status", property("string", "数据库状态摘要"));
        dbInspectProps.put("panelSummary", property("object", "实时面板键值摘要"));
        dbInspectProps.put("panelSource", property("string", "实时面板提供者标识（可空）"));
        dbInspectProps.put("hosting", arrayOfOpaqueObjects("托管实例定位行", "承载实例位置清单（无凭据）"));
        dbInspectProps.put("connections", arrayOfOpaqueObjects("安全脱敏连接摘要", "经 McpCredentialPolicy 裁剪的托管连接"));
        dbInspectProps.put("tables", arrayOfOpaqueObjects("表清单行", "归属该库的分页表清单"));
        dbInspectProps.put("tableTotal", integerProperty("归属该库的表总数"));
        dbInspectProps.put("pageNum", integerProperty("当前页码"));
        dbInspectProps.put("pageSize", integerProperty("每页条数"));
        dbInspectProps.put("hasMore", booleanProperty("是否还有下一页"));
        dbInspectProps.put("notes", arrayOfStrings("降级或补充说明（可空）"));
        Map<String, Object> dbInspect = objectSchema(dbInspectProps,
                "action=database-inspect：一站式数据库状态/托管连接与分页表清单巡检");

        Map<String, Object> idxInspectProps = new LinkedHashMap<String, Object>();
        idxInspectProps.put("resourceKey", property("string", "解析后的资源键"));
        idxInspectProps.put("kind", property("string", "资源形态：ELASTICSEARCH_INDEX 或 MILVUS_COLLECTION"));
        idxInspectProps.put("indexName", property("string", "Elasticsearch 索引名（ES 形态）"));
        idxInspectProps.put("collectionName", property("string", "Milvus 集合名（Milvus 形态）"));
        idxInspectProps.put("productType", property("string", "产品类型"));
        idxInspectProps.put("environment", property("string", "生效环境"));
        idxInspectProps.put("health", property("string", "ES 索引健康色（green/yellow/red，ES 形态）"));
        idxInspectProps.put("status", property("string", "ES 索引状态（open/close，ES 形态）"));
        idxInspectProps.put("primaryShards", integerProperty("ES 主分片数"));
        idxInspectProps.put("replicaShards", integerProperty("ES 副本分片数"));
        idxInspectProps.put("docsCount", integerProperty("ES 文档数"));
        idxInspectProps.put("storeSize", property("string", "ES 存储大小格式化文本"));
        idxInspectProps.put("storeBytes", integerProperty("ES 存储字节数"));
        idxInspectProps.put("settings", property("object", "ES 索引 settings 摘要"));
        idxInspectProps.put("mappingFieldCount", integerProperty("ES mapping 摘要字段数"));
        idxInspectProps.put("mappingFields", arrayOfOpaqueObjects("mapping 字段", "ES mapping 字段摘要（上限 100）"));
        idxInspectProps.put("mappingTruncated", booleanProperty("ES mapping 摘要是否截断"));
        idxInspectProps.put("aliases", arrayOfStrings("ES 别名列表"));
        idxInspectProps.put("loadState", property("string", "Milvus 集合加载状态"));
        idxInspectProps.put("entityCount", integerProperty("Milvus 实体/向量总数"));
        idxInspectProps.put("vectorDimension", integerProperty("Milvus 向量维度"));
        idxInspectProps.put("metricType", property("string", "Milvus 距离度量类型"));
        idxInspectProps.put("indexType", property("string", "Milvus 向量索引类型"));
        idxInspectProps.put("schemaFields", arrayOfOpaqueObjects("Schema 字段", "Milvus 集合 Schema 字段列表"));
        idxInspectProps.put("partitionCount", integerProperty("Milvus 分区数"));
        idxInspectProps.put("partitions", arrayOfStrings("Milvus 分区列表"));
        idxInspectProps.put("hosting", arrayOfOpaqueObjects("托管实例定位行", "承载集群定位清单（无凭据）"));
        idxInspectProps.put("connections", arrayOfOpaqueObjects("安全脱敏连接摘要", "关联连接只读摘要"));
        idxInspectProps.put("panelSource", property("string", "实时面板提供者标识（可空）"));
        idxInspectProps.put("notes", arrayOfStrings("降级或补充说明（可空）"));
        Map<String, Object> idxInspect = objectSchema(idxInspectProps,
                "action=index-inspect：一站式 Elasticsearch 索引 / Milvus 向量集合诊断");

        List<Map<String, Object>> variants = new ArrayList<Map<String, Object>>();
        variants.add(page);
        variants.add(receipt);
        variants.add(sources);
        variants.add(get);
        variants.add(tableMetadata);
        variants.add(definition);
        variants.add(detailPanels);
        variants.add(verify);
        variants.add(liveSearch);
        variants.add(consoleLink);
        variants.add(tableInspect);
        variants.add(topicHealth);
        variants.add(cgInspect);
        variants.add(schemaDiff);
        variants.add(dbInspect);
        variants.add(idxInspect);
        return oneOfSchema(variants, "按 action 十六选一");
    }

    /** 平台链接行（InfrastructurePlatformLinkVO；secret 结构性不存在，只有 hasSecret 位）。 */
    private static Map<String, Object> platformLinkRowProperties() {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("id", integerProperty("记录 id"));
        row.put("platformGroup", property("string", "平台分组"));
        row.put("linkName", property("string", "链接名"));
        row.put("environment", property("string", "环境"));
        row.put("url", property("string", "跳转地址"));
        row.put("account", property("string", "账号（可空）"));
        row.put("hasSecret", booleanProperty("是否已配置凭据（凭据本身结构性不返回）"));
        row.put("remark", property("string", "备注（可空）"));
        row.put("sortNo", integerProperty("排序号（可空）"));
        row.put("updatedBy", property("string", "最近更新人（可空）"));
        row.put("updatedAt", property("string", "最近更新时刻 ISO-8601（可空）"));
        return row;
    }

    private static Map<String, Object> platformLinkOutputSchema() {
        Map<String, Object> row = platformLinkRowProperties();
        // 2026-11-19 P1：list 从全量数组改为分页对象（与 infra_connections.list 的
        // records/total、infra_resources.search 的分页形态同构）——total 让模型知道
        // 有没有下一页，不必靠「本页不满」猜。totalReliable 恒 true：invoker 层
        // 内存全量过滤，计数是真值（见 McpToolInvoker#platformLinkPage 的取舍注释）。
        Map<String, Object> pageProperties = new LinkedHashMap<String, Object>();
        pageProperties.put("total", integerProperty("过滤命中总数（分页前口径）"));
        pageProperties.put("totalReliable", booleanProperty("total 是否精确计数（本工具恒 true）"));
        pageProperties.put("records", arrayOfObjects(row, "平台链接行",
                "action=list：当前页平台链接（过滤/排序/分页后）"));
        Map<String, Object> list = objectSchema(pageProperties,
                "action=list：平台链接过滤分页结果（keyword/environment/platformGroup 过滤 + sortBy/sortOrder 排序）");
        Map<String, Object> written = objectSchema(row, "action=create / update：写后的记录回显");
        Map<String, Object> get = objectSchema(row,
                "action=get：按 id 单查的单条平台链接（行字段同 list；凭据仍只有 hasSecret 位，明文结构性不存在）");
        Map<String, Object> deletedProperties = new LinkedHashMap<String, Object>();
        deletedProperties.put("deleted", integerProperty("被删除的记录 id"));
        Map<String, Object> deleted = objectSchema(deletedProperties, "action=delete：删除回执");
        List<Map<String, Object>> variants = new ArrayList<Map<String, Object>>();
        variants.add(list);
        variants.add(written);
        variants.add(deleted);
        variants.add(get);
        return oneOfSchema(variants, "按 action 四选一");
    }

    /** 会话自检（session）+ 统一安全审计（security-audit）的入参面。 */
    private static Map<String, Object> sessionProperties() {
        Map<String, Object> props = new LinkedHashMap<String, Object>();
        props.put("channel", property("string",
                "security-audit 可选：按通道筛选（UI / MCP / WS / SYSTEM）"));
        props.put("domain", property("string",
                "security-audit 可选：按领域筛选（CONNECTIONS / RESOURCES / CONFIG_CENTER / DBX_EXPORT / MCP_ACCESS / PLATFORM_LINKS / SECURITY）"));
        props.put("outcome", property("string",
                "security-audit 可选：按结果筛选（SUCCESS / DENIED / FAILED / CANCELLED）"));
        props.put("riskLevel", property("string",
                "security-audit 可选：按风险等级筛选（LOW / MEDIUM / HIGH / CRITICAL / HIGH_CRITICAL）"));
        props.put("environment", property("string",
                "security-audit 可选：按环境筛选（prod / qa / uat / staging / multi）"));
        props.put("actor", property("string",
                "security-audit 可选：按操作人用户名 / userId / keyId 模糊匹配"));
        props.put("keyword", property("string",
                "security-audit 可选：按动作 / 资源 / 路径 / requestId / IP / guardTriggered 模糊匹配"));
        props.put("guardOnly", booleanProperty(
                "security-audit 可选：仅看触发了安全守卫（如 PROD_WRITE_BAN / IP_NOT_ALLOWED / EXPORT_GUARD）的事件"));
        props.put("limit", integerProperty(
                "security-audit 可选：返回条数上限（1..200，默认 20；等同于 pageSize）"));
        props.put("pageNum", integerProperty(
                "security-audit 可选：页码（从 1 开始，默认 1）"));
        props.put("pageSize", integerProperty(
                "security-audit 可选：每页条数（1..200，默认 20）"));
        return props;
    }

    /** 会话自检（session）与统一安全审计（security-audit）二选一。 */
    private static Map<String, Object> sessionOutputSchema() {
        Map<String, Object> usageProperties = new LinkedHashMap<String, Object>();
        usageProperties.put("limit", integerProperty("限额"));
        usageProperties.put("used", integerProperty("已用"));
        usageProperties.put("remaining", integerProperty("剩余（不足 0 按 0 计）"));
        Map<String, Object> usage = objectSchema(usageProperties, "一档配额的用量");
        Map<String, Object> quotaProperties = new LinkedHashMap<String, Object>();
        quotaProperties.put("enforced", booleanProperty("该 key 是否受配额约束"));
        quotaProperties.put("note", property("string", "不受约束的原因（enforced=true 时无此字段）"));
        quotaProperties.put("minute", usage);
        quotaProperties.put("day", usage);
        quotaProperties.put("month", usage);
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("name", property("string", "key 名称"));
        properties.put("permissions", arrayOfStrings("key 权限串"));
        properties.put("allowWrite", booleanProperty("是否允许写动作"));
        properties.put("source", property("string", "key 来源：store（面板签发）/ config（宿主 yml）"));
        properties.put("allowedTools", arrayOfStrings("工具白名单（空数组=不限）"));
        properties.put("keyId", property("string", "store key 的记录 id（config key 为 null）"));
        properties.put("quota", objectSchema(quotaProperties,
                "三档配额余量（minute/day/month 仅 enforced=true 时出现）"));
        // 2026-11-20 G6：凭据口径回显——受限档各工具返回里的凭据坐标字段为 null 是
        // 「无权看」不是「没有」，session 是外部接入自检口径的入口（与 invoker 返回逐字段
        // 同步，契约测试钉住）。
        properties.put("credentialScope", property("string",
                "本 key 的凭据口径（full/endpoint-account/endpoint/meta）：受限档下连接面的"
                        + "endpointSummary/principalSummary 等为 null 是「无权看」不是「没有」，"
                        + "配置内容无论命名空间一律按生产纪律脱敏"));
        // 2026-11-22 波14 W-J1：细粒度口径三计数（无=0）——agent 据此知道有字段白名单/
        // 命名空间圈/覆盖条目在生效，清单本体走密钥台账 keys-get（session 是自检面不是管理面）。
        properties.put("fieldAllowlistCount", integerProperty(
                "字段白名单条目数（0=未启用字段级收窄）"));
        properties.put("namespacesCount", integerProperty(
                "命名空间作用域条目数（0=不限制，连接/配置两面下钻全放行）"));
        properties.put("scopeOverrideCount", integerProperty(
                "按连接/工具粒度的口径覆盖条目数（0=未启用；含已过期的条目不在此列——过期即不生效）"));
        Map<String, Object> sessionVariant = objectSchema(properties, "action=session：当前 key 的身份/权限/配额回显");

        Map<String, Object> auditRow = new LinkedHashMap<String, Object>();
        auditRow.put("id", property("string", "审计事件 UUID"));
        auditRow.put("occurredAt", integerProperty("发生时刻（epoch 毫秒）"));
        auditRow.put("channel", property("string", "通道：UI / MCP / WS / SYSTEM"));
        auditRow.put("actorType", property("string", "操作主体类型：HUMAN / AI_AGENT / MACHINE"));
        auditRow.put("actorId", property("string", "操作主体 ID（userId 或 keyId）"));
        auditRow.put("actorName", property("string", "操作主体名称"));
        auditRow.put("keyId", property("string", "MCP keyId（非 MCP 通道为 null）"));
        auditRow.put("domain", property("string", "安全域（CONNECTIONS / RESOURCES / CONFIG_CENTER / DBX_EXPORT / MCP_ACCESS / PLATFORM_LINKS / SECURITY）"));
        auditRow.put("module", property("string", "模块名"));
        auditRow.put("action", property("string", "动作名"));
        auditRow.put("resource", property("string", "SAFE-12 脱敏摘要（绝不含密码/秘钥）"));
        auditRow.put("environment", property("string", "归一化环境（prod / qa / uat / staging / multi / null）"));
        auditRow.put("method", property("string", "请求方法（GET/POST/PUT/DELETE/WS/MCP/INTERNAL）"));
        auditRow.put("path", property("string", "请求路径"));
        auditRow.put("outcome", property("string", "结果（SUCCESS / DENIED / FAILED / CANCELLED）"));
        auditRow.put("riskLevel", property("string", "风险级别（LOW / MEDIUM / HIGH / CRITICAL）"));
        auditRow.put("guardTriggered", property("string", "命中的安全守卫（如 PROD_WRITE_BAN / IP_NOT_ALLOWED / EXPORT_GUARD / PERMISSION_DENIED / AUTH_FAILED）"));
        auditRow.put("clientIp", property("string", "客户端 IP"));
        auditRow.put("remoteIp", property("string", "直连对端 IP"));
        auditRow.put("requestId", property("string", "请求链路 ID"));
        auditRow.put("durationMs", integerProperty("耗时毫秒"));
        auditRow.put("credentialScope", property("string", "凭据口径快照"));
        auditRow.put("argsDigest", property("string", "脱敏后的参数摘要（≤512 字符）"));
        auditRow.put("errorCode", property("string", "错误/拒绝短码"));
        auditRow.put("errorSummary", property("string", "脱敏截断后的错误摘要"));
        auditRow.put("integrityHash", property("string", "HMAC-SHA256 防篡改封签（未配 hmacKey 时 null）"));

        Map<String, Object> summaryProps = new LinkedHashMap<String, Object>();
        summaryProps.put("total", integerProperty("审计事件总数"));
        summaryProps.put("uiCount", integerProperty("页面操作（UI）事件数"));
        summaryProps.put("mcpCount", integerProperty("AI/MCP 调用事件数"));
        summaryProps.put("wsCount", integerProperty("WebSocket 事件数"));
        summaryProps.put("systemCount", integerProperty("系统事件数"));
        summaryProps.put("deniedCount", integerProperty("拦截拒绝数"));
        summaryProps.put("failedCount", integerProperty("失败数"));
        summaryProps.put("highRiskCount", integerProperty("高危/严重事件数"));
        summaryProps.put("prodGuardCount", integerProperty("生产红线/导出/IP 守卫命中数"));
        summaryProps.put("hmacEnabled", booleanProperty("是否启用 HMAC 防篡改封签"));
        summaryProps.put("durable", booleanProperty("是否持久化到宿主主库"));
        summaryProps.put("source", property("string", "存储档位：persistent / memory"));
        summaryProps.put("retentionDays", integerProperty("生效保留期（天）"));
        summaryProps.put("byDomain", objectSchema(Collections.<String, Object>emptyMap(), "按安全域聚合计数"));
        summaryProps.put("byChannel", objectSchema(Collections.<String, Object>emptyMap(), "按通道聚合计数"));

        Map<String, Object> auditProps = new LinkedHashMap<String, Object>();
        auditProps.put("available", booleanProperty("统一安全审计底座是否已装配"));
        auditProps.put("summary", objectSchema(summaryProps, "全通道安全审计 KPI 汇总"));
        auditProps.put("records", arrayOfObjects(auditRow, "统一安全审计行", "按时间倒序分页返回的审计记录"));
        auditProps.put("total", integerProperty("命中总条数"));
        auditProps.put("pageNum", integerProperty("当前页码"));
        auditProps.put("pageSize", integerProperty("每页条数"));
        Map<String, Object> securityAuditVariant = objectSchema(auditProps,
                "action=security-audit：统一基础设施安全审计（UI + WS + MCP 全通道汇总与明细；需 infra:mcp:overview）");

        List<Map<String, Object>> variants = new ArrayList<Map<String, Object>>(2);
        variants.add(sessionVariant);
        variants.add(securityAuditVariant);
        return oneOfSchema(variants, "按 action 二选一（session / security-audit，均为只读）");
    }

    /** 服务配置中心（十三个只读 + publish-config/delete-config/rollback-config 三个写，各一支）。 */
    private static Map<String, Object> configCenterOutputSchema() {
        // list-namespaces
        Map<String, Object> namespaceRow = new LinkedHashMap<String, Object>();
        namespaceRow.put("namespaceId", property("string", "命名空间 ID"));
        namespaceRow.put("namespaceName", property("string", "命名空间名"));
        namespaceRow.put("environment", property("string", "所属环境"));
        namespaceRow.put("configCount", integerProperty("可见配置条数（不可得为 -1，不是 0）"));
        namespaceRow.put("scope", property("string", "REGISTERED=登记子集 / ALL=自动发现全集"));
        // 2026-11-21 判例：清单类返回包 {items,count} 信封（裸数组挂不出 structuredContent）。
        Map<String, Object> namespacesProperties = new LinkedHashMap<String, Object>();
        namespacesProperties.put("items", arrayOfObjects(namespaceRow, "命名空间行",
                "可见命名空间列表"));
        namespacesProperties.put("count", integerProperty("items 内条目数"));
        Map<String, Object> namespaces = objectSchema(namespacesProperties,
                "action=list-namespaces：可见命名空间清单（{items,count} 信封）");
        // list-groups
        Map<String, Object> groupRow = new LinkedHashMap<String, Object>();
        groupRow.put("namespaceId", property("string", "所属命名空间 ID"));
        groupRow.put("group", property("string", "分组名"));
        groupRow.put("configCount", integerProperty("该分组配置条数"));
        groupRow.put("staleAfterMillis", integerProperty("距索引过期毫秒数（60s TTL 缓存）"));
        Map<String, Object> groupsProperties = new LinkedHashMap<String, Object>();
        groupsProperties.put("items", arrayOfObjects(groupRow, "分组行",
                "跨命名空间分组索引（按 keyword 过滤）"));
        groupsProperties.put("count", integerProperty("items 内条目数"));
        Map<String, Object> groups = objectSchema(groupsProperties,
                "action=list-groups：跨命名空间分组索引（{items,count} 信封）");
        // list-configs（PageResult）
        Map<String, Object> entryRow = new LinkedHashMap<String, Object>();
        entryRow.put("dataId", property("string", "Data ID"));
        entryRow.put("group", property("string", "分组"));
        entryRow.put("format", property("string", "格式（如 yaml/properties）"));
        entryRow.put("publicGroup", booleanProperty("是否公共分组"));
        entryRow.put("sizeBytes", integerProperty("配置字节数（可空）"));
        Map<String, Object> configPageProperties = new LinkedHashMap<String, Object>();
        configPageProperties.put("total", integerProperty("命中 Data ID 总数"));
        configPageProperties.put("totalReliable", booleanProperty("total 是否精确计数"));
        configPageProperties.put("records", arrayOfObjects(entryRow, "配置条目行",
                "当前页 Data ID 列表"));
        Map<String, Object> configs = objectSchema(configPageProperties,
                "action=list-configs：某命名空间下的 Data ID 分页");
        // get-config
        Map<String, Object> contentProperties = new LinkedHashMap<String, Object>();
        contentProperties.put("namespaceId", property("string", "命名空间 ID"));
        contentProperties.put("group", property("string", "分组"));
        contentProperties.put("dataId", property("string", "Data ID"));
        contentProperties.put("format", property("string", "格式"));
        contentProperties.put("content", property("string", "配置原文（超阈值截断）"));
        contentProperties.put("sizeBytes", integerProperty("原文字节数"));
        contentProperties.put("truncated", booleanProperty("原文是否被截断"));
        contentProperties.put("publicGroup", booleanProperty("是否公共分组"));
        contentProperties.put("masked", booleanProperty("是否被脱敏"));
        // 2026-11-21 配置写路径：md5 回显——publish-config 乐观锁的取码通道（对出参内容
        // 计算：脱敏/截断后的 content；REST 面等价物是 GET /config 的 ETag 头，同算法同值）。
        contentProperties.put("md5", property("string",
                "出参内容的 MD5（hex 小写）——作为下次 publish-config 的 baseMd5 原样回传；"
                        + "受限档对打码后内容计算、与远端原文必不等（发布恒冲突是设计）"));
        Map<String, Object> content = objectSchema(contentProperties,
                "action=get-config：单份配置原文");
        // get-configs（2026-11-19 刀2：批量取原文，逐项隔离失败）
        Map<String, Object> batchRow = new LinkedHashMap<String, Object>();
        batchRow.put("dataId", property("string", "Data ID（与请求 dataIds 顺序对齐）"));
        batchRow.put("content", property("string", "配置原文（该项失败时无此字段）"));
        batchRow.put("format", property("string", "格式（该项失败时无此字段）"));
        batchRow.put("sizeBytes", integerProperty("原文字节数（该项失败时无此字段）"));
        batchRow.put("truncated", booleanProperty("原文是否被截断（该项失败时无此字段）"));
        batchRow.put("masked", booleanProperty("是否被脱敏（该项失败时无此字段）"));
        // 2026-11-21：批量行同款 md5 回显（与 get-config 同一条取码通道，逐项独立）。
        batchRow.put("md5", property("string", "该项出参内容的 MD5（hex 小写）——作为 publish-config 的 baseMd5（该项失败时无此字段）"));
        batchRow.put("error", property("string", "失败短码：NAMESPACE_NOT_VISIBLE / DATA_PLANE_TIMEOUT / "
                + "CONFIG_NOT_FOUND（含分组白名单拒）/ INTERNAL（成功时无此字段）"));
        Map<String, Object> batchProperties = new LinkedHashMap<String, Object>();
        batchProperties.put("records", arrayOfObjects(batchRow, "批量取回行",
                "action=get-configs：逐项结果（成功行与失败行混排，绝不整批连坐）"));
        batchProperties.put("errors", integerProperty("失败条数（records 里带 error 的行数）"));
        Map<String, Object> batch = objectSchema(batchProperties,
                "action=get-configs：批量配置原文（排障对比 5-10 份；逐项隔离失败）");
        // diff
        Map<String, Object> diffLine = new LinkedHashMap<String, Object>();
        diffLine.put("kind", property("string", "行类型：ADDED/REMOVED/CHANGED"));
        diffLine.put("leftNumber", integerProperty("左侧行号"));
        diffLine.put("rightNumber", integerProperty("右侧行号"));
        diffLine.put("left", property("string", "左侧行内容（可空）"));
        diffLine.put("right", property("string", "右侧行内容（可空）"));
        Map<String, Object> diffProperties = new LinkedHashMap<String, Object>();
        diffProperties.put("paired", booleanProperty("两侧是否配对成功——false 绝不可当成「两边一样」"));
        diffProperties.put("pairingRule", property("string", "配对规则说明（可空）"));
        diffProperties.put("leftNamespaceId", property("string", "左侧命名空间 ID"));
        diffProperties.put("leftEnvironment", property("string", "左侧环境"));
        diffProperties.put("leftGroup", property("string", "左侧分组"));
        diffProperties.put("leftDataId", property("string", "左侧 Data ID"));
        diffProperties.put("rightNamespaceId", property("string", "右侧命名空间 ID"));
        diffProperties.put("rightEnvironment", property("string", "右侧环境"));
        diffProperties.put("rightGroup", property("string", "右侧分组"));
        diffProperties.put("rightDataId", property("string", "右侧 Data ID"));
        diffProperties.put("addedLines", integerProperty("新增行数"));
        diffProperties.put("removedLines", integerProperty("删除行数"));
        diffProperties.put("changedLines", integerProperty("变更行数"));
        diffProperties.put("identical", booleanProperty("两侧是否完全一致"));
        diffProperties.put("truncated", booleanProperty("行数超阈值是否截断"));
        diffProperties.put("lines", arrayOfObjects(diffLine, "差异行", "差异明细行列表"));
        Map<String, Object> keyValueEntry = new LinkedHashMap<String, Object>();
        keyValueEntry.put("key", property("string", "配置键名"));
        keyValueEntry.put("value", property("string", "已脱敏的配置值"));
        Map<String, Object> changedKeyEntry = new LinkedHashMap<String, Object>();
        changedKeyEntry.put("key", property("string", "配置键名"));
        changedKeyEntry.put("leftValue", property("string", "左侧已脱敏值"));
        changedKeyEntry.put("rightValue", property("string", "右侧已脱敏值"));
        changedKeyEntry.put("valueDiffMasked", booleanProperty("差异是否因脱敏被遮蔽（两侧原文不同但脱敏后同为 ******）"));
        Map<String, Object> keyDiffProperties = new LinkedHashMap<String, Object>();
        keyDiffProperties.put("onlyInLeft", arrayOfObjects(keyValueEntry, "仅左侧存在的键", "左侧独有键值列表"));
        keyDiffProperties.put("onlyInRight", arrayOfObjects(keyValueEntry, "仅右侧存在的键", "右侧独有键值列表"));
        keyDiffProperties.put("changed", arrayOfObjects(changedKeyEntry, "两侧原文值不同的键", "值变化键列表"));
        keyDiffProperties.put("sameCount", integerProperty("两侧原文完全一致的键数"));
        diffProperties.put("keyDiff", objectSchema(keyDiffProperties,
                "结构化 KV 差异（.properties/.yml/.yaml/.json 配对成功时提供，值均已脱敏）"));
        Map<String, Object> diff = objectSchema(diffProperties,
                "action=diff：跨环境配置对比");
        // diff-group（2026-11-20：组级对比的配对三态清单，对齐前端 GroupDiffDrawer 语义；
        // 刻意不自动逐份 diff——N 份原文拉取量不可控，逐份下钻交给 get-configs + diff）
        Map<String, Object> pairRow = new LinkedHashMap<String, Object>();
        pairRow.put("dataId", property("string", "Data ID（严格同名配对）"));
        Map<String, Object> diffGroupProperties = new LinkedHashMap<String, Object>();
        diffGroupProperties.put("leftNamespaceId", property("string", "左侧命名空间 ID"));
        diffGroupProperties.put("leftGroup", property("string", "左侧分组"));
        diffGroupProperties.put("rightNamespaceId", property("string", "右侧命名空间 ID"));
        diffGroupProperties.put("rightGroup", property("string", "右侧分组"));
        diffGroupProperties.put("bothCount", integerProperty("双侧同名总数（真值，不受清单 30 条截断影响）"));
        diffGroupProperties.put("leftOnlyCount", integerProperty("仅左侧有的总数（真值）"));
        diffGroupProperties.put("rightOnlyCount", integerProperty("仅右侧有的总数（真值）"));
        diffGroupProperties.put("both", arrayOfObjects(pairRow, "双侧同名行",
                "双侧都有的 Data ID（各组前 30 条，字典序）——本动作不自动拉原文，逐份对比用 get-configs + diff"));
        diffGroupProperties.put("leftOnly", arrayOfObjects(pairRow, "仅左行",
                "仅左侧有的 Data ID（前 30 条，字典序；可能存在单文件 diff 能按去环境前后缀自动配上对的）"));
        diffGroupProperties.put("rightOnly", arrayOfObjects(pairRow, "仅右行",
                "仅右侧有的 Data ID（前 30 条，字典序；同上，严格同名口径下的「独有」）"));
        diffGroupProperties.put("truncated", booleanProperty("任一组超 30 截断、或任一侧目录超出分页护栏时 true（计数口径说明见 hint）"));
        diffGroupProperties.put("hint", property("string", "截断说明（未截断时无此字段）"));
        Map<String, Object> diffGroup = objectSchema(diffGroupProperties,
                "action=diff-group：组级跨环境对比的配对清单（both/leftOnly/rightOnly 三态，按严格同名 dataId 配对）");
        // search-content（2026-11-20：按内容找配置——只回坐标与脱敏片段，不整份返回原文）
        Map<String, Object> hitRow = new LinkedHashMap<String, Object>();
        hitRow.put("namespaceId", property("string", "命中的命名空间 ID"));
        hitRow.put("group", property("string", "命中的分组"));
        hitRow.put("dataId", property("string", "命中的 Data ID"));
        hitRow.put("line", integerProperty("第一个命中行号（从 1 起；基于返回原文——超长截断的配置尾部搜不到）"));
        hitRow.put("snippet", property("string", "命中点前后 40 字符的行内片段（redacted=true 时无此字段）"));
        hitRow.put("redacted", booleanProperty("命中行是否疑似密钥行（key 名含 password/secret/token/tokenKey/apiKey，不区分大小写）：true=只报坐标不回片段"));
        hitRow.put("masked", booleanProperty("该份原文是否已被服务端脱敏（生产命名空间）——密钥值已打码，按明文密钥搜索会漏"));
        Map<String, Object> searchProperties = new LinkedHashMap<String, Object>();
        searchProperties.put("records", arrayOfObjects(hitRow, "命中行",
                "action=search-content：命中清单（前 pageSize 条，扫描序）"));
        searchProperties.put("total", integerProperty("本次扫描范围内的命中总数（扫描达上限时不是全集口径，看 hint）"));
        searchProperties.put("truncated", booleanProperty("命中超出 pageSize、或候选集超出扫描上限 500 份时 true"));
        searchProperties.put("errors", integerProperty("读取失败被跳过的份数（单份失败不连坐）"));
        searchProperties.put("hint", property("string", "截断与收窄提示（无截断时无此字段）"));
        Map<String, Object> search = objectSchema(searchProperties,
                "action=search-content：配置内容全文搜索结果（只回坐标+片段，密钥行脱敏）");
        // list-history / get-history（2026-11-20：Nacos v1 history；数据面能力不确定 → 诚实降级，
        // 不可用时结构化返回 available:false + code=HISTORY_NOT_AVAILABLE，而非报错或空列表）
        Map<String, Object> historyRow = new LinkedHashMap<String, Object>();
        historyRow.put("nid", integerProperty("历史版本记录 id（下钻原文用它调 get-history）"));
        historyRow.put("lastModifiedAt", property("string", "该版本最后修改时间（数据面原样文本：ISO 字符串或 epoch 毫秒）"));
        historyRow.put("md5", property("string", "该版本内容 md5（相邻版本 md5 相同＝内容没变，可空）"));
        // 2026-11-20 操作人三件：审计定位「这次改动谁做的、从哪台机器」不再需要翻 Nacos 控制台。
        // null=数据面没回填（没记录），不是「匿名」；原样透传不翻译不占位。
        historyRow.put("srcUser", property("string", "操作人（可空——null=数据面没记录，不是匿名）"));
        historyRow.put("srcIp", property("string", "操作来源 IP（可空——null=数据面没记录）"));
        historyRow.put("opType", property("string", "操作类型短码（可空，如 I/U/D——数据面原样，不翻译）"));
        Map<String, Object> historyProperties = new LinkedHashMap<String, Object>();
        historyProperties.put("available", booleanProperty("该数据面是否支持历史查询——false 时只有 code 字段，须如实转述不可用，不得当成「没有历史」"));
        historyProperties.put("code", property("string", "仅 available=false 时出现：HISTORY_NOT_AVAILABLE"));
        historyProperties.put("namespaceId", property("string", "命名空间 ID"));
        historyProperties.put("group", property("string", "分组"));
        historyProperties.put("dataId", property("string", "Data ID"));
        historyProperties.put("pageNum", integerProperty("当前页码"));
        historyProperties.put("pageSize", integerProperty("当前页大小（默认 10、上限 100）"));
        historyProperties.put("totalCount", integerProperty("数据面声明的版本总数；-1=未提供（不可当成 0）"));
        historyProperties.put("totalPages", integerProperty("数据面声明的总页数；null=未提供（不可当成 0 或 1）"));
        historyProperties.put("records", arrayOfObjects(historyRow, "版本记录行",
                "action=list-history：该配置的变更版本记录（不含原文）"));
        Map<String, Object> history = objectSchema(historyProperties,
                "action=list-history：配置变更历史分页（数据面不支持时为 {available:false, code:HISTORY_NOT_AVAILABLE}）");
        Map<String, Object> historyContentProperties = new LinkedHashMap<String, Object>();
        historyContentProperties.put("available", booleanProperty("该数据面是否支持历史查询——false 时只有 code 字段"));
        historyContentProperties.put("code", property("string", "仅 available=false 时出现：HISTORY_NOT_AVAILABLE"));
        historyContentProperties.put("namespaceId", property("string", "命名空间 ID"));
        historyContentProperties.put("group", property("string", "分组"));
        historyContentProperties.put("dataId", property("string", "Data ID"));
        historyContentProperties.put("nid", integerProperty("历史版本记录 id"));
        historyContentProperties.put("content", property("string", "该版本配置原文（生产环境已脱敏、超长已截断）"));
        historyContentProperties.put("masked", booleanProperty("是否被脱敏——true 时打码值不是真实历史内容"));
        historyContentProperties.put("truncated", booleanProperty("原文是否被截断"));
        Map<String, Object> historyContent = objectSchema(historyContentProperties,
                "action=get-history：历史版本原文（数据面不支持时为 {available:false, code:HISTORY_NOT_AVAILABLE}）");
        // list-listeners（2026-11-20：监听者查询——「改了配置哪些实例还没收到」；数据面能力
        // 不确定 → 诚实降级，不可用时结构化返回 available:false + code=LISTENER_NOT_AVAILABLE）
        Map<String, Object> listenerRow = new LinkedHashMap<String, Object>();
        listenerRow.put("ip", property("string", "监听客户端地址（可空——数据面没回填，不是「没有地址」）"));
        listenerRow.put("appName", property("string", "监听客户端应用名（可空）"));
        listenerRow.put("agent", property("string", "客户端 agent（如 Nacos-Java-Client:vX，可空）"));
        listenerRow.put("md5", property("string", "客户端持有版本的 md5（与服务端不一致=该实例还没收到最新配置，可空）"));
        listenerRow.put("status", property("string", "监听状态（如 RUNNING，可空）"));
        Map<String, Object> listenersProperties = new LinkedHashMap<String, Object>();
        listenersProperties.put("available", booleanProperty("该数据面是否支持监听者查询——false 时只有 code 字段，须如实转述不可用，不得当成「没有实例在监听」"));
        listenersProperties.put("code", property("string", "仅 available=false 时出现：LISTENER_NOT_AVAILABLE"));
        listenersProperties.put("namespaceId", property("string", "命名空间 ID"));
        listenersProperties.put("group", property("string", "分组"));
        listenersProperties.put("dataId", property("string", "Data ID"));
        listenersProperties.put("listeners", arrayOfObjects(listenerRow, "监听者行",
                "action=list-listeners：当前监听该配置的客户端（只有连接元数据，不含配置内容）"));
        Map<String, Object> listeners = objectSchema(listenersProperties,
                "action=list-listeners：配置监听者列表（数据面不支持时为 {available:false, code:LISTENER_NOT_AVAILABLE}）");
        // publish-config（2026-11-21 配置写路径）：发布回执——坐标 + 发布后内容的新 md5
        //（下一次发布的 baseMd5，无需再拉一次原文取码）+ 服务端时刻。字段与
        // InfrastructureConfigPublishResult 同集；content 绝不回显（进什么不重要，回坐标即可）。
        Map<String, Object> publishProperties = new LinkedHashMap<String, Object>();
        publishProperties.put("namespaceId", property("string", "发布落地的命名空间 ID"));
        publishProperties.put("group", property("string", "发布落地的分组（请求缺省=public 分组）"));
        publishProperties.put("dataId", property("string", "发布落地的 Data ID"));
        publishProperties.put("md5", property("string",
                "发布后内容的 MD5（hex 小写）——下一次 publish-config 的 baseMd5"));
        publishProperties.put("publishedAtEpochMs", integerProperty("发布落地时刻（epoch 毫秒，服务端时钟）"));
        Map<String, Object> publish = objectSchema(publishProperties,
                "action=publish-config：发布回执（写：需 allow-write + infra:config:write + confirm=true；"
                        + "PUBLISH_CONFLICT=远端已被改，重取 md5 再试；生产默认拒发由服务层承担）");
        // delete-config（2026-11-21 波10 DELETE 链）：删除回执——坐标 + 被删内容 md5
        //（事后对账「删掉的是哪个版本」；回滚恢复时可据此从 history 定位该版本）+ 服务端时刻。
        // 字段与 InfrastructureConfigDeleteResult 同集。
        Map<String, Object> deleteProperties = new LinkedHashMap<String, Object>();
        deleteProperties.put("namespaceId", property("string", "删除落地的命名空间 ID"));
        deleteProperties.put("group", property("string", "删除落地的分组（请求缺省=public 分组）"));
        deleteProperties.put("dataId", property("string", "删除落地的 Data ID"));
        deleteProperties.put("deletedMd5", property("string",
                "被删内容的 MD5（hex 小写）——对账「删掉的是哪个版本」的第一手事实"));
        deleteProperties.put("deletedAtEpochMs", integerProperty("删除落地时刻（epoch 毫秒，服务端时钟）"));
        Map<String, Object> delete = objectSchema(deleteProperties,
                "action=delete-config：删除回执（写：需 allow-write + infra:config:write + confirm=true"
                        + " + expectedMd5 必传；DELETE_CONFLICT=想删的版本已被改，重取 md5 再试或放弃；"
                        + "生产默认拒删由服务层承担，独立开关 allow-delete-production）");
        // rollback-config（2026-11-22 波14 W-J3）：回滚回执——坐标 + 回滚源 nid + 回滚后内容
        // md5（历史原文的 MD5，下一次编辑的 baseMd5）+ 服务端时刻。字段与
        // InfrastructureConfigRollbackResult 同集；历史原文不回显（内容源在服务端直达数据面）。
        Map<String, Object> rollbackProperties = new LinkedHashMap<String, Object>();
        rollbackProperties.put("namespaceId", property("string", "回滚落地的命名空间 ID"));
        rollbackProperties.put("group", property("string", "回滚落地的分组（请求缺省=public 分组）"));
        rollbackProperties.put("dataId", property("string", "回滚落地的 Data ID"));
        rollbackProperties.put("nid", integerProperty("回滚源历史版本 id（对账「这次滚回哪一版」；审计 reason_code 同步落 ROLLBACK_FROM_nid_<nid>）"));
        rollbackProperties.put("md5", property("string",
                "回滚后内容（历史原文）的 MD5（hex 小写）——下一次编辑的 baseMd5"));
        rollbackProperties.put("rolledBackAtEpochMs", integerProperty("回滚落地时刻（epoch 毫秒，服务端时钟）"));
        Map<String, Object> rollback = objectSchema(rollbackProperties,
                "action=rollback-config：回滚回执（写：需 allow-write + infra:config:write + confirm=true"
                        + " + nid/expectedMd5 必传；ROLLBACK_CONFLICT=想覆盖的基线已被改，重取 md5 再试；"
                        + "生产默认拒滚由服务层承担，与发布同门开关 allow-publish-production；"
                        + "先经 REST /diff-history 或 get-history 看清两版差异再滚）");
        // publish-audit（2026-11-22 波14 W-J3）：发布审计流水（内置账 infra_config_publish_audit，
        // 时间倒序；行结构照 REST /publish-audit 的响应契约逐字段同名同义）。
        Map<String, Object> auditRow = new LinkedHashMap<String, Object>();
        auditRow.put("atEpochMs", integerProperty("决策时刻（epoch 毫秒）"));
        auditRow.put("namespaceId", property("string", "命名空间"));
        auditRow.put("group", property("string", "分组"));
        auditRow.put("dataId", property("string", "Data ID"));
        auditRow.put("contentMd5", property("string", "内容 MD5 摘要（32 hex，成功行；审计表无原文列——绝无原文）"));
        auditRow.put("operator", property("string", "操作人（可空——MCP 面调用无 HTTP 用户上下文时 null，诚实保留）"));
        auditRow.put("success", booleanProperty("该次写决策是否成功"));
        auditRow.put("reasonCode", property("string", "失败短码（如 PUBLISH_CONFLICT）或成功溯源码（如 ROLLBACK_FROM_nid_101 / PUBLISH_BETA）；可空"));
        auditRow.put("opType", property("string", "操作类型：PUBLISH / DELETE / ROLLBACK（旧行兜底 PUBLISH）"));
        Map<String, Object> auditProperties = new LinkedHashMap<String, Object>();
        auditProperties.put("available", booleanProperty("是否有内置审计表（宿主无 DataSource 时 false——须如实转述「查不了」，不得当成「没有流水」）"));
        auditProperties.put("records", arrayOfObjects(auditRow, "审计流水行",
                "action=publish-audit：发布/删除/回滚决策流水（时间倒序，当前页）"));
        auditProperties.put("pageNum", integerProperty("当前页码"));
        auditProperties.put("pageSize", integerProperty("当前页大小（默认 10、上限 100；翻完的判据=本页条数 < pageSize）"));
        Map<String, Object> audit = objectSchema(auditProperties,
                "action=publish-audit：发布审计流水（只读；坐标三件可选过滤；contentMd5 只是摘要绝无原文）");
        // referencing-resources（2026-11-22 波14 W-J3）：配置→资源位置反查（出参照 REST
        // /referencing-resources 的 VO 三态契约：accessible/truncated/errorCode + 资源位置行）。
        Map<String, Object> referencingRow = new LinkedHashMap<String, Object>();
        referencingRow.put("resourceKey", property("string", "资源键（跳转锚）"));
        referencingRow.put("resourceName", property("string", "资源名（名称检索锚）"));
        referencingRow.put("resourceType", property("string", "资源类型"));
        referencingRow.put("environment", property("string", "环境"));
        referencingRow.put("productType", property("string", "产品类型"));
        referencingRow.put("logicalFamilyKey", property("string", "分片/重组族键（可空：独立物理资源）"));
        referencingRow.put("locationHealth", property("string", "该位置 dataId 的最坏连接健康态（可空：未做过连接验证）"));
        Map<String, Object> referencingProperties = new LinkedHashMap<String, Object>();
        referencingProperties.put("accessible", booleanProperty("资源读可达性（权限+目录装配齐备）——false=看不了资源目录（无 infra:resource-locator:view 或目录未装配），与「没有引用」（true 空列表）必须区分"));
        referencingProperties.put("truncated", booleanProperty("命中超 limit 被截断（还有更多没列出）"));
        referencingProperties.put("errorCode", property("string", "查询异常降级码（null=正常路径；非空时 resources 为空但这不代表没有引用）"));
        referencingProperties.put("resources", arrayOfObjects(referencingRow, "引用资源位置行",
                "action=referencing-resources：引用该配置的资源位置（dataId 精确匹配）"));
        Map<String, Object> referencing = objectSchema(referencingProperties,
                "action=referencing-resources：配置→资源位置反查（只读；dataId 必填精确匹配）");
        // namespace-drift：跨命名空间目录存在性与 MD5 漂移扫描（严格只读、零明文凭据）
        Map<String, Object> driftEntry = new LinkedHashMap<String, Object>();
        driftEntry.put("group", property("string", "分组"));
        driftEntry.put("dataId", property("string", "Data ID"));
        driftEntry.put("format", property("string", "格式（可空）"));
        driftEntry.put("md5", property("string", "内容 MD5（可空）"));
        driftEntry.put("sizeBytes", integerProperty("大小字节数（可空）"));
        driftEntry.put("lastModifiedMillis", integerProperty("最近变更时间 epoch 毫秒（可空）"));
        Map<String, Object> driftChanged = new LinkedHashMap<String, Object>();
        driftChanged.put("group", property("string", "分组"));
        driftChanged.put("dataId", property("string", "Data ID"));
        driftChanged.put("comparisonBasis", property("string", "差异判定依据：MD5 或 SIZE_BYTES"));
        driftChanged.put("leftMd5", property("string", "左侧 MD5"));
        driftChanged.put("rightMd5", property("string", "右侧 MD5"));
        driftChanged.put("leftSizeBytes", integerProperty("左侧大小字节数（可空）"));
        driftChanged.put("rightSizeBytes", integerProperty("右侧大小字节数（可空）"));
        Map<String, Object> driftProps = new LinkedHashMap<String, Object>();
        driftProps.put("leftNamespaceId", property("string", "左侧命名空间 ID"));
        driftProps.put("rightNamespaceId", property("string", "右侧命名空间 ID"));
        driftProps.put("group", property("string", "分组过滤（可空）"));
        driftProps.put("keyword", property("string", "关键词过滤（可空）"));
        driftProps.put("limit", integerProperty("每组差异明细上限（≤200）"));
        driftProps.put("leftTotal", integerProperty("左侧匹配配置总数"));
        driftProps.put("rightTotal", integerProperty("右侧匹配配置总数"));
        driftProps.put("onlyInLeftCount", integerProperty("仅左侧存在总数（全量真值）"));
        driftProps.put("onlyInRightCount", integerProperty("仅右侧存在总数（全量真值）"));
        driftProps.put("contentChangedCount", integerProperty("双侧存在且 MD5/内容漂移总数（全量真值）"));
        driftProps.put("identicalCount", integerProperty("双侧 MD5 完全一致数量"));
        driftProps.put("md5UnknownCount", integerProperty("双侧同名但缺少 MD5 无法确认一致的数量"));
        driftProps.put("onlyInLeft", arrayOfObjects(driftEntry, "仅左侧配置", "仅左侧命名空间存在的配置（按字典序截断至 limit）"));
        driftProps.put("onlyInRight", arrayOfObjects(driftEntry, "仅右侧配置", "仅右侧命名空间存在的配置（按字典序截断至 limit）"));
        driftProps.put("contentChanged", arrayOfObjects(driftChanged, "内容漂移配置", "双侧存在但 MD5 不同的配置（按字典序截断至 limit，绝不含明文值）"));
        driftProps.put("drifted", booleanProperty("是否存在任何存在性或内容漂移"));
        driftProps.put("truncated", booleanProperty("是否发生列表截断或目录分页护栏截断"));
        driftProps.put("hint", property("string", "截断或 MD5 缺失提示（可空）"));
        Map<String, Object> namespaceDrift = objectSchema(driftProps,
                "action=namespace-drift：跨命名空间配置存在性与 MD5 漂移扫描（只读、零明文凭据）");
        List<Map<String, Object>> variants = new ArrayList<Map<String, Object>>();
        variants.add(namespaces);
        variants.add(groups);
        variants.add(configs);
        variants.add(content);
        variants.add(batch);
        variants.add(diff);
        variants.add(diffGroup);
        variants.add(search);
        variants.add(history);
        variants.add(historyContent);
        variants.add(listeners);
        variants.add(publish);
        variants.add(delete);
        variants.add(rollback);
        variants.add(audit);
        variants.add(referencing);
        variants.add(namespaceDrift);
        return oneOfSchema(variants, "按 action 十七选一（十四个只读 + publish-config/delete-config/rollback-config 三个写）");
    }

    /**
     * 统一搜索（2026-11-20 协议合规：返回体从裸分组数组改为 {groups,count} 对象信封）。
     * 为什么：MCP 规范 2025-03-26+ 要求工具结构化返回落进 type:"object" 的 outputSchema，
     * 官方 SDK 的 zod 严格校验（zcode 真机 E2E 实测断连判例）——裸数组顶层声明不了合法
     * outputSchema。该工具 2026-11-19 才面世、MCP 面消费方可控，直接改形；REST 命令面板
     * /api/infrastructure/search 不走这条链，不受影响。空关键词/无权限域时
     * {groups:[],count:0} 而非报错（与命令面板一致）。
     */
    private static Map<String, Object> unifiedSearchOutputSchema() {
        Map<String, Object> itemProperties = new LinkedHashMap<String, Object>();
        itemProperties.put("objectType", property("string",
                "对象类型（如 CONNECTION / CONFIG / PLATFORM_LINK / RESOURCE / SOURCE——"
                        + "CONFIG 走活桥：配置坐标实时查配置中心目录，仅坐标不触内容；"
                        + "RESOURCE/SOURCE 行按本 key 的授权来源集过滤，授权外/判据不可得时不出组）"));
        itemProperties.put("objectKey", property("string", "对象键"));
        itemProperties.put("title", property("string", "标题"));
        itemProperties.put("subtitle", property("string", "副标题"));
        itemProperties.put("environment", property("string", "环境"));
        itemProperties.put("productType", property("string", "产品类型"));
        itemProperties.put("healthState", property("string", "健康状态"));
        Map<String, Object> groupProperties = new LinkedHashMap<String, Object>();
        groupProperties.put("objectType", property("string", "分组类型"));
        groupProperties.put("label", property("string", "分组展示名"));
        groupProperties.put("items", arrayOfObjects(itemProperties, "命中条目", "该分组的命中条目"));
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("groups", arrayOfObjects(groupProperties, "objectType 分组",
                "按 objectType 分组的命中结果（无关键词或无可检索域时为空数组）"));
        properties.put("count", integerProperty("groups 内条目总数（各分组 items 数之和；空态为 0——不是分组数）"));
        return objectSchema(properties, "action=search：分组命中信封");
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> descriptors = new ArrayList<Map<String, Object>>();
        for (McpToolDefinition definition : tools.values()) {
            descriptors.add(definition.toDescriptor());
        }
        return descriptors;
    }

    /**
     * 工具定义本身（不是协议描述符）。给运营面板用：面板要的是「有哪些动作、哪些是写」，
     * 以及 2026-11-20 起透传的 inputSchema（面板工具册展示参数面，与协议描述符同一份定义）。
     * 返回不可变列表，防止调用方顺手改工具面。
     */
    public List<McpToolDefinition> listDefinitions() {
        return Collections.unmodifiableList(new ArrayList<McpToolDefinition>(tools.values()));
    }

    public McpToolDefinition find(String name) {
        return tools.get(name);
    }
}
