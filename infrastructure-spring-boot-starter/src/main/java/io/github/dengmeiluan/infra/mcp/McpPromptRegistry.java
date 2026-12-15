package io.github.dengmeiluan.infra.mcp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP v3.5 提示词面（{@code prompts/list} + {@code prompts/get}）。
 *
 * <p>全面升级为 v2 一站式工具入口（置顶 {@code infra_topology.app-dependencies}、
 * {@code infra_resources.table-inspect/database-schema-diff}、{@code infra_configs.diff}），
 * 并根治旧版空参向 {@code productTypes} 填入非法中文占位符的 Bug。</p>
 */
public final class McpPromptRegistry {

    public static final String WHERE_AVAILABLE = "infra_where_service_available";
    public static final String COMPARE_ENVIRONMENTS = "infra_compare_config_environments";
    public static final String PRODUCTION_RISK = "infra_production_change_risk";
    public static final String TROUBLESHOOT_CONNECTION = "infra_troubleshoot_connection";
    public static final String LOCATE_RESOURCE = "infra_locate_resource";
    public static final String INSPECT_METADATA = "infra_inspect_data_metadata";
    public static final String EXPORT_TO_DBX = "infra_export_connections_to_dbx";
    public static final String CONNECTION_INVENTORY = "infra_connection_resource_inventory";
    public static final String METADATA_FRESHNESS = "infra_metadata_freshness";
    public static final String APP_DEPENDENCIES = "infra_app_dependencies";
    public static final String SRE_INCIDENT_TRIAGE = "sre-incident-triage";
    public static final String ENV_DRIFT_AUDIT = "env-drift-audit";
    public static final String CHANGE_BLAST_RADIUS = "change-blast-radius";
    public static final String CONNECTION_HEALTH_CHECK = "connection-health-check";

    private McpPromptRegistry() {
    }

    public static List<Map<String, Object>> list() {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        rows.add(prompt(APP_DEPENDENCIES,
                "一跳查询某业务应用依赖的全部配置、DB/Redis/MQ 连接与托管资源摘要（只读）。",
                argument("appName", "应用名（如 quotehub-backend）", true),
                argument("environment", "限定环境（dev/qa/uat/prod），可缺省", false)));
        rows.add(prompt(SRE_INCIDENT_TRIAGE, "用 infra_diagnose 一跳分诊报警、表名、Topic、地址或服务线索（只读）。",
                argument("clue", "故障线索或自然名", true), argument("environment", "可选环境", false)));
        rows.add(prompt(ENV_DRIFT_AUDIT, "用 infra_diagnose 一跳审计两个授权环境的配置与资源漂移（只读）。",
                argument("target", "服务、资源或连接自然名", true), argument("leftEnvironment", "左环境", true),
                argument("rightEnvironment", "右环境", true)));
        rows.add(prompt(CHANGE_BLAST_RADIUS, "评估重启连接、修改配置或变更资源前的服务影响面（只读）。",
                argument("target", "服务、资源或连接标识", true), argument("environment", "可选环境", false)));
        rows.add(prompt(CONNECTION_HEALTH_CHECK, "汇总授权环境内连接健康态与陈旧探活线索（只读）。",
                argument("environment", "可选环境", false)));
        rows.add(prompt(WHERE_AVAILABLE,
                "定位某个服务/资源在哪些环境可用（优先用 infra_search + infra_connections + infra_resources 只读交叉检索）。",
                argument("service", "服务名 / 资源名 / 关键词", true),
                argument("productType", "可选产品类型枚举（MYSQL/POSTGRESQL/KAFKA/REDIS）", false)));
        rows.add(prompt(COMPARE_ENVIRONMENTS,
                "按 Data ID 或环境对比两套配置差异（infra_configs.diff，支持直接传 leftEnvironment/rightEnvironment 自动解析命名空间）。",
                argument("dataId", "要对比的 Data ID", true),
                argument("leftEnvironment", "左侧环境（如 qa）或命名空间 ID", true),
                argument("rightEnvironment", "右侧环境（如 uat）或命名空间 ID", true),
                argument("group", "可选分组名", false)));
        rows.add(prompt(PRODUCTION_RISK,
                "评估某次操作是否会触碰生产环境（只读核查；生产写与删在代码层硬禁）。",
                argument("tool", "拟调用工具名", true),
                argument("action", "拟调用动作名", true),
                argument("target", "目标对象标识", true)));
        rows.add(prompt(TROUBLESHOOT_CONNECTION,
                "排查连接异常：查健康四态、最近验证时间与逆向影响面（infra_connections + infra_topology）。",
                argument("connection", "连接名 / 实例坐标 / 关键词", true),
                argument("environment", "可选环境", false)));
        rows.add(prompt(LOCATE_RESOURCE,
                "跨环境定位库/表/Topic/索引（infra_resources.search + hosting）。",
                argument("resource", "资源名或关键词", true),
                argument("productType", "可选产品类型枚举", false),
                argument("environment", "可选环境", false)));
        rows.add(prompt(INSPECT_METADATA,
                "一站式数据面只读侦察（table-inspect / database-inspect / topic-health / index-inspect / redis-key-probe）。",
                argument("resource", "表名 / 库名 / Topic 名 / 索引名", true),
                argument("productType", "可选产品类型枚举", false),
                argument("environment", "可选环境", false)));
        rows.add(prompt(CONNECTION_INVENTORY,
                "连接资源清册（infra_connections.census 只读汇总；如需刷新测试域陈旧源请用 infra_ops_write.resource-refresh-stale）。",
                argument("environment", "可选环境", false),
                argument("productType", "可选产品类型枚举", false)));
        rows.add(prompt(EXPORT_TO_DBX,
                "导出脱敏只读 DBX 连接配置（infra_connections.dbx-config；永不含密码，生产行需授权 exportToken）。",
                argument("scope", "non-production 或 all", false)));
        rows.add(prompt(METADATA_FRESHNESS,
                "诊断元数据新鲜度并仅刷新非生产陈旧源（census -> dryRun -> confirm）。",
                argument("environment", "可选非生产环境（dev/qa/uat）", false),
                argument("olderThanSeconds", "陈旧阈值秒数（默认 1800）", false)));
        return rows;
    }

