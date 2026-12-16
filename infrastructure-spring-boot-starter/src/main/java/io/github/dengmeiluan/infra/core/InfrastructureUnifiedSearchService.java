package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 命令面板跨对象搜索的分组编排（Task 8）。
 *
 * <p>分组顺序是固定的产品决策而非数据顺序：连接排在最前，因为控制台的高频动作
 * 是取用连接；CONFIG（2026-11-21 波7）紧跟连接——「这条配置在哪」是仅次于取连接的
 * 高频定位动作（Lead 裁决，用户定位频次）；2026-11-21 波8 R166 B4 在尾部扩列
 * SOURCE / MCP_TOOL / MCP_KEY 三组（来源是资源目录域的接入口径，MCP 两组走
 * {@code infra:mcp:overview} 管理门），排尾是因为它们的定位频次低于前四类；
 * 空分组直接省略，不渲染「资源 · 0」这类零信息量的标题。</p>
 *
 * <p><b>CONFIG 分区走活桥，不进 infra_unified_search_doc</b>（Lead 裁决）：配置坐标在
 * Nacos 数据面实时存在、starter 本地无配置持久化，物化一条新投影链成本/一致性风险高；
 * 该表的 CHECK 约束只约束写入，活桥不写表故零迁移。检索由
 * {@code InfrastructureUnifiedSearchQueryService#searchConfigObjects} 直查数据面并组装
 * 坐标三件套（title=dataId、subtitle=namespaceId/group、objectKey=ns|group|dataId）。</p>
 *
 * <p>分组内部**保留入参顺序**——相关性/计数排序是上游 SQL 的职责，这里再排一次
 * 会静默盖掉上游排序。未知 objectType（含 null）直接丢弃而非归入「其他」：
 * 命令面板没有「其他」这个可跳转的目标，渲染出来是死条目。</p>
 *
 * <p>Java 8：{@code List.of} / {@code Map.of} 不可用，改 {@code Arrays.asList} 与
 * {@code HashMap}。标签表刻意用 {@code HashMap} 而非 {@code Map.of} 包装——后者
 * {@code get(null)} 也安全但 {@code Set.of(...).contains(null)} 会抛 NPE，本模块
 * 统一避开该族 API 以免「null 入参降级」的契约被同族写法带崩。</p>
 */
public final class InfrastructureUnifiedSearchService {

    private static final List<String> GROUP_ORDER =
            Collections.unmodifiableList(Arrays.asList(
                    "CONNECTION", "CONFIG", "RESOURCE", "PLATFORM_LINK",
                    "SOURCE", "MCP_TOOL", "MCP_KEY"));

    private static final Map<String, String> OBJECT_TYPE_LABELS;

    static {
        Map<String, String> labels = new HashMap<String, String>();
        labels.put("CONNECTION", "连接");
        labels.put("CONFIG", "配置");
        labels.put("RESOURCE", "资源");
        labels.put("PLATFORM_LINK", "平台链接");
        // 2026-11-21 波8 R166 B4 扩列：来源（资源目录域）与 MCP 工具/密钥（MCP 管理域）。
        labels.put("SOURCE", "来源");
        labels.put("MCP_TOOL", "MCP 工具");
        labels.put("MCP_KEY", "MCP 密钥");
        OBJECT_TYPE_LABELS = Collections.unmodifiableMap(labels);
    }

    /** 连接域查看权（InfrastructureConnectionController 全部 view 端点用的就是它）。 */
    public static final String PERMISSION_CONNECTION_VIEW = "infra:connection:view";

    /**
     * 资源定位域查看权。**平台链接也归它管**——
     * InfrastructurePlatformLinkController#list 用的正是这一串，不是某个 platform-link 专属权限
     * （全模块权限串只有 connection / resource-locator 两个域，grep 可证）。
     */
    public static final String PERMISSION_RESOURCE_LOCATOR_VIEW = "infra:resource-locator:view";

    /**
     * 服务配置中心查看权（{@code InfrastructureConfigCenterController} 全部读端点用的
     * 就是它）。CONFIG 分区走活桥直查数据面坐标（见类注释），持该权限即可在统一搜索里
     * 检索**配置坐标**（dataId/group/namespace），内容零出参——与配置中心检索框的
     * 门禁同串，不另造权限。
     */
    public static final String PERMISSION_CONFIG_VIEW = "infra:config:view";

    /**
     * MCP 配置面查看权（2026-11-21 波8 R166 B4）：与 {@code McpAdminController} 的
     * {@code OVERVIEW_PERMISSION} 同串（McpKeyPermissions.OVERVIEW）——MCP_TOOL/MCP_KEY
     * 分组的门内判据。工具册/密钥台账本就是这个权限串在看，命令面板不另造权限、
     * 也不放宽到 resource-locator:view：key 名/属主是管理面元数据，看资源目录
     * 不等于该看见有哪些接入凭据。
     */
    public static final String PERMISSION_MCP_OVERVIEW = "infra:mcp:overview";

    private static final int MAX_KEYWORD_LENGTH = 128;
    private static final int MAX_LIMIT = 20;
    private static final int DEFAULT_LIMIT = 8;

    private InfrastructureUnifiedSearchService() {
    }

    /**
     * 按调用者权限裁剪可检索的 object_type 白名单——**统一搜索的权限必须按类型下推，
     * 不能靠端点上一个 @PreAuthorize 一刀切**。
     *
     * <p>七类对象分属四个权限域（已逐一核实既有读路径）：</p>
     * <ul>
     *   <li>CONNECTION —— {@code infra:connection:view}</li>
     *   <li>CONFIG —— {@code infra:config:view}（活桥直查数据面坐标，见类注释；内容零出参）</li>
     *   <li>RESOURCE / PLATFORM_LINK / SOURCE —— {@code infra:resource-locator:view}；
     *       RESOURCE 与 SOURCE 在类型门内还有一层**行级授权**（见下）</li>
     *   <li>MCP_TOOL / MCP_KEY —— {@code infra:mcp:overview}（2026-11-21 波8 扩列，
     *       与 MCP 运营面板同一道门；无权限时两分组整体不出现）</li>
     * </ul>
     *
     * <p>若端点只挂单一权限，只有资源定位权的用户就能枚举**连接**清单（反之亦然）。
     * 这与 Task 7 记录的失效模式同款——那次是「只有资源定位权限的用户能枚举连接维度分布」。
     * 故端点做「或」的门禁（任一域查看权即可进门），进门后由本函数按类型裁剪结果。</p>
     *
     * <p><b>CONFIG / SOURCE / MCP_TOOL / MCP_KEY 下推进 SQL 的 {@code in (...)} 是无害的</b>：
     * doc 表没有这四类的行（CHECK 约束只约束写入、活桥不写表），SQL 侧零命中；
     * 真正的结果由活桥在 Java 侧聚合（CONFIG/SOURCE/MCP_TOOL/MCP_KEY 四桥见
     * QueryService）。REST 与 MCP 两入口共用本白名单——MCP 侧
     * {@code McpToolInvoker} 直接调本函数（不走 QueryService 的宿主会话），扩列之后
     * key 持对应权限即自动放行该类型。</p>
     *
     * <p><b>RESOURCE 已放行（2026-11-21 波8 R166 B4），行级判据齐备是先决条件</b>。
     * 历史上 RESOURCE 刻意 fail-closed：资源侧每条既有读路径
     * （{@code InfrastructureResourceSearchDocMapper} 的 {@code TrustedLocationExists} 片段）
     * 都带 {@code source_key} EXISTS 半连接（授权键由
     * {@code InfrastructureResourcePolicy#allowedCatalogScope} 推导，prod 位置对只有
     * view 无 config 的用户抛 SCOPE_FORBIDDEN），而本表 RESOURCE 分区曾是
     * {@code catalog_origin + active} 整表投影、无任何行级判据——放行即后门。
     * 本次补齐判据后放行，三条不变量写死如下，改任何一条前先读：
     * <ol>
     *   <li>V19 给 RESOURCE 行物化 {@code source_keys}（该逻辑组全部活跃位置的
     *       source_key 集），检索 SQL 以 {@code source_keys && 授权集}（数组求交）
     *       做与 TrustedLocationExists 等价的行级过滤；</li>
     *   <li>判据链（allowedCatalogScope→授权 source_key 集）解析失败或为空时，
     *       RESOURCE 从下推白名单**移除**（fail-closed 降级为不可见，其余分组照常）；</li>
     *   <li>检索 SQL 侧 {@code authzSourceKeys} 为 null 时 RESOURCE/SOURCE 行**整段丢弃**
     *       （见 mapper XML 注释）——判据缺席即不可见，禁止退回「null=全开」。</li>
     * </ol>
     * 判据是行级的：不同资源行挂不同来源，一行判据失败只丢那一行——把整组全放或
     * 全禁都会把「部分来源可见」的用户推向两个错极端之一，这是单行丢弃而非组级
     * 裁决的唯一理由。</p>
     *
     * @param permissions 宿主权限串全集（{@code InfraUser#getPermissions}），可为 null
     * @return 固定序（与 {@link #groupByObjectType} 同序）的类型白名单；无任何权限返回空列表
     */
    public static List<String> searchableObjectTypes(Set<String> permissions) {
        List<String> types = new ArrayList<String>();
        if (permissions == null) {
            return Collections.unmodifiableList(types);
        }
        if (permissions.contains(PERMISSION_CONNECTION_VIEW)) {
            types.add("CONNECTION");
        }
        if (permissions.contains(PERMISSION_CONFIG_VIEW)) {
            // 序与 GROUP_ORDER 一致：CONFIG 紧跟 CONNECTION（配置定位频次裁决，见类注释）
            types.add("CONFIG");
        }
        if (permissions.contains(PERMISSION_RESOURCE_LOCATOR_VIEW)) {
            // RESOURCE 放行前提（行级判据三不变量）见方法 javadoc；判据解析在
            // QueryService 侧做，解析失败时它会把 RESOURCE 从这份白名单的**下推副本**
            // 里移除（本函数保持纯静态：权限串→类型，不做 IO）。
            types.add("RESOURCE");
            types.add("PLATFORM_LINK");
            types.add("SOURCE");
        }
        if (permissions.contains(PERMISSION_MCP_OVERVIEW)) {
            types.add("MCP_TOOL");
            types.add("MCP_KEY");
        }
        return Collections.unmodifiableList(types);
    }

    /**
     * 关键词归一：trim；null/空白/超长/含控制字符一律归为「无关键词」返回空串。
     *
     * <p>超长与控制字符**降级为空而不抛异常**——命令面板是边敲边搜，抛异常会让用户
     * 在粘贴一段长文本时收到一个红色错误弹窗，而不是「没有候选」。这与资源侧
     * suggest（超长抛 invalidRequest）刻意不同：那是显式提交的检索动作，这是即时补全。</p>
     */
    public static String normalizeKeyword(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_KEYWORD_LENGTH) {
            return "";
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) {
                return "";
            }
        }
        return trimmed;
    }

    /** limit 收敛到 [1, 20]，非正值取默认 8。 */
    public static int clampLimit(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(MAX_LIMIT, limit);
    }

    /**
     * phrase_prefix 的 token 切分。
     *
     * <p><b>这是 {@code InfrastructureResourceLocatorServiceImpl#phrasePrefixTokens} 的
     * 有意副本，不是疏忽</b>：{@code pdb.phrase_prefix} 的数组元素必须是**单个 token**
     * （2.0.3 缺陷——整串含分隔符的关键词作为单元素不命中任何索引 token，建议恒空）。
     * 两处不合并的理由是**索引分析器不同**：资源投影的 search_text 是
     * {@code ::pdb.source_code}，本表的是 {@code ::pdb.jieba}，将来很可能需要分头演进。
     * 切分规则今天与那一份等价，由 {@code unifiedTokenizerMatchesTheLocatorTokenizerToday}
     * 锁住——它一红就说明两个分析器的切法此时开始有了分歧，是该分头写的信号。</p>
     *
     * <p><b>唯一的有意分歧：locale</b>。那一份用无参 {@code toLowerCase()}，切分结果
     * 取决于宿主 JVM 默认 locale（土耳其语下 {@code "I"} 小写成点下 ı，与索引侧对不上）。
     * 本份钉死 {@code Locale.ROOT}——与 Task 7c 把 {@code rankAndTrim} 从无参
     * {@code toLowerCase()} 改掉是同一个理由：检索行为不该取决于部署环境。
     * 由 {@code tokenizerDoesNotDependOnTheHostDefaultLocale} 实测锁住。</p>
     *
     * <p><b>未实测的风险（如实记录）</b>：本表用 jieba 分词，而本切法只按
     * 「非字母数字/非中文」边界切——一整串中文（如「行情主库」）会作为**单个 token**
     * 送进 phrase_prefix，而 jieba 在索引侧会把它切成词。这在真库上是否仍能召回
     * <b>未被验证</b>：pg_search 的 {@code @@@ / pdb.*} 在 H2 上无法执行，本仓库
     * 原理上无法自证（见账本「待真库冒烟清单」）。</p>
     */
    public static List<String> phrasePrefixTokens(String keyword) {
        List<String> tokens = new ArrayList<String>();
        String[] parts = keyword.toLowerCase(Locale.ROOT)
                .split("[^\\p{Alnum}\\u4e00-\\u9fa5]+");
        for (String part : parts) {
            if (!part.isEmpty()) {
                tokens.add(part);
            }
        }
        return tokens.isEmpty()
                ? Collections.singletonList(keyword.toLowerCase(Locale.ROOT))
                : Collections.unmodifiableList(tokens);
    }

    public static LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> groupByObjectType(
            List<InfrastructureUnifiedSearchVO> docs) {
        LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> grouped =
                new LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>>();
        if (docs == null) {
            return grouped;
        }
        for (String type : GROUP_ORDER) {
            List<InfrastructureUnifiedSearchVO> bucket = new ArrayList<InfrastructureUnifiedSearchVO>();
            for (InfrastructureUnifiedSearchVO doc : docs) {
                if (doc != null && type.equals(doc.getObjectType())) {
                    bucket.add(doc);
                }
            }
            if (!bucket.isEmpty()) {
                grouped.put(type, bucket);
            }
        }
        return grouped;
    }

    /** 未知/null 类型返回 null——渲染层据此丢弃，不造「其他」这个不可跳转的分组。 */
    public static String objectTypeLabel(String objectType) {
        return OBJECT_TYPE_LABELS.get(objectType);
    }
}
