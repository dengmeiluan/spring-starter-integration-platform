package io.github.dengmeiluan.infra.mcp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 提示词面（P3）：{@code prompts/list} + {@code prompts/get}。
 *
 * <h3>为什么是「真实有用的引导」而不是一堆模板</h3>
 * 提示词在这里的职责不是替模型写答案，而是把**本服务擅长的问题**变成
 * 一句可以直接执行的话——模型的工具编排能力很强，弱的是「不知道这里有什么」。
 * 前三条（P3）覆盖：服务可用性（跨环境定位）、配置差异（按 Data ID 对比）、
 * 变更风险（生产要不要动）；2026-11-19 P1 再补两条排障向：连接排障
 * （{@link #TROUBLESHOOT_CONNECTION}）、资源定位（{@link #LOCATE_RESOURCE}）——
 * 外部接入方最高频的两类「东西连不上/找不到」问题。它们共同的前提是：
 * 答案必须来自工具调用，不能凭空回答。
 *
 * <p>参数一律「可缺省即缺省」：{@code get} 时缺参数不报错，而是把可选参数留成
 * 占位符（{@code {{service}}}），让模型自己追问或从上下文补——这是提示词与
 * 工具调用的根本差别：工具缺参数必须失败（错调用有副作用），提示词缺参数只是不具体。
 *
 * <p>每条都**显式包含「生产写被硬禁」**的措辞：模型看到提示词就会去尝试，
 * 而它撞一次 403 再解释的成本远高于一开始就知道边界。
 */
public final class McpPromptRegistry {

    /** 「某个服务在哪些环境可用」。 */
    public static final String WHERE_AVAILABLE = "infra_where_service_available";
    /** 「按 Data ID 对比两套环境配置」。 */
    public static final String COMPARE_ENVIRONMENTS = "infra_compare_config_environments";
    /** 「生产要不要动」。 */
    public static final String PRODUCTION_RISK = "infra_production_change_risk";
    /** 「一条连接连不上，怎么用 MCP 工具定位」（2026-11-19 P1）。 */
    public static final String TROUBLESHOOT_CONNECTION = "infra_troubleshoot_connection";
    /** 「跨环境找一个资源」（2026-11-19 P1）。 */
    public static final String LOCATE_RESOURCE = "infra_locate_resource";
    /**
     * 「数据面元数据侦察」（2026-11-23 v3.3）：把用户真实会问的一串问题
     * （表在哪个实例 / 预估行数 / 表结构 / 索引 / Topic 分区与消费者在线 / Redis key 存在与类型）
     * 串成一条可执行的只读链路，避免模型自己拼错工具或漏掉必须的第二次调用。
     */
    public static final String INSPECT_METADATA = "infra_inspect_data_metadata";
    /**
     * 「把（含生产的）连接导入我自己的 DBX」——2026-11-24 v3.30 生产导出授权落地后补的导引。
     *
     * <p>为什么必须单列：AI 看到「生产」二字会直接答「代码层硬禁」——那对**写**成立，
     * 对**只读导出**不成立（本仓已判过同类「文档说谎」）。这里把三层限制与两条体验路径
     * 写清楚，避免模型把「不能写」误推广成「拿不到坐标」。
     */
    public static final String EXPORT_TO_DBX = "infra_export_connections_to_dbx";
    /**
     * 「全量连接资源清册」（2026-11-25）：用户要「逐连接核对资源是否正常生成」，
     * 清册已是只读动作 census；这条提示词把「怎么读三态/汇总/零资源」讲清楚，
     * 避免模型把 UNKNOWN 读成 0，或去逐条 related 打 N 次往返。
     */
    public static final String CONNECTION_INVENTORY = "infra_connection_resource_inventory";

    /** 2026-11-25（2.0.166）：元数据新鲜度诊断与只刷旧源。 */
    public static final String METADATA_FRESHNESS = "infra_metadata_freshness";

    private McpPromptRegistry() {
    }

    /** {@code prompts/list} 的条目（name / description / arguments）。 */
    public static List<Map<String, Object>> list() {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        rows.add(prompt(WHERE_AVAILABLE,
                "定位某个服务/资源在哪些环境可用：先用连接目录与资源目录交叉检索，"
                        + "再按环境汇总可用性。只读，不含生产写。",
                argument("service", "服务名 / 资源名 / 关键词", true),
                argument("productType", "产品类型枚举名（如 MYSQL / KAFKA），可缺省", false)));
        rows.add(prompt(COMPARE_ENVIRONMENTS,
                "按 Data ID 对比两套环境的配置差异：用服务配置中心的 diff 动作，"
                        + "并明确区分「没配上对」与「两边一样」。只读。",
                argument("dataId", "要对比的 Data ID", true),
                argument("leftNamespaceId", "左侧（通常是基线环境）命名空间 ID", true),
                argument("rightNamespaceId", "右侧（通常是变更环境）命名空间 ID", true),
                argument("group", "分组名，可缺省表示不限", false)));
        rows.add(prompt(PRODUCTION_RISK,
                "判断一次变更会不会碰生产：先用工具查目标环境与既有行，再给出结论。"
                        + "注意生产写的结论是固定的「不可以」——本服务在代码层硬禁，"
                        + "不存在绕过方式，也不需要再尝试写动作。",
                argument("tool", "拟调用的工具名（如 infra_platform_links）", true),
                argument("action", "拟调用的动作（如 update / refresh）", true),
                argument("target", "目标对象描述（连接名 / 资源键 / 链接 id 或环境）", true)));
        // 2026-11-19 P1：排障向两条。风格与前三条一致：答案必须来自工具调用、
        // 只读为主、显式带生产写硬禁措辞。
        rows.add(prompt(TROUBLESHOOT_CONNECTION,
                "排查一条连不通/状态异常的连接：用连接目录检索定位，读健康结论四态"
                        + "与最近验证时间，区分「没纳管」「配置坏了」「连通性问题」。"
                        + "只读排查；refresh 是写动作，生产刷新被代码硬禁。",
                argument("connection", "连接名 / 实例坐标 / 关键词", true),
                argument("environment", "限定环境，可缺省表示全环境", false)));
        rows.add(prompt(LOCATE_RESOURCE,
                "跨环境定位一个资源（库/表/Topic/索引）：用资源目录 BM25 检索并按环境汇总"
                        + "位置，再与连接目录交叉确认各环境是否已纳管连接。只读，不含生产写。",
                argument("resource", "资源名 / 表名 / Topic 名 / 关键词", true),
                argument("productType", "产品类型枚举名（如 MYSQL / KAFKA），可缺省", false),
                argument("environment", "只看某个环境，可缺省表示全环境", false)));
        rows.add(prompt(INSPECT_METADATA,
                "数据面元数据侦察（只读）：定位一个库表/Topic/Redis key 的实例归属、"
                        + "数据量估算、结构与索引、Topic 分区与消费者在线、key 是否存在与类型。"
                        + "生产只读观测放行，生产写全部硬禁。",
                argument("resource", "表名 / Topic 名 / Redis key / 资源名", true),
                argument("productType", "产品类型枚举名（MYSQL / POSTGRESQL / KAFKA / REDIS），可缺省", false),
                argument("environment", "只看某个环境，可缺省表示全环境", false)));
        rows.add(prompt(CONNECTION_INVENTORY,
                "连接资源清册（只读）：一次调用列出每条连接的资源生成情况（有/零/未入表）"
                        + "与目录健康、最近校验可达性，行内 metadataGroups 报七组元数据"
                        + "（identity/coordinates/environment/endpoint/health/credential/resource）"
                        + "的存在位、summary.composition 给齐全/缺失统计，行内 scan 给最近一次扫描事实"
                        + "（fresh/stale/neverScanned、lastSuccessAt、nextAttemptAfter），"
                        + "回答「哪些连接没生成资源、哪些元数据不全、哪些元数据旧了」并按环境/产品汇总。"
                        + "看到旧了要更新时用 infra_resources.refresh-stale（先 dryRun 看计划，再 confirm 执行；"
                        + "只接受 dev/qa/uat，最旧优先限量重扫，退避中的失败源跳过）——不要为此全量重扫。"
                        + "生产只读观测；生产写全部硬禁。",
                argument("environment", "只看某个环境（如 qa / uat），可缺省表示作用域内全部", false),
                argument("productType", "产品类型枚举名（如 MYSQL / ROCKETMQ），可缺省", false),
                argument("maxConnections", "扫描上限（默认 500、上限 2000）", false)));
        rows.add(prompt(EXPORT_TO_DBX,
                "把连接（可含生产）导出成 DBX 可直导配置并保持生产只读："
                        + "说明导出是**只读坐标**（不含密码），生产行需超管权限 + 允许网段"
                        + "（机器调用再加 RSA 签名），以及 MCP 侧默认只出测试域、拿生产要一次性 exportToken。",
                argument("scope", "all（含生产，需授权）或 non-production（仅测试域，默认可用）", false)));
        rows.add(prompt(METADATA_FRESHNESS,
                "元数据新鲜度诊断与只刷旧源（只读诊断 + 测试域定向重扫）：先用 census 看"
                        + "fresh/stale/neverScanned/failing（partial/failed 分列；fresh 含最近成功的 PARTIAL，"
                        + "freshBasis 标明依据）与最老年龄，再用 refresh-stale 的 dryRun 拿计划，"
                        + "确认后只刷最旧的一小批；生产只读观测、生产写硬禁。",
                argument("environment", "只看某个环境（如 qa / uat），可缺省表示作用域内全部", false),
                argument("olderThanSeconds", "陈旧窗口秒数（默认 1800，范围 60–86400）", false)));
        return rows;
    }

    /**
     * {@code prompts/get}。
     *
     * @param name      提示词名
     * @param arguments 参数表（可为 null）
     * @return MCP 形状的 get 结果；名字不认识时返回 null（调用方报 -32602）
     */
    public static Map<String, Object> get(String name, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? new LinkedHashMap<String, Object>() : arguments;
        String description;
        String text;
        if (WHERE_AVAILABLE.equals(name)) {
            String service = value(args, "service", "{{service}}");
            String productType = value(args, "productType", "（不限产品类型）");
            description = "定位服务在哪些环境可用";
            text = "请用 infra_connections（action=list，keyword 填「" + service + "」）"
                    + "检索连接目录" + productTypeHint(productType) + "；"
                    + "再用 infra_resources（action=search，keyword 填「" + service + "」）检索资源目录。"
                    + "然后回答：这个服务在哪些环境（environment 字段）出现过，各自对应哪些实例/库表，"
                    + "以及有没有哪个环境只在资源目录里有、连接目录里没有（那说明配置没纳管）。"
                    + "只做只读检索：不要调用任何写动作。";
        } else if (COMPARE_ENVIRONMENTS.equals(name)) {
            String dataId = value(args, "dataId", "{{dataId}}");
            String left = value(args, "leftNamespaceId", "{{leftNamespaceId}}");
            String right = value(args, "rightNamespaceId", "{{rightNamespaceId}}");
            String group = value(args, "group", null);
            description = "按 Data ID 对比两套环境的配置差异";
            text = "请用 infra_config_center（action=diff）对比配置："
                    + (left.startsWith("{{") || right.startsWith("{{")
                            ? "**先**用 infra_config_center（action=list-namespaces）拿真实 namespaceId 与 "
                            + "environment 字段——生产命名空间 id 常不是字面「prd」（如 intl-prd / xxx-prd），"
                            + "不要凭环境名猜 id，猜错会 CONFIG_NOT_FOUND；再按下面参数调用。"
                            : "")
                    + "leftNamespaceId=" + left + "，rightNamespaceId=" + right + "，"
                    + "leftDataId=" + dataId + "，rightDataId=" + dataId
                    + (group == null ? "" : "，group=" + group) + "。"
                    + "拿到结果后：①先看 paired 字段——paired=false 表示两边没配上对，"
                    + "**绝不能解释成「两边一样」**，而要说明配对失败的原因并建议显式给 rightDataId；"
                    + "②paired=true 时按 diff 逐条列出差异并判断影响面；③只读取原文，不要尝试写入。"
                    + "生产侧读取：调用方的 key 必须显式圈 prod 环境且持 "
                    + "infra:connection:export-production（否则 -32003 并给出授权路径）；"
                    + "回包已按生产纪律脱敏——密码类一律 ******，回答里不要声称「拿不到值」，"
                    + "而是说明「密钥按安全策略打码，键名与结构完整」；连接坐标（host/user）按 key 档位可见。";
        } else if (PRODUCTION_RISK.equals(name)) {
            String tool = value(args, "tool", "{{tool}}");
            String action = value(args, "action", "{{action}}");
            String target = value(args, "target", "{{target}}");
            description = "判断一次变更会不会碰生产";
            text = "我要评估一个变更：" + tool + "." + action + "，目标「" + target + "」。"
                    + "（先分清动作类型：若这是**只读导出**如 dbx-config，它不写任何状态、文件不含密码，"
                    + "生产行会被标只读——那属于「可授权」而非「硬禁」，按 infra_export_connections_to_dbx 说明；"
                    + "下面针对的是**写**动作。）请按顺序做："
                    + "①用只读工具查清目标对象**实际所在的环境**（连接目录 keyword 检索 / "
                    + "infra_resources 的 detail 看 locations；不要相信请求参数里自报的环境）；"
                    + "②如果任何一侧落在生产（prod/prd/production/pro 及其带序号/前缀的变体），"
                    + "直接给结论「不可以」并说明是本服务代码层的硬禁，不存在配置开关；"
                    + "③如果都在非生产，再说明需要哪些条件（allow-write、对应权限串、confirm=true）；"
                    + "④不要尝试直接发起写调用去「试试看」——试错本身会被审计记录。";
        } else if (TROUBLESHOOT_CONNECTION.equals(name)) {
            String connection = value(args, "connection", "{{connection}}");
            String environment = value(args, "environment", null);
            description = "排查一条连不通的连接";
            text = "要排查的连接：「" + connection + "」"
                    + (environment == null ? "（不限环境）" : "（environment=" + environment + "）")
                    + "。请按顺序做：①用 infra_connections（action=list，keyword 填「"
                    + connection + "」" + (environment == null ? "" : "，environments=[\"" + environment + "\"]")
                    + "）检索连接目录，先确认这条连接**是否已纳管**——目录里没有就是没纳管，"
                    + "不是「连不上」；②找到后读该行的 healthState（HEALTHY=可直接取用 / "
                    + "DEGRADED=连通或权限受损 / BLOCKED=当前拿不到可用配置 / UNKNOWN=未验证）"
                    + "与 verifiedAt（最近验证时间），判断是配置缺失还是连通性问题；"
                    + "③需要更多细节时读资源 infra://connections/{id}（id 从目录行拿）；"
                    + "④给出结论与下一步（补纳管 / 修配置 / 换凭据 / 找平台方），"
                    + "并注明每条结论来自哪次工具调用。只做只读排查：refresh 是写动作"
                    + "（需 allow-write + infra:connection:refresh + confirm=true），"
                    + "且生产环境的刷新被本服务代码硬禁——排障阶段不要尝试任何写调用。";
        } else if (INSPECT_METADATA.equals(name)) {
            String resource = value(args, "resource", "{{resource}}");
            String productType = value(args, "productType", "（不限产品类型）");
            String environment = value(args, "environment", null);
            description = "数据面元数据侦察（只读）";
            String nl = System.lineSeparator();
            text = "请按下面的顺序用 MCP 只读工具回答，**不要跳过中间步骤，也不要编造手上没有的信息**：" + nl
                    + "① infra_resources（action=search，keyword=「" + resource + "」"
                    + (environment == null ? "" : "，environment=" + environment) + "）"
                    + "先定位资源与它所在的 environment/instance；" + nl
                    + "② infra_resources（action=get，resourceKey=上一步的 resourceKey）拿 locations 与 structureVariants；" + nl
                    + "③ 若是 TABLE：infra_resources（action=table-metadata，structureVariantId=结构变体 id）"
                    + "读列/索引/DDL，并读 estimatedRows——它是 statistics 目录（MySQL "
                    + "information_schema.TABLE_ROWS / PG pg_class.reltuples）的**采样估算**，"
                    + "回答必须说「约 N 行」并注明口径；estimatedRows 为 null 时答「统计不可得」，"
                    + "**绝不能说 0 行**；**跨环境对比时加 environment 参数**（如 qa 与 prod 各调一次——"
                    + "不带 environment 会在族内自动 fail-over，可能拿到别的环境）；" + nl
                    + "④ 「在哪个实例」直接读 get 的 **locations[]**（environment / instanceId / "
                    + "instanceName / registrationAlias / namespaceId / group / dataId）逐条回答；"
                    + "需要可点链接时：ALIYUN 资源目录与 SELF_HOSTED 集群用 console-link 拿厂商直链；"
                    + "Nacos 配置解析来的资源在宿主配置了 infrastructure.console-base-url 时，"
                    + "console-link 返回**本控制台资源详情深链**（…?resourceKey=…）；未配置则如实答"
                    + "「宿主未配置控制台基址」——返回 CONSOLE_LINK_UNAVAILABLE 不是「无权」；"
                    + "端点坐标用 relatedConnections[].id 调 infra_connections（action=get）取 "
                    + "endpointSummary（受限 key 可能为 null，null=本 key 无权看，不是「没有」）；" + nl
                    + "⑤ 若是 TOPIC：**分区数/副本数读 infra_resources（action=get）返回的 "
                    + "locations[].safeAttributes.partitionCount / replicaCount**（目录扫描时"
                    + "写入，不要指望 topic-config）；保留期/压缩等配置用 "
                    + "infra_resources（action=topic-config）；**该 topic 的全部关联消费组**"
                    + "（含各组状态/成员数/堆积）用 infra_resources（action=detail-panels，"
                    + "resourceKey=本 topic）里的「关联消费组」段——最多列 50 组，超限会附截断说明，"
                    + "「没命中」不等于「没有」；单组的分区级明细再走 "
                    + "infra_resources（action=consumer-group-detail，resourceKey=消费组资源键）；"
                    + "**跨环境对比分区数时给 detail-panels 加 environment**（同一 topic 在 qa 与 prod 的"
                    + "分区数可以不同，各调一次再比）；" + nl
                    + "⑥ 若是 REDIS：infra_connections（action=redis-key-probe，connectionId+key）"
                    + "只发 EXISTS/TYPE/TTL 三个 O(1) 只读命令——**只回存在性/类型/TTL，不回键值内容**；"
                    + "因此生产连接同样可用（回执会注明「生产只读探测：不读取键值内容」）；"
                    + "只有环境空白/未知才返回 POLICY_BLOCKED（fail-closed），那是策略不是故障。" + nl
                    + "全程只读：不要调用 refresh / publish / delete / update 等写动作。";
        } else if (CONNECTION_INVENTORY.equals(name)) {
            String environment = value(args, "environment", null);
            String productType = value(args, "productType", null);
            String maxConnections = value(args, "maxConnections", "500");
            description = "连接资源清册（只读）";
            String nl = System.lineSeparator();
            text = "要回答「每条连接是否正常生成了资源 / 哪些连接没生成资源」。"
                    + "用 infra_connections（action=census，maxConnections=" + maxConnections
                    + (environment == null ? "" : "，environments=[\"" + environment + "\"]")
                    + (productType == null ? "" : "，productTypes=[\"" + productType + "\"]")
                    + "）一次取全，**不要**逐条 related（N 条连接 = N 次往返）。" + nl
                    + "读法：① summary.withResources / zeroResources / unknownResources 三态分开报；"
                    + "② resourceStatus=GENERATED(count>0) / ZERO(count==0) / UNKNOWN(计数未入物化表，"
                    + "resourceCount=null)——**UNKNOWN 不是 0**，要说明「该产品无扫描器/尚未入表」；"
                    + "unknownByProduct 直接给分布；③ reachable 只在 lastVerifiedAt 存在时有值，"
                    + "null=从未校验（不是不可达）；healthState 是目录健康，不是可达；" + nl
                    + "④ 想追单条：related（connectionId，limit≤500）看具体资源与配置；"
                    + "测试域连接要可达真值可 verify（只读探针，生产 fail-closed）；"
                    + "⑤ 作用域是硬边界：显式环境/命名空间超出本 key 授予范围会回 -32602（报允许集），"
                    + "不会降级为不过滤；⑥ 超过 2s 会转 ASYNC_ACCEPTED（error.data.taskId）并可取消。" + nl
                    + "全程只读：不要调用 refresh/publish/delete/update。";
        } else if (EXPORT_TO_DBX.equals(name)) {
            String scope = value(args, "scope", "all");
            description = "把连接导出成 DBX 可直导配置（生产只读）";
            String nl = System.lineSeparator();
            text = "用户想把连接导入自己的 DBX（scope=" + scope + "）。先讲清三条边界，再给可执行路径：" + nl
                    + "① **导出不是写操作**：文件里只有端点坐标与环境标签，**永远不含密码**；"
                    + "生产行会被标成 read_only=true / is_production=true（DBX 侧任何写入都会被 "
                    + "CONNECTION_READ_ONLY 拦住）。所以「生产写永不允许」与「导出生产坐标」并不冲突。" + nl
                    + "② **生产行需要授权**（三层，缺一即 403 并说明缺哪层）："
                    + "超管权限 infra:connection:export-production；来源 IP 落在服务端 allowed-cidrs；"
                    + "机器调用还必须用本机私钥签名（公钥由服务端签发，私钥只回一次、不落服务端）。" + nl
                    + "③ 两条路径：浏览器超管点一次「导出 → DBX 连接配置（全部连接）」，"
                    + "控制台自动走 OAuth（authorize→token→重试）；"
                    + "指定机器用 console/scripts/dbx-partner-pull.mjs 带私钥签名拉取后直接导入 DBX。" + nl
                    + "④ MCP 侧（infra_connections action=dbx-config）默认**只导出测试域行**，"
                    + "响应里 omittedProduction 如实计数并附可行动 note；要生产坐标须 key 含上述超管权限，"
                    + "且宿主 allow-mcp-production-export=true **或**传入控制台签发的一次性 exportToken"
                    + "（audience=mcp，120s）。" + nl
                    + "⑤ 只需测试域时直接 scope=non-production，不需要任何授权。"
                    + "全程只读：不要调用 refresh/publish/delete/update。";
        } else if (LOCATE_RESOURCE.equals(name)) {
            String resource = value(args, "resource", "{{resource}}");
            String productType = value(args, "productType", null);
            String environment = value(args, "environment", null);
            description = "跨环境定位一个资源";
            text = "要定位的资源：「" + resource + "」" + productTypeHint(productType)
                    + (environment == null ? "（不限环境）" : "（只看 environment=" + environment + "）")
                    + "。请按顺序做：①用 infra_resources（action=search，keyword 填「"
                    + resource + "」" + productTypeHint(productType) + "）检索资源目录（BM25，"
                    + "支持库名/表名/Topic 名/索引名）；②对命中项读 detail 的 locations，"
                    + "按环境汇总「这个资源出现在哪些环境、各自坐标是什么」"
                    + (environment == null ? "" : "（重点看 " + environment + "）") + "；"
                    + "③与连接目录交叉：用 infra_connections（action=list，keyword 填「"
                    + resource + "」）确认相关环境是否已有可用连接——「资源在、连接不在」"
                    + "说明该环境尚未纳管连接，不是资源不存在；④输出「环境 → 资源坐标 → "
                    + "是否已纳管连接」的汇总，并注明每条结论来自哪次工具调用。"
                    + "只做只读检索：不要调用任何写动作（生产写被本服务代码硬禁）。";
        } else if (METADATA_FRESHNESS.equals(name)) {
            String environment = value(args, "environment", null);
            String olderThanSeconds = value(args, "olderThanSeconds", "1800");
            description = "元数据新鲜度诊断与只刷旧源";
            String nl = System.lineSeparator();
            text = "要回答「哪些连接的元数据旧了 / 怎么只刷旧的」"
                    + (environment == null ? "（作用域内全部环境）" : "（只看 environment=" + environment + "）")
                    + "。按顺序做，结论必须来自工具回包：" + nl
                    + "① infra_connections（action=census，maxConnections=500"
                    + (environment == null ? "" : "，environments=[\"" + environment + "\"]")
                    + "）读 summary.freshness：fresh / stale / neverScanned / failing / "
                    + "oldestScanAgeSeconds / windowSeconds；行内 scan 给 scanStatus、lastSuccessAt、"
                    + "scanAgeSeconds、nextAttemptAfter、structureAgeSeconds、fresh、neverScanned。"
                    + "**neverScanned ≠ 刚扫过**；failing = FAILED/PARTIAL；"
                    + "无资源读权时 freshness.available=false——看不见 ≠ 从未扫描。" + nl
                    + "② 有 stale / neverScanned 时，先拿计划：infra_resources（action=refresh-stale，"
                    + "environments=[dev/qa/uat 的子集]，olderThanSeconds=" + olderThanSeconds
                    + "，dryRun=true）——dryRun 只读、不吃 allow-write；"
                    + "读 candidates / selected / truncated 与 rows[].outcome=PLANNED。" + nl
                    + "③ 用户确认后再执行：infra_resources（action=refresh-stale，同参数，"
                    + "confirm=true，且 key 必须 allow-write 并含 infra:resource-locator:config）；"
                    + "回执 refreshed / partial / failed / skippedFresh / skippedBackoff / truncated + 逐行 outcome；"
                    + "完成后重跑 ① 展示 fresh 的增量，别只报「已刷新」。" + nl
                    + "④ 边界：environments 含 prod/未知 → -32003（生产写硬禁，scheduler 侧再兜一道）；"
                    + "生产元数据只由「只读观测」节奏更新；单轮限量（默认 5、上限 20）、退避中的失败源跳过；"
                    + "请求 >2s 会转 ASYNC_ACCEPTED（error.data.taskId），可 notifications/cancelled 取消，"
                    + "3 分钟硬顶。" + nl
                    + "⑤ 节奏解释（宿主可配）：resource-catalog.enabled 是目录扫描总闸；"
                    + "stale-refresh-enabled/fixed-delay/older-than/max-sources 控制「周期只刷旧源」；"
                    + "scan-batch-reuse-ttl-seconds 决定同一来源最迟多久真扫一次。"
                    + "回答时区分「数据旧」与「扫描没开」——后者看 census 里 lastSuccessAt 长期不动 + 所有行都 stale。";
        } else {
            return null;
        }

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("description", description);
        Map<String, Object> message = new LinkedHashMap<String, Object>();
        message.put("role", "user");
        Map<String, Object> content = new LinkedHashMap<String, Object>();
        content.put("type", "text");
        content.put("text", text);
        message.put("content", content);
        result.put("messages", Collections.singletonList(message));
        // resultType 已删（2026-11-21 协议净化）：非 MCP 规范键，zcode 等严格客户端按
        // unrecognized key 拒收；handler 的 withProtocolFields 现在是「剥除」而非「注入」。
        return result;
    }

    /** 未知提示词名的可用清单（错误报文里给，便于直接改）。 */
    public static List<String> names() {
        return Collections.unmodifiableList(Arrays.asList(
                WHERE_AVAILABLE, COMPARE_ENVIRONMENTS, PRODUCTION_RISK,
                TROUBLESHOOT_CONNECTION, LOCATE_RESOURCE,
                INSPECT_METADATA, EXPORT_TO_DBX, CONNECTION_INVENTORY,
                METADATA_FRESHNESS));
    }

    private static String productTypeHint(String productType) {
        return productType == null ? "" : "（productTypes=[" + productType + "]）";
    }

    private static String value(Map<String, Object> args, String key, String fallback) {
        Object value = args.get(key);
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? fallback : text;
    }

    private static Map<String, Object> prompt(String name, String description,
                                              Map<String, Object>... arguments) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("name", name);
        row.put("description", description);
        row.put("arguments", Arrays.asList(arguments));
        return row;
    }

    private static Map<String, Object> argument(String name, String description, boolean required) {
        Map<String, Object> argument = new LinkedHashMap<String, Object>();
        argument.put("name", name);
        argument.put("description", description);
        argument.put("required", Boolean.valueOf(required));
        return argument;
    }
}
