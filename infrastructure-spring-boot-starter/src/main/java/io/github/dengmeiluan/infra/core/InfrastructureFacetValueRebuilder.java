package io.github.dengmeiluan.infra.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * facet 值域重算的纯逻辑部分：维度白名单与中文标签表。落库在
 * {@link InfrastructureFacetValueRebuildService}。
 *
 * <p>DIMENSIONS 必须与 {@code InfrastructureConnectionQuery} 的可筛维度一一对应——
 * 少一个维度就会出现「这个条件筛得了但命令面板搜不到」的不对称，
 * 而用户无从得知哪些能搜哪些不能。此约束由测试锁死。
 *
 * <p><b>唯一的刻意例外是 {@code exportFormats}。</b>它不在 DIMENSIONS 里，
 * 这不是疏漏，不要「补齐」回来：导出格式不是用户浏览连接时的属性，
 * 是导出动作发生时的能力。把 {@code ZIP} / {@code ENV} 这类值放进 suggest
 * 候选只会制造噪音——没有人会靠敲「ZIP」去找一条连接。
 * 其余 14 个可筛维度全部在表内。
 *
 * <p>标签表在此就地定义（而非复用 {@code InfrastructureHealthNarrative}）：
 * 后者只有 reasonCode → 原因文案，**没有**状态码 → 中文显示名的表，
 * 无可复用的同源标签表可指。唯一的例外是 parseStatus——它的中文名在前端
 * {@code connectionsView.ts} 的 {@code STATUS_LABELS} 里已经存在且正在展示给用户，
 * 此处逐字沿用：用户敲的就是他在列表里看到的那四个词，两处不一致等于搜不到。
 */
public final class InfrastructureFacetValueRebuilder {

    /**
     * 与 InfrastructureConnectionQuery 的可筛维度一一对应（exportFormats 除外，理由见类注释），
     * 顺序即 suggest 的分组顺序：先属性、再状态、最后由粗到细的坐标。
     */
    public static final List<String> DIMENSIONS = Collections.unmodifiableList(Arrays.asList(
            "environment", "providerType", "productType", "category",
            "architectureType", "accessMode", "parseStatus", "connectivityStatus",
            "credentialStatus", "healthState",
            "region", "instance", "namespace", "group"));

    /** environment 的键按小写归一（源侧大小写不统一，prod/PROD/Prod 都要命中）。 */
    private static final Map<String, String> ENVIRONMENT_LABELS;
    private static final Map<String, String> HEALTH_STATE_LABELS;
    private static final Map<String, String> CONNECTIVITY_LABELS;
    private static final Map<String, String> ACCESS_MODE_LABELS;
    private static final Map<String, String> ARCHITECTURE_LABELS;
    private static final Map<String, String> PROVIDER_LABELS;
    private static final Map<String, String> PARSE_STATUS_LABELS;
    private static final Map<String, String> CREDENTIAL_STATUS_LABELS;
    private static final Map<String, Map<String, String>> TABLES;

