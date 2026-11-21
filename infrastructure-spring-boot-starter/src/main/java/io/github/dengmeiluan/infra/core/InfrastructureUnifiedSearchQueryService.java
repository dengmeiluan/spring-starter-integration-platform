package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 统一搜索的查询侧编排（Task 8b）——命令面板一次输入拿到多类对象的分组结果。
 *
 * <p>本类是 {@code InfrastructureUnifiedSearchService.groupByObjectType} 的**真实调用方**。
 * 在它出现之前，V11 那张表、它的 entity/mapper/XML、三条维护路径全部只写不读：
 * 账本里记过三次的「死资产累积」，这条链路的最后一环。</p>
 *
 * <h3>权限：按 object_type 下推，不是端点上一刀切</h3>
 * <p>四类对象分属三个权限域（{@code infra:connection:view}、{@code infra:config:view}
 * 与 {@code infra:resource-locator:view}），端点只能做「任一域查看权即可进门」的门禁；
 * 真正的裁剪在这里，由 {@link InfrastructureUnifiedSearchService#searchableObjectTypes}
 * 依调用者权限串产出白名单并下推进 SQL 的 {@code object_type in (...)}。
 * 若沿用单一 {@code @PreAuthorize}，只有资源定位权的用户就能枚举连接清单——
 * 与 Task 7 记录的失效模式同款。</p>
 *
 * <p><b>白名单为空即短路，不触 SQL</b>：空集合会生成 {@code in ()} 的非法 SQL
 * （mapper 的非空契约），且「无权 → 空结果」本就是 fail-closed 的正确语义。</p>
 *
 * <p><b>RESOURCE 当前不在白名单内</b>，理由是行级授权缺口而非权限串，
 * 详见 {@code searchableObjectTypes} 的 javadoc。后果如实记录：命令面板暂时
 * 搜不到资源，RESOURCE 分区仍是只写不读。**这是刻意的取舍**——让它可读需要先给
 * 该分区补上与资源侧 {@code TrustedLocationExists} 等价的授权判据。</p>
 *
 * <h3>CONFIG 走活桥（2026-11-21 波7）</h3>
 * <p>CONFIG 分区不进 doc 表（Lead 裁决：配置坐标在 Nacos 数据面实时存在、starter
 * 本地无配置持久化，物化投影链成本/一致性风险高；配置内容检索另有专职
 * search-content）。本类在 doc 查询之外，对持 {@code infra:config:view} 的调用者
 * 走 {@link #searchConfigObjects} 直查数据面，把命中的配置**坐标**并入 CONFIG 分组。</p>
 *
 * <p><b>不加 {@code @Transactional}</b>：单次只读。本模块 PG 数据源与宿主
 * {@code @Primary} MySQL 事务管理器不同源（{@code InfrastructureConnectionSnapshotStoreImpl}
 * 记着 2.0.5 事故），加了只会得到一个名存实亡的事务。</p>
 *
 * <p>Java 8：无 {@code List.of} / {@code var} / {@code Stream.toList()}。</p>
 */
@Slf4j
@Service
public class InfrastructureUnifiedSearchQueryService {

    private final InfrastructureUnifiedSearchDocMapper docMapper;
    private final InfrastructureSecurityContext securityContext;
    /**
     * CONFIG 活桥的数据面入口。可为 null（{@code infrastructure.config-center.enabled}
     * 缺省 false，starter 合法形态之一）：null 时 CONFIG 分组静默缺席——doc 侧结果
     * 照常返回，不因桥缺席而失败（与 {@code McpToolInvoker#unifiedSearchMapper}
     * 的可缺注入同判例；这里桥只是**加分项**，缺席语义=「该部署没有配置面」）。
     */
    private InfrastructureConfigCenterService configCenterService;

    /** 活桥总预算（毫秒）：跨命名空间遍历的软时限，见 {@link #searchConfigObjects} 的成本模型。 */
    private static final long CONFIG_BRIDGE_BUDGET_MS = 800L;

    public InfrastructureUnifiedSearchQueryService(
            InfrastructureUnifiedSearchDocMapper docMapper,
            InfrastructureSecurityContext securityContext) {
        if (docMapper == null) {
            throw new IllegalArgumentException("Unified search doc mapper is required");
        }
        if (securityContext == null) {
            throw new IllegalArgumentException("Security context is required");
        }
        this.docMapper = docMapper;
        this.securityContext = securityContext;
    }

    /** 配置中心服务注入（可缺，理由见字段注释）。 */
    @Autowired(required = false)
    public void setConfigCenterService(InfrastructureConfigCenterService configCenterService) {
        this.configCenterService = configCenterService;
    }

    /**
     * 跨对象检索并按类型分组。
     *
     * @param keyword 用户原始输入；空白/超长/含控制字符降级为空结果（命令面板边敲边搜，
     *                不该在粘贴长文本时弹错误）
     * @param limit   条目总数上限，收敛到 [1, 20]
     * @return 固定序的非空分组；无权限 / 无关键词 / 无命中均返回空列表
     */
    public List<InfrastructureUnifiedSearchGroupVO> search(String keyword, int limit) {
        String normalized = InfrastructureUnifiedSearchService.normalizeKeyword(keyword);
        if (normalized.isEmpty()) {
            return Collections.emptyList();
        }
        InfraUser user = securityContext.currentUser();
        Set<String> permissions = user == null ? null : user.getPermissions();
        List<String> objectTypes = InfrastructureUnifiedSearchService.searchableObjectTypes(permissions);
        if (objectTypes.isEmpty()) {
            // fail-closed：无任何可检索类型就不查库（且空集合会生成 in () 的非法 SQL）
            return Collections.emptyList();
        }
        int clamped = InfrastructureUnifiedSearchService.clampLimit(limit);
        List<InfrastructureUnifiedSearchDoc> docs = docMapper.search(
                normalized,
                InfrastructureUnifiedSearchService.phrasePrefixTokens(normalized),
                objectTypes,
                clamped);
        List<InfrastructureUnifiedSearchVO> vos = toVos(docs);
        if (objectTypes.contains("CONFIG")) {
            // 活桥结果并入后统一分组：GROUP_ORDER 里 CONFIG 紧跟 CONNECTION，
            // groupByObjectType 自会把它放进正确的桶。doc 侧与活桥侧各自持 limit 预算
            // （doc 侧是 SQL LIMIT 的全局预算，活桥侧独立），两组分开渲染，互不挤占。
            vos.addAll(searchConfigObjects(normalized, permissions, clamped));
        }
        return toGroups(InfrastructureUnifiedSearchService.groupByObjectType(vos));
    }

    /**
     * CONFIG 活桥子检索（2026-11-21 波7）——遍历可见命名空间，按 keyword 检索配置
     * **坐标**并聚合成前 limit 条。REST 链由 {@link #search} 内部调用；MCP 侧
     * （{@code McpToolInvoker} 刻意不经本类的宿主会话）可直接调本方法并把 key 的
     * 权限串显式传入——权限判定收敛在方法内部，两条入口同一份字节。
     *
     * <p><b>语义与形态</b>：</p>
     * <ul>
     *   <li>命中 = Data ID 含 keyword 子串（数据面 {@code search=blur}，检索词由
     *       {@code DefaultInfrastructureNacosDataPlaneClient} 自动补成 {@code *kw*}，
     *       2026-11-17 宿主实测的 contains 语义——不需要 Java 侧再过滤，也不会漏
     *       「第一页没有但后面有」的命中）；整串原词匹配，不切 token（配置定位的
     *       输入习惯是敲 dataId 片段，与配置中心检索框同语义）；</li>
     *   <li>title=dataId、subtitle=namespaceId/group、objectKey={@code ns|group|dataId}
     *       （前端深链 cc-ns/cc-group/cc-kw 已按此形态解析坐标）、objectType=CONFIG；</li>
     *   <li><b>内容零出参</b>：只走 {@code listConfigs}（目录元信息 dataId/group），
     *       结构性不触碰 {@code getConfig}——对齐 invoker 对 CONNECTION 分区的口径
     *       审计注释（目录元信息可出、凭据面为零）。environment/productType/healthState
     *       对 CONFIG 恒 null；</li>
     *   <li>遍历顺序=可见命名空间的登记序，逐 ns 装满即止——「前 limit 条」是
     *       确定性的命名空间顺序优先，不是相关性排序（数据面 blur 无相关性信号）。</li>
     * </ul>
     *
     * <p><b>成本模型与限流语义</b>：命令面板逐键触发，节流依赖前端 debounce（与
     * doc 侧检索同款前提）。活桥每次调用 = listNamespaces 一次（可见集小且有界，
     * REGISTERED 模式就是登记清单）+ 每命名空间一次 {@code listConfigs}（第 1 页、
     * 页大小=limit≤20，轻量目录查询）；总预算
     * {@value #CONFIG_BRIDGE_BUDGET_MS}ms——预算耗尽即停止遍历剩余命名空间并返回
     * 已聚合部分（命令面板是即时补全，迟到比部分结果更差）。单次数据面调用自身受
     * 数据面客户端的 connect/read 超时保护（{@code requestTimeoutSeconds}）；
     * **未在桥内另起线程硬掐 800ms**——那需要常驻线程池，为命令面板候选项引入
     * 并发机器不成比例；最坏情形=首个命名空间顶满数据面超时（预算随后拦住其余）。</p>
     *
     * <p><b>诚实降级</b>（判例沿 HISTORY/LISTENER，但语义不同）：HISTORY/LISTENER 把
     * 「不支持」如实上抛是因为「没有历史」与「查不了」必须可区分；命令面板的 CONFIG
     * 组是**尽力而为的加分项**——单命名空间失败（超时/不可见竞态/任何 RuntimeException）
     * 记 warn 日志跳过，不炸整体搜索、不吞掉 doc 侧其他分组。整组缺席只意味着
     * 「这次没搜到配置」，用户还有配置中心检索框这条专职路径。</p>
     *
     * @param keyword     用户原始输入，服务层内先归一（空白/超长/控制字符 → 空结果）
     * @param permissions 调用者权限串全集（REST=宿主会话 / MCP=key 权限）；null 或
     *                    不含 {@code infra:config:view} 时 fail-closed 返回空列表
     * @param limit       聚合条数上限，收敛到 [1, 20]（默认 8）
     * @return 不可变的 CONFIG 坐标列表；桥未装配 / 无权 / 无关键词 / 零命中均返回空列表
     */
    public List<InfrastructureUnifiedSearchVO> searchConfigObjects(
            String keyword, Set<String> permissions, int limit) {
        if (configCenterService == null) {
            // 桥缺席是合法部署形态（config-center 缺省关门），静默空组而非报错
            return Collections.emptyList();
        }
        String normalized = InfrastructureUnifiedSearchService.normalizeKeyword(keyword);
        if (normalized.isEmpty()) {
            return Collections.emptyList();
        }
        if (permissions == null
                || !permissions.contains(InfrastructureUnifiedSearchService.PERMISSION_CONFIG_VIEW)) {
            // fail-closed：无配置域查看权不触数据面（与 searchableObjectTypes 同一判定）
            return Collections.emptyList();
        }
        int clamped = InfrastructureUnifiedSearchService.clampLimit(limit);

        List<InfrastructureConfigNamespaceVO> namespaces;
        try {
            namespaces = configCenterService.listNamespaces();
        } catch (RuntimeException ex) {
            // 可见集都拿不到=配置面整体不可用：CONFIG 组缺席，不炸 doc 侧结果
            log.warn("[UnifiedSearch] 配置活桥解析可见命名空间失败 ex={}: {}",
                    ex.getClass().getName(), ex.getMessage());
            return Collections.emptyList();
        }
        long deadline = System.currentTimeMillis() + CONFIG_BRIDGE_BUDGET_MS;
        List<InfrastructureUnifiedSearchVO> hits = new ArrayList<InfrastructureUnifiedSearchVO>();
        if (namespaces == null) {
            return Collections.emptyList();
        }
        for (InfrastructureConfigNamespaceVO namespace : namespaces) {
            if (hits.size() >= clamped) {
                break;
            }
            if (namespace == null || namespace.getNamespaceId() == null
                    || namespace.getNamespaceId().trim().isEmpty()) {
                continue;
            }
            if (System.currentTimeMillis() > deadline) {
                // 预算耗尽：返回已聚合部分（见 javadoc 的成本模型——迟到比部分结果更差）
                log.warn("[UnifiedSearch] 配置活桥预算 {}ms 耗尽，已聚合 {} 条，剩余命名空间跳过",
                        CONFIG_BRIDGE_BUDGET_MS, hits.size());
                break;
            }
            PageResult<InfrastructureConfigEntryVO> page;
            try {
                // group=null=全分组（group 白名单由服务侧逐条把关）；keyword 下推数据面
                page = configCenterService.listConfigs(
                        namespace.getNamespaceId(), null, normalized, 1, clamped);
            } catch (RuntimeException ex) {
                // 单命名空间失败跳过不连坐（判例见 javadoc 的诚实降级段）
                log.warn("[UnifiedSearch] 配置活桥 namespace={} 检索失败 ex={}: {}",
                        namespace.getNamespaceId(), ex.getClass().getName(), ex.getMessage());
                continue;
            }
            List<InfrastructureConfigEntryVO> records = page == null ? null : page.getRecords();
            if (records == null) {
                continue;
            }
            for (InfrastructureConfigEntryVO entry : records) {
                if (hits.size() >= clamped) {
                    break;
                }
                if (entry == null || entry.getDataId() == null || entry.getDataId().isEmpty()) {
                    continue;
                }
                String group = entry.getGroup() == null ? "" : entry.getGroup();
                InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
                vo.setObjectType("CONFIG");
                vo.setTitle(entry.getDataId());
                vo.setSubtitle(namespace.getNamespaceId() + "/" + group);
                vo.setObjectKey(namespace.getNamespaceId() + "|" + group + "|" + entry.getDataId());
                hits.add(vo);
            }
        }
        return Collections.unmodifiableList(hits);
    }

    /**
     * 行转 VO。**只搬 VO 上声明的那 7 个字段**——entity 的 {@code searchText} 是拼接出来的
     * 检索正文（连接侧含 connection_id/端点等原始串），{@code id} 是投影表自增主键、
     * 对前端无意义且会诱导它拿去当跳转键（真正的跳转键是 object_key）。两者都不出参。
     */
    private static List<InfrastructureUnifiedSearchVO> toVos(
            List<InfrastructureUnifiedSearchDoc> docs) {
        List<InfrastructureUnifiedSearchVO> vos = new ArrayList<InfrastructureUnifiedSearchVO>();
        if (docs == null) {
            // mapper 返回 null 视同无命中：命令面板的空态与「一条没搜到」是同一个界面
            return vos;
        }
        for (InfrastructureUnifiedSearchDoc doc : docs) {
            if (doc == null) {
                continue;
            }
            InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
            vo.setObjectType(doc.getObjectType());
            vo.setObjectKey(doc.getObjectKey());
            vo.setTitle(doc.getTitle());
            vo.setSubtitle(doc.getSubtitle());
            vo.setEnvironment(doc.getEnvironment());
            vo.setProductType(doc.getProductType());
            vo.setHealthState(doc.getHealthState());
            vos.add(vo);
        }
        return vos;
    }

    private static List<InfrastructureUnifiedSearchGroupVO> toGroups(
            LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> grouped) {
        List<InfrastructureUnifiedSearchGroupVO> groups =
                new ArrayList<InfrastructureUnifiedSearchGroupVO>();
        for (Map.Entry<String, List<InfrastructureUnifiedSearchVO>> entry : grouped.entrySet()) {
            InfrastructureUnifiedSearchGroupVO group = new InfrastructureUnifiedSearchGroupVO();
            group.setObjectType(entry.getKey());
            group.setLabel(InfrastructureUnifiedSearchService.objectTypeLabel(entry.getKey()));
            group.setItems(entry.getValue());
            groups.add(group);
        }
        return groups;
    }
}