    public static List<String> names() {
        List<Map<String, Object>> all = list();
        List<String> out = new ArrayList<String>(all.size());
        for (Map<String, Object> item : all) {
            Object n = item.get("name");
            if (n != null) {
                out.add(String.valueOf(n));
            }
        }
        return Collections.unmodifiableList(out);
    }

    public static Map<String, Object> get(String name, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? new LinkedHashMap<String, Object>() : arguments;
        String description;
        String text;
        if (APP_DEPENDENCIES.equals(name)) {
            String app = value(args, "appName", "{{appName}}");
            String env = value(args, "environment", null);
            description = "一跳查询应用全栈依赖";
            text = "请调用 infra_topology（action=app-dependencies，appName=\"" + app + "\""
                    + (env == null ? "" : "，environments=[\"" + env + "\"]")
                    + "）一次获取该应用关联的全部 Nacos 配置与托管 DB/Redis/MQ 连接；如需进一步查看某表或 Topic 详情，再按需调用 infra_resources。全程只读。";
        } else if (SRE_INCIDENT_TRIAGE.equals(name)) {
            String clue = value(args, "clue", "{{clue}}");
            String env = value(args, "environment", null);
            description = "SRE 一跳故障分诊";
            text = "调用 infra_diagnose(action=triage, query=\"" + clue + "\""
                    + (env == null ? "" : "，environment=\"" + env + "\"")
                    + "），根据 hypotheses/candidates 选择精确目标后继续只读诊断。";
        } else if (ENV_DRIFT_AUDIT.equals(name)) {
            description = "跨环境漂移审计";
            text = "调用 infra_diagnose(action=env-diff, target=\"" + value(args, "target", "{{target}}")
                    + "\"，leftEnvironment=\"" + value(args, "leftEnvironment", "{{leftEnvironment}}")
                    + "\"，rightEnvironment=\"" + value(args, "rightEnvironment", "{{rightEnvironment}}")
                    + "\")，仅返回授权范围内的存在性、MD5 与健康差异，凭据保持脱敏。";
        } else if (CHANGE_BLAST_RADIUS.equals(name)) {
            String env = value(args, "environment", null);
            description = "变更爆炸半径评估";
            text = "调用 infra_diagnose(action=blast-radius, target=\"" + value(args, "target", "{{target}}")
                    + "\"" + (env == null ? "" : "，environment=\"" + env + "\"")
                    + ") 汇总受影响服务、配置引用与环境分布，再决定是否需要人工变更评审。";
        } else if (CONNECTION_HEALTH_CHECK.equals(name)) {
            description = "连接健康检查";
            text = "调用 infra_connections(action=census, detail=\"summary\", onlyStale=true, limit=15"
                    + (args.get("environment") == null ? "" : "，environments=[\"" + value(args, "environment", "") + "\"]")
                    + "），优先处理 topIssues/topStale。";
        } else if (WHERE_AVAILABLE.equals(name)) {
            String service = value(args, "service", "{{service}}");
            String productType = value(args, "productType", null);
            description = "定位服务在哪些环境可用";
            text = "请用 infra_connections（action=list，keyword=\"" + service + "\""
                    + productTypeArg(productType)
                    + "）检索连接目录，并用 infra_resources（action=search，keyword=\"" + service + "\""
                    + productTypeArg(productType)
                    + "）检索资源目录，按 environment 汇总各环境实例与库表可用性。只做只读检索，禁止写动作。";
        } else if (COMPARE_ENVIRONMENTS.equals(name)) {
            String dataId = value(args, "dataId", "{{dataId}}");
            String left = value(args, "leftEnvironment", value(args, "leftNamespaceId", "{{leftEnvironment}}"));
            String right = value(args, "rightEnvironment", value(args, "rightNamespaceId", "{{rightEnvironment}}"));
            String group = value(args, "group", null);
            description = "跨环境对比配置差异";
            text = "请调用 infra_configs（action=diff，leftEnvironment=\"" + left + "\"，rightEnvironment=\"" + right
                    + "\"，leftDataId=\"" + dataId + "\"" + (group == null ? "" : "，group=\"" + group + "\"")
                    + "）。先核对 paired 是否为 true（false 表示未配上对，绝非两边相同）；密码行已脱敏为 ******。只读不写。";
        } else if (PRODUCTION_RISK.equals(name)) {
            String tool = value(args, "tool", "{{tool}}");
            String action = value(args, "action", "{{action}}");
            String target = value(args, "target", "{{target}}");
            description = "评估生产变更风险";
            text = "评估 " + tool + "." + action + "（目标：" + target + "）：先用只读工具核实目标实际环境；"
                    + "注意区分只读导出（如 dbx-config，请参见 infra_export_connections_to_dbx，不是写操作）与写动作；"
                    + "若写/删任一侧落在生产环境，直接告知「代码层硬禁生产写与删，不存在绕过方式」；非生产需 allowWrite + 对应权限 + confirm=true。";
        } else if (TROUBLESHOOT_CONNECTION.equals(name)) {
            String connection = value(args, "connection", "{{connection}}");
            String env = value(args, "environment", null);
            description = "排查异常连接";
            text = "先调用 infra_connections（action=list，keyword=\"" + connection + "\""
                    + (env == null ? "" : "，environments=[\"" + env + "\"]")
                    + "）核查是否已纳管及 healthState/verifiedAt；再用 infra_topology（action=connection-impact，connectionId=...）查看受影响业务配置与资源。全程只读，生产写与删代码层硬禁。";
        } else if (LOCATE_RESOURCE.equals(name)) {
            String resource = value(args, "resource", "{{resource}}");
            String productType = value(args, "productType", null);
            String env = value(args, "environment", null);
            description = "跨环境定位资源";
            text = "调用 infra_resources（action=search，keyword=\"" + resource + "\""
                    + productTypeArg(productType)
                    + (env == null ? "" : "，environments=[\"" + env + "\"]")
                    + "），拿到 resourceKey 后调 infra_resources（action=hosting，resourceKey=...）确认真实托管实例。全程只读。";
        } else if (INSPECT_METADATA.equals(name)) {
            String resource = value(args, "resource", "{{resource}}");
            String productType = value(args, "productType", null);
            String env = value(args, "environment", null);
            description = "一站式数据面只读侦察";
            text = "按资源类型直接选用一站式只读动作：表用 infra_resources(action=table-inspect, tableName=\"" + resource
                    + "\")；库用 database-inspect；Topic 用 topic-health(includeClients=true)——注意分区数在 get 返回的 locations[].safeAttributes.partitionCount（topic-config 里没有），全部关联消费组见 detail-panels「关联消费组」段（50 组上限，可能截断）；"
                    + "ES/Milvus 用 index-inspect；Redis 用 infra_connections(action=redis-key-probe，仅查元信息不读取键值内容，生产只读放行，仅环境空白或未知时 fail-closed 拦截)"
                    + (productType == null ? "" : "（productType=" + productType + "）")
                    + (env == null ? "" : "（environment=" + env + "）") + "。写操作一律硬禁。";
        } else if (CONNECTION_INVENTORY.equals(name)) {
            String env = value(args, "environment", null);
            String productType = value(args, "productType", null);
            description = "连接资源清册";
            text = "调用 infra_connections（action=census"
                    + (env == null ? "" : "，environments=[\"" + env + "\"]")
                    + productTypeArg(productType)
                    + "）一次汇总全部连接的资源覆盖、reachable 三态、unknownByProduct 分布与扫描新鲜度（注意 UNKNOWN 表示未采集而不是 0；不要逐条调用 related）；如需刷新非生产陈旧源，请使用 infra_ops_write（action=resource-refresh-stale，先 dryRun=true）。";
        } else if (EXPORT_TO_DBX.equals(name)) {
            String scope = value(args, "scope", "non-production");
            description = "导出脱敏 DBX 配置";
            text = "调用 infra_connections（action=dbx-config，scope=" + scope
                    + "）导出只读连接配置（文件永不含密码，生产行标 read_only=true；默认 non-production 仅测试域免额外授权）；"
                    + "包含生产连接时需同时满足三层授权：infra:connection:export-production 权限、allowed-cidrs 来源网段限制、管理员签名签发的一次性 exportToken。";
        } else if (METADATA_FRESHNESS.equals(name)) {
            String env = value(args, "environment", "qa");
            String olderThan = value(args, "olderThanSeconds", "1800");
            description = "元数据新鲜度诊断与定向刷新";
            text = "先调 infra_connections（action=census，environments=[\"" + env + "\"]，freshnessWindowSeconds="
                    + olderThan + "）查看 summary.freshness（注意 neverScanned 表示从未扫描，绝不等同于刚扫过；区分数据陈旧与 refresh-policy 的 stale-refresh-enabled / resource-catalog.enabled 开关关闭）；"
                    + "再调 infra_ops_write（action=resource-refresh-stale，environments=[\"" + env
                    + "\"]，olderThanSeconds=" + olderThan + "，dryRun=true）预演，确认后设 confirm=true 执行（prod 触发 -32003 硬拒；超长任务转异步 ASYNC_ACCEPTED，支持 tasks/cancel 置 cancelled）。";
        } else {
            return null;
        }

        Map<String, Object> content = new LinkedHashMap<String, Object>();
        content.put("type", "text");
        content.put("text", text);
        Map<String, Object> msg = new LinkedHashMap<String, Object>();
        msg.put("role", "user");
        msg.put("content", content);

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("description", description);
        out.put("messages", Collections.singletonList(msg));
        return out;
    }

    private static String productTypeArg(String productType) {
        if (productType == null || productType.trim().isEmpty()) {
            return "";
        }
        return "，productTypes=[\"" + productType.trim().toUpperCase(java.util.Locale.ROOT) + "\"]";
    }

    private static String value(Map<String, Object> args, String key, String fallback) {
        Object raw = args.get(key);
        if (raw == null) {
            return fallback;
        }
        String text = String.valueOf(raw).trim();
        return text.isEmpty() ? fallback : text;
    }

    private static Map<String, Object> prompt(String name, String description, Map<String, Object>... arguments) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("name", name);
        row.put("description", description);
        List<Map<String, Object>> argList = new ArrayList<Map<String, Object>>();
        if (arguments != null) {
            Collections.addAll(argList, arguments);
        }
        row.put("arguments", argList);
        return row;
    }

    private static Map<String, Object> argument(String name, String description, boolean required) {
        Map<String, Object> arg = new LinkedHashMap<String, Object>();
        arg.put("name", name);
        arg.put("description", description);
        arg.put("required", Boolean.valueOf(required));
        return arg;
    }
}