    static {
        Map<String, String> environments = new HashMap<String, String>();
        environments.put("dev", "开发");
        environments.put("qa", "QA");
        environments.put("uat", "UAT");
        environments.put("prd", "生产");
        environments.put("prod", "生产");
        environments.put("production", "生产");
        ENVIRONMENT_LABELS = Collections.unmodifiableMap(environments);

        Map<String, String> healthStates = new HashMap<String, String>();
        healthStates.put("HEALTHY", "正常");
        healthStates.put("DEGRADED", "有损");
        healthStates.put("BLOCKED", "不可用");
        healthStates.put("UNKNOWN", "未验证");
        HEALTH_STATE_LABELS = Collections.unmodifiableMap(healthStates);

        Map<String, String> connectivity = new HashMap<String, String>();
        connectivity.put("NOT_VERIFIED", "尚未验证");
        connectivity.put("VERIFYING", "验证中");
        connectivity.put("REACHABLE", "可达");
        connectivity.put("AUTH_FAILED", "认证失败");
        connectivity.put("PERMISSION_LIMITED", "权限受限");
        connectivity.put("UNREACHABLE", "不可达");
        connectivity.put("POLICY_BLOCKED", "策略阻断");
        connectivity.put("UNSUPPORTED", "暂不支持验证");
        CONNECTIVITY_LABELS = Collections.unmodifiableMap(connectivity);

        Map<String, String> accessModes = new HashMap<String, String>();
        accessModes.put("READ_WRITE", "读写");
        accessModes.put("READ_ONLY", "只读");
        accessModes.put("QUERY_ONLY", "仅查询");
        accessModes.put("METADATA_ONLY", "仅元数据");
        accessModes.put("RESTRICTED", "受限");
        ACCESS_MODE_LABELS = Collections.unmodifiableMap(accessModes);

        Map<String, String> architectures = new HashMap<String, String>();
        architectures.put("DATABASE", "数据库");
        architectures.put("CACHE", "缓存");
        architectures.put("SEARCH", "搜索");
        architectures.put("MESSAGING", "消息队列");
        architectures.put("VECTOR_DATABASE", "向量数据库");
        architectures.put("OBJECT_STORAGE", "对象存储");
        architectures.put("DATA_PIPELINE", "数据管道");
        architectures.put("INTEGRATION", "外部集成");
        ARCHITECTURE_LABELS = Collections.unmodifiableMap(architectures);

        Map<String, String> providers = new HashMap<String, String>();
        providers.put("ALIYUN_MSE", "阿里云 MSE");
        providers.put("TENCENT_MSE", "腾讯云 MSE");
        providers.put("ALIYUN", "阿里云");
        providers.put("TENCENT_CLOUD", "腾讯云");
        providers.put("SELF_HOSTED", "自建");
        PROVIDER_LABELS = Collections.unmodifiableMap(providers);

        // 逐字取自前端 connectionsView.ts 的 STATUS_LABELS——那是用户在列表
        // 「解析状态」列里实际看到的四个词。这里换个说法就等于「看到的搜不到」。
        Map<String, String> parseStatuses = new HashMap<String, String>();
        parseStatuses.put("SUCCESS", "解析完成");
        parseStatuses.put("METADATA_ONLY", "仅元数据");
        parseStatuses.put("ERROR", "配置需处理");
        parseStatuses.put("UNKNOWN", "尚未识别");
        PARSE_STATUS_LABELS = Collections.unmodifiableMap(parseStatuses);

        // credentialStatus 的原值是 permissionProofStatus（见 PermissionProofFact
        // 的四个常量，与 StoreImpl 写 search_doc.credential_status 的口径同源）。
        // 此前全库没有它的中文名，只有颜色映射，等于「敲解析失败搜不到」的同款缺口。
        // 措辞刻意都带「权限」或「已验证」前缀：这一维讲的是账号实际权限是否被证明过，
        // 而不是连接是否可达——与 connectivityStatus 的「可达/认证失败」不能混。
        Map<String, String> credentialStatuses = new HashMap<String, String>();
        credentialStatuses.put("UNPROVEN", "权限未验证");
        credentialStatuses.put("PROVEN_OBSERVE_ONLY", "已验证只读");
        credentialStatuses.put("PROVEN_READ_WRITE", "已验证可写");
        credentialStatuses.put("UNVERIFIABLE", "权限无法验证");
        credentialStatuses.put("UNPROVEN_PRECHECK", "生产待只读预检");
        credentialStatuses.put("UNPROVEN_UNREACHABLE", "验证未通过·不可达");
        credentialStatuses.put("PROVEN_REACHABLE", "已验证可达");
        CREDENTIAL_STATUS_LABELS = Collections.unmodifiableMap(credentialStatuses);

        // 用 HashMap 而非 Set/Map.of：后者的 get(null) 在部分实现上抛 NPE，
        // 而 labelOf 的契约是「null 入参降级而非抛异常」。
        Map<String, Map<String, String>> tables = new HashMap<String, Map<String, String>>();
        tables.put("environment", ENVIRONMENT_LABELS);
        tables.put("healthState", HEALTH_STATE_LABELS);
        tables.put("connectivityStatus", CONNECTIVITY_LABELS);
        tables.put("accessMode", ACCESS_MODE_LABELS);
        tables.put("architectureType", ARCHITECTURE_LABELS);
        tables.put("providerType", PROVIDER_LABELS);
        tables.put("parseStatus", PARSE_STATUS_LABELS);
        tables.put("credentialStatus", CREDENTIAL_STATUS_LABELS);
        TABLES = Collections.unmodifiableMap(tables);
    }

    private InfrastructureFacetValueRebuilder() {
    }

    /**
     * 维度值的中文显示名。无标签表的自由值（namespace / group / region /
     * instance / productType / category）回落原值——返回 null 会让
     * suggest 出现空白候选项。
     *
     * <p>入参为 null 或空白时原样返回，不抛异常：本方法在重算路径上对每条记录的
     * 每个维度都会调用一次，任一异常会让整次快照发布回滚。
     */
    public static String labelOf(String dimension, String value) {
        if (value == null || value.trim().isEmpty()) {
            return value;
        }
        Map<String, String> table = TABLES.get(dimension);
        if (table == null) {
            return value;
        }
        String key = "environment".equals(dimension)
                ? value.trim().toLowerCase(Locale.ROOT) : value.trim();
        String label = table.get(key);
        return label == null ? value : label;
    }
}
