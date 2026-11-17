package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 服务配置中心默认实现。
 *
 * <p>编排纪律（逐条来自失败模式）：
 * <ol>
 *   <li><b>先解析可见命名空间，再碰数据面</b>：未登记的 namespaceId 一律拒绝，
 *       绝不把它拼进数据面 URL——否则入参被当成可信凭据；</li>
 *   <li><b>不解析、不过滤</b>：数据面返回多少 Data ID 就列多少，不认识的格式照样列；</li>
 *   <li><b>失败即异常</b>：数据面超时抛 {@code DATA_PLANE_TIMEOUT}，绝不 catch 成空列表。</li>
 * </ol>
 */
@Slf4j
public class DefaultInfrastructureConfigCenterService implements InfrastructureConfigCenterService {

    /** 分组名等于它即视为 public 分组（大小写不敏感）。 */
    static final String PUBLIC_GROUP = "DEFAULT_GROUP";
    /**
     * 「全分组」通配。客户端（{@code DefaultInfrastructureNacosDataPlaneClient} 的
     * {@code WILDCARD_GROUP}）把它翻译成「请求不带 group 参数」，即 Nacos 的全分组语义。
     *
     * <p>2026-11-17 宿主实测：这里原来在 group 为空时传 {@code null}，而客户端坐标校验
     * 要求 group 必须是合法坐标或该通配符，{@code null} 直接抛
     * {@code SOURCE_REGISTRATION_INVALID}——生产表现是「取配置列表 19ms 就返回 504
     * 数据面超时」，把排查引向完全错误的方向。
     */
    static final String ALL_GROUPS = "*";

    /**
     * 列表的默认分组：**必须是具体分组，不能用通配**。
     *
     * <p>2026-11-17 生产实测（阿里云 MSE `mse-2e1b1f50`）——鉴权粒度是 (namespace, group)：
     * <ul>
     *   <li>{@code group=public} + {@code dataId=*} blur 列表 → <b>200</b>（totalCount=150）；</li>
     *   <li>不带 group（通配 {@code *}） → <b>403</b>
     *       {@code authorization failed: subaccount, resource is unauthorized}。</li>
     * </ul>
     * 即「不指定分组」在这些实例上不是一个可授权的资源。取宿主配置里第一个**具体**分组
     * （quotehub：{@code QUOTEHUB_MSE_GROUPS=public,*} → public）；全是通配时退回
     * {@link #PUBLIC_GROUP}。
     */
    /** 生产环境判定：宿主里环境名由 instances 的 environment 字段给出（quotehub 用 prod）。 */
    private static boolean isProductionEnvironment(String environment) {
        return environment != null && "prod".equalsIgnoreCase(environment.trim());
    }

    private String defaultListGroup() {
        for (String configured : moduleProperties.getGroups()) {
            if (!isBlank(configured) && !ALL_GROUPS.equals(configured.trim())) {
                return configured.trim();
            }
        }
        return PUBLIC_GROUP;
    }

    private static final int MAX_PAGE_SIZE = 200;
    private static final int DEFAULT_PAGE_SIZE = 50;

    private final InfrastructureConfigCenterProperties properties;
    private final InfrastructureModuleProperties moduleProperties;
    private final MseNacosGateway gateway;
    private final NacosDataPlaneClient dataPlaneClient;

    public DefaultInfrastructureConfigCenterService(
            InfrastructureConfigCenterProperties properties,
            InfrastructureModuleProperties moduleProperties,
            MseNacosGateway gateway,
            NacosDataPlaneClient dataPlaneClient) {
        this.properties = properties;
        this.moduleProperties = moduleProperties;
        this.gateway = gateway;
        this.dataPlaneClient = dataPlaneClient;
    }

    @Override
    public List<InfrastructureConfigNamespaceVO> listNamespaces() {
        String scope = properties.getScope() == null
                ? InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED.name()
                : properties.getScope().name();
        Map<String, InfrastructureConfigNamespaceVO> visible = new LinkedHashMap<String, InfrastructureConfigNamespaceVO>();
        for (NamespaceRef ref : resolveVisibleNamespaces()) {
            visible.put(ref.namespaceId, InfrastructureConfigNamespaceVO.builder()
                    .namespaceId(ref.namespaceId)
                    .namespaceName(ref.namespaceName)
                    .environment(ref.environment)
                    // 计数在 Task 4 由 countConfigs 填充；这里先 -1（未知），不是 0
                    .configCount(-1)
                    .scope(scope)
                    .build());
        }
        return new ArrayList<InfrastructureConfigNamespaceVO>(visible.values());
    }

    @Override
    public PageResult<InfrastructureConfigEntryVO> listConfigs(
            String namespaceId, String group, String keyword, int pageNum, int pageSize) {
        NamespaceRef ref = requireVisibleNamespace(namespaceId);
        if (!groupVisible(group)) {
            // 未在 groups 白名单里的分组一律不可见（不是「默认展开」——这是可见性开关，不是排序偏好）
            return new PageResult<InfrastructureConfigEntryVO>(0,
                    Collections.<InfrastructureConfigEntryVO>emptyList());
        }
        int page = pageNum <= 0 ? 1 : pageNum;
        int size = pageSize <= 0 ? DEFAULT_PAGE_SIZE : Math.min(pageSize, MAX_PAGE_SIZE);

        // keyword 必须下推给数据面（走 browseConfigs 的模糊检索词）：
        // 取页后在内存里过滤会漏掉「第一页没有但后面有」的命中项。
        PageFetch fetched = fetchPage(ref, group, keyword, page, size);
        List<NacosConfigMetadata> metadata = fetched.items;
        List<InfrastructureConfigEntryVO> records = new ArrayList<InfrastructureConfigEntryVO>();
        for (NacosConfigMetadata item : metadata) {
            if (item == null || isBlank(item.getDataId())) {
                continue;
            }
            if (!groupVisible(item.getGroup())) {
                continue;
            }
            records.add(InfrastructureConfigEntryVO.builder()
                    .dataId(item.getDataId())
                    .group(item.getGroup())
                    .format(item.getFormat())
                    .publicGroup(isPublicGroup(item.getGroup()))
                    .sizeBytes(null)
                    .build());
        }
        // total 用数据面声明的真实总数；数据面没给（-1）时回退本页长度并显式标记不可信——
        // 绝不让一个「猜出来的总数」冒充真值（调用方据此判断还有没有下一页）。
        long total = fetched.totalCount >= 0 ? fetched.totalCount : records.size();
        PageResult<InfrastructureConfigEntryVO> result =
                new PageResult<InfrastructureConfigEntryVO>(total, records);
        result.setTotalReliable(fetched.totalCount >= 0);
        return result;
    }

    @Override
    public InfrastructureConfigContentVO getConfig(String namespaceId, String group, String dataId) {
        NamespaceRef ref = requireVisibleNamespace(namespaceId);
        if (isBlank(dataId)) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        String resolvedGroup = isBlank(group) ? PUBLIC_GROUP : group;
        if (!groupVisible(resolvedGroup)) {
            // 未在白名单的分组连原文都读不到：可见性开关必须同时管住「列表」与「原文」
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        String content;
        try {
            // 浏览语义：任意 Data ID 都要能读（连接语义会拒绝非 *_conn.* 的 Data ID）
            content = dataPlaneClient.readConfig(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId, resolvedGroup, dataId);
        } catch (RuntimeException ex) {
            throw translate(ex, InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        if (content == null) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        int maxChars = properties.getMaxContentChars() <= 0 ? 512 * 1024 : properties.getMaxContentChars();
        boolean truncated = content.length() > maxChars;
        String body = truncated ? content.substring(0, maxChars) : content;
        // 生产命名空间默认脱敏（见 ConfigSecretMasker 的类注释：配置原文不能成为
        // 「凭据不外泄」这条纪律的旁路）。
        boolean masked = false;
        if (properties.isMaskProductionSecrets() && isProductionEnvironment(ref.environment)) {
            String maskedBody = ConfigSecretMasker.mask(body);
            masked = !maskedBody.equals(body);
            body = maskedBody;
        }
        return InfrastructureConfigContentVO.builder()
                .namespaceId(ref.namespaceId)
                .group(resolvedGroup)
                .dataId(dataId)
                .format(formatOf(dataId))
                .content(body)
                .sizeBytes(content.length())
                .truncated(truncated)
                .publicGroup(isPublicGroup(resolvedGroup))
                .masked(masked)
                .build();
    }

    // ── 跨环境对比 ──────────────────────────────────────────────────────────

    @Override
    public InfrastructureConfigDiffVO diffConfig(
            String leftNamespaceId, String leftGroup, String leftDataId,
            String rightNamespaceId, String rightGroup, String rightDataId) {
        NamespaceRef leftRef = requireVisibleNamespace(leftNamespaceId);
        NamespaceRef rightRef = requireVisibleNamespace(rightNamespaceId);
        if (isBlank(leftDataId)) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }

        Pairing pairing = resolvePairing(leftRef, leftGroup, leftDataId,
                rightRef, rightGroup, rightDataId);
        if (!pairing.paired) {
            // 配不上 ≠ 无差异。这里必须显式返回 paired=false，让页面/MCP 说「未配对」，
            // 而不是返回一个空的 diff 列表让人误以为两边一样。
            return InfrastructureConfigDiffVO.builder()
                    .paired(false)
                    .pairingRule("NONE")
                    .leftNamespaceId(leftRef.namespaceId)
                    .leftEnvironment(leftRef.environment)
                    .leftGroup(pairing.leftGroup)
                    .leftDataId(leftDataId)
                    .rightNamespaceId(rightRef.namespaceId)
                    .rightEnvironment(rightRef.environment)
                    .rightGroup(pairing.rightGroup)
                    .rightDataId(pairing.rightDataId)
                    .lines(Collections.<InfrastructureConfigDiffVO.DiffLineVO>emptyList())
                    .build();
        }

        InfrastructureConfigContentVO left = getConfig(
                leftRef.namespaceId, pairing.leftGroup, leftDataId);
        InfrastructureConfigContentVO right = getConfig(
                rightRef.namespaceId, pairing.rightGroup, pairing.rightDataId);

        // 对比两侧的凭据口径必须一致：只要**任一侧是生产**，另一侧也要脱敏。
        // 否则「生产 vs 联调」的对比会把联调侧真实口令原样显示出来——虽然那不是生产值，
        // 但凭据纪律的落点是「真实口令不出现在任何返回体里」，不是「只护生产那一侧」。
        // 生产侧在 getConfig 里已脱敏，重复施加是幂等的。
        String leftContent = left.getContent();
        String rightContent = right.getContent();
        if (properties.isMaskProductionSecrets()
                && (isProductionEnvironment(leftRef.environment)
                        || isProductionEnvironment(rightRef.environment))) {
            leftContent = ConfigSecretMasker.mask(leftContent);
            rightContent = ConfigSecretMasker.mask(rightContent);
        }

        List<ConfigDiffEngine.DiffLine> raw = ConfigDiffEngine.diff(leftContent, rightContent);
        ConfigDiffEngine.Summary summary = ConfigDiffEngine.summarize(raw);
        List<InfrastructureConfigDiffVO.DiffLineVO> lines =
                new ArrayList<InfrastructureConfigDiffVO.DiffLineVO>();
        for (ConfigDiffEngine.DiffLine line : raw) {
            lines.add(InfrastructureConfigDiffVO.DiffLineVO.builder()
                    .kind(line.kind.name())
                    .leftNumber(line.leftNumber)
                    .rightNumber(line.rightNumber)
                    .left(line.left)
                    .right(line.right)
                    .build());
        }
        return InfrastructureConfigDiffVO.builder()
                .paired(true)
                .pairingRule(pairing.rule)
                .leftNamespaceId(leftRef.namespaceId)
                .leftEnvironment(leftRef.environment)
                .leftGroup(pairing.leftGroup)
                .leftDataId(leftDataId)
                .rightNamespaceId(rightRef.namespaceId)
                .rightEnvironment(rightRef.environment)
                .rightGroup(pairing.rightGroup)
                .rightDataId(pairing.rightDataId)
                .addedLines(summary.added)
                .removedLines(summary.removed)
                .changedLines(summary.changed)
                .identical(summary.identical())
                .truncated(left.isTruncated() || right.isTruncated())
                .lines(lines)
                .build();
    }

    /** 配对结果：右侧到底看哪一条、依据什么规则。 */
    private static final class Pairing {
        final boolean paired;
        final String rule;
        final String leftGroup;
        final String rightGroup;
        final String rightDataId;

        Pairing(boolean paired, String rule, String leftGroup, String rightGroup, String rightDataId) {
            this.paired = paired;
            this.rule = rule;
            this.leftGroup = leftGroup;
            this.rightGroup = rightGroup;
            this.rightDataId = rightDataId;
        }
    }

    private Pairing resolvePairing(
            NamespaceRef leftRef, String leftGroup, String leftDataId,
            NamespaceRef rightRef, String rightGroup, String rightDataId) {
        String resolvedLeftGroup = isBlank(leftGroup) ? PUBLIC_GROUP : leftGroup;
        String resolvedRightGroup = isBlank(rightGroup) ? PUBLIC_GROUP : rightGroup;

        if (!isBlank(rightDataId)) {
            // 手动指认：不再猜，用户说了算
            return new Pairing(true, "MANUAL", resolvedLeftGroup, resolvedRightGroup, rightDataId);
        }
        // 自动配对：右侧候选集里找严格同名，再找环境归一化后同名
        List<NacosConfigMetadata> candidates = fetchItems(
                rightRef, null, null, 1, MAX_PAGE_SIZE);
        String normalizedLeft = ConfigDiffEngine.normalizeDataId(leftDataId, leftRef.environment);
        String exact = null;
        String normalized = null;
        for (NacosConfigMetadata candidate : candidates) {
            if (candidate == null || isBlank(candidate.getDataId())) {
                continue;
            }
            if (candidate.getDataId().equals(leftDataId)) {
                exact = candidate.getDataId();
                if (resolvedRightGroup.equalsIgnoreCase(candidate.getGroup())) {
                    break;
                }
            } else if (normalized == null
                    && normalizedLeft.equals(ConfigDiffEngine.normalizeDataId(
                            candidate.getDataId(), rightRef.environment))) {
                normalized = candidate.getDataId();
            }
        }
        if (exact != null) {
            return new Pairing(true, "EXACT", resolvedLeftGroup, resolvedRightGroup, exact);
        }
        if (normalized != null) {
            return new Pairing(true, "ENVIRONMENT_NORMALIZED",
                    resolvedLeftGroup, resolvedRightGroup, normalized);
        }
        return new Pairing(false, "NONE", resolvedLeftGroup, resolvedRightGroup, null);
    }

    // ── 命名空间可见性 ──────────────────────────────────────────────────────

    /** 可见命名空间的内部引用：解析结果 + 数据面寻址所需字段。 */
    static final class NamespaceRef {
        final String namespaceId;
        final String namespaceName;
        final String environment;
        final String serverAddress;
        final String instanceId;
        final AliyunCredentialDomain domain;

        NamespaceRef(String namespaceId, String namespaceName, String environment,
                     String serverAddress, String instanceId, AliyunCredentialDomain domain) {
            this.namespaceId = namespaceId;
            this.namespaceName = namespaceName;
            this.environment = environment;
            this.serverAddress = serverAddress;
            this.instanceId = instanceId;
            this.domain = domain;
        }
    }

    private List<NamespaceRef> resolveVisibleNamespaces() {
        List<NamespaceRef> refs = new ArrayList<NamespaceRef>();
        InfrastructureConfigCenterProperties.ConfigCenterScope scope = properties.getScope() == null
                ? InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED
                : properties.getScope();

        if (scope == InfrastructureConfigCenterProperties.ConfigCenterScope.ALL) {
            for (DataPlaneInstance instance : dataPlaneInstances()) {
                for (MseNamespace discovered : discoverNamespaces(instance)) {
                    if (discovered == null || isBlank(discovered.getNamespaceId())) {
                        continue;
                    }
                    refs.add(new NamespaceRef(discovered.getNamespaceId(),
                            discovered.getShowName(), instance.environment,
                            instance.serverAddress, instance.instanceId, instance.domain));
                }
            }
            return refs;
        }

        for (InfrastructureConfigCenterProperties.Namespace registered : properties.getNamespaces()) {
            if (registered == null || isBlank(registered.getNamespaceId())) {
                continue;
            }
            DataPlaneInstance instance = instanceForEnvironment(registered.getEnvironment());
            if (instance == null) {
                log.warn("[ConfigCenter] 命名空间 {} 登记的环境 {} 没有对应的数据面实例，已跳过",
                        registered.getNamespaceId(), registered.getEnvironment());
                continue;
            }
            refs.add(new NamespaceRef(registered.getNamespaceId(),
                    registered.getNamespaceName(), registered.getEnvironment(),
                    instance.serverAddress, instance.instanceId, instance.domain));
        }
        return refs;
    }

    private NamespaceRef requireVisibleNamespace(String namespaceId) {
        if (isBlank(namespaceId)) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE);
        }
        for (NamespaceRef ref : resolveVisibleNamespaces()) {
            if (namespaceId.equals(ref.namespaceId)) {
                return ref;
            }
        }
        // 不存在与存在但未登记返回同一个码：不泄露「存在但你没权限」
        throw new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE);
    }

    private List<MseNamespace> discoverNamespaces(DataPlaneInstance instance) {
        if (isBlank(instance.instanceId)) {
            return Collections.emptyList();
        }
        try {
            List<MseNamespace> found = gateway.listNamespaces(
                    instance.domain, instance.regionId, instance.instanceId);
            return found == null ? Collections.<MseNamespace>emptyList() : found;
        } catch (RuntimeException ex) {
            throw translate(ex, InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT);
        }
    }

    // ── 数据面 ────────────────────────────────────────────────────────────────

    /** 一页配置 + 数据面声明的总数。 */
    private static final class PageFetch {
        final List<NacosConfigMetadata> items;
        final long totalCount;

        PageFetch(List<NacosConfigMetadata> items, long totalCount) {
            this.items = items;
            this.totalCount = totalCount;
        }
    }

    private PageFetch fetchPage(
            NamespaceRef ref, String group, String keyword, int page, int size) {
        if (!isBlank(group)) {
            return fetchOnce(ref, group, keyword, page, size);
        }
        // 未指定分组：先按「全分组」试（普通 Nacos 支持空 group，能一次列出所有分组），
        // 被拒再退回宿主声明的具体分组。2026-11-17 生产实测两种实例行为不同：
        //   - 普通 Nacos（qa/uat）：空 group → 200（该命名空间全部 486 条，跨多个分组）；
        //   - 阿里云 MSE：空 group → 403 subaccount/resource unauthorized，只有具体分组
        //     （public）可授权。退一步也不能丢数据，所以这里做一次有边界的重试。
        try {
            return fetchOnce(ref, ALL_GROUPS, keyword, page, size);
        } catch (RuntimeException wildcardFailure) {
            String fallback = defaultListGroup();
            if (ALL_GROUPS.equals(fallback)) {
                throw wildcardFailure instanceof InfrastructureConfigCenterException
                        ? (InfrastructureConfigCenterException) wildcardFailure
                        : translate(wildcardFailure,
                                InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT);
            }
            log.info("[ConfigCenter] 全分组被拒，退回具体分组 group={} namespace={} instance={}",
                    fallback, ref.namespaceId, ref.instanceId);
            return fetchOnce(ref, fallback, keyword, page, size);
        }
    }

    /** 单次数据面取页：group 原样下发（{@code "*"} = 全分组，客户端翻译成「请求不带 group」）。 */
    private PageFetch fetchOnce(
            NamespaceRef ref, String group, String keyword, int page, int size) {
        try {
            // 走**浏览语义**：任意 Data ID、检索词由这里给。连接语义的方法会硬过滤
            // *_conn.*（见 NacosDataPlaneClient 的注释），配置中心用它等于一个文件都看不到。
            NacosDataPlaneClient.ConfigPage pageResult = dataPlaneClient.browseConfigPage(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                    group,
                    isBlank(keyword) ? null : keyword,
                    page, size);
            List<NacosConfigMetadata> items = pageResult == null ? null : pageResult.getItems();
            long total = pageResult == null ? -1L : pageResult.getTotalCount();
            return new PageFetch(
                    items == null ? Collections.<NacosConfigMetadata>emptyList() : items, total);
        } catch (RuntimeException ex) {
            // 超时绝不能变成空列表——空列表会被读成「该命名空间没有配置」
            // 2026-11-17（生产实测教训）：这里原来**不留任何痕迹**，于是宿主上只表现为
            // 一律 `DATA_PLANE_TIMEOUT`（19ms 就返回的「超时」，显然不是超时），排查时既看不到
            // 真实异常类型也看不到报文，只能一层层猜。现在把坐标 + 异常类名/报文记下来
            // （不含任何凭据），再按原语义翻译。
            log.warn("[ConfigCenter] 数据面调用失败 instance={} namespace={} group={} domain={} ex={}: {}",
                    ref.instanceId, ref.namespaceId, group, ref.domain,
                    ex.getClass().getName(), ex.getMessage());
            throw translate(ex, InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT);
        }
    }

    /** 只要条目、不关心总数的调用点（对比配对时用）。 */
    private List<NacosConfigMetadata> fetchItems(
            NamespaceRef ref, String group, String keyword, int page, int size) {
        return fetchPage(ref, group, keyword, page, size).items;
    }

    private InfrastructureConfigCenterException translate(
            RuntimeException ex, InfrastructureConfigCenterErrorCode fallback) {
        if (ex instanceof InfrastructureConfigCenterException) {
            return (InfrastructureConfigCenterException) ex;
        }
        String message = ex == null ? "" : String.valueOf(ex.getMessage()).toLowerCase();
        if (message.contains("timeout") || message.contains("timed out")) {
            return new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT, ex);
        }
        return new InfrastructureConfigCenterException(fallback, ex);
    }

    // ── 数据面实例解析 ──────────────────────────────────────────────────────

    static final class DataPlaneInstance {
        final String environment;
        final String serverAddress;
        final String instanceId;
        final String regionId;
        final AliyunCredentialDomain domain;

        DataPlaneInstance(String environment, String serverAddress, String instanceId,
                          String regionId, AliyunCredentialDomain domain) {
            this.environment = environment;
            this.serverAddress = serverAddress;
            this.instanceId = instanceId;
            this.regionId = regionId;
            this.domain = domain;
        }
    }

    private List<DataPlaneInstance> dataPlaneInstances() {
        List<DataPlaneInstance> instances = new ArrayList<DataPlaneInstance>();
        for (Map.Entry<String, InfrastructureModuleProperties.NacosDataPlaneInstance> entry
                : moduleProperties.getNacosDataPlaneInstances().entrySet()) {
            InfrastructureModuleProperties.NacosDataPlaneInstance raw = entry.getValue();
            if (raw == null || !raw.isEnabled()) {
                continue;
            }
            instances.add(new DataPlaneInstance(raw.getEnvironment(), raw.getServerAddress(),
                    raw.getInstanceId(), raw.getRegionId(),
                    AliyunCredentialDomain.forEnvironment(raw.getEnvironment())));
        }
        return instances;
    }

    private DataPlaneInstance instanceForEnvironment(String environment) {
        List<DataPlaneInstance> instances = dataPlaneInstances();
        if (instances.isEmpty()) {
            return null;
        }
        if (isBlank(environment)) {
            return instances.get(0);
        }
        for (DataPlaneInstance instance : instances) {
            if (environment.equalsIgnoreCase(instance.environment)) {
                return instance;
            }
        }
        return instances.get(0);
    }

    // ── 纯函数 ────────────────────────────────────────────────────────────────

    static boolean isPublicGroup(String group) {
        return group != null && PUBLIC_GROUP.equalsIgnoreCase(group.trim());
    }

    static boolean matchesKeyword(String dataId, String keyword) {
        if (isBlank(keyword)) {
            return true;
        }
        return dataId != null && dataId.toLowerCase().contains(keyword.trim().toLowerCase());
    }

    static String formatOf(String dataId) {
        if (dataId == null) {
            return "UNKNOWN";
        }
        int dot = dataId.lastIndexOf('.');
        if (dot < 0 || dot == dataId.length() - 1) {
            return "UNKNOWN";
        }
        return dataId.substring(dot + 1).toUpperCase();
    }

    static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * 分组可见性：白名单为空=不限；否则只允许白名单内的分组。
     *
     * <p>这是**可见性开关**，不是排序偏好：不在白名单的分组，列表里不出现、原文也读不到。
     * 2026-11-13 审查发现这条配置写进了 README 却没人调用——运维以为挡住了敏感分组，
     * 实际全部可见可读。
     */
    boolean groupVisible(String group) {
        Set<String> allowed = allowedGroups();
        if (allowed.isEmpty()) {
            return true;
        }
        if (isBlank(group)) {
            // 「不限分组」的查询本身不违反白名单：具体条目的分组由调用处逐条判定
            return true;
        }
        for (String candidate : allowed) {
            if (candidate.equalsIgnoreCase(group.trim())) {
                return true;
            }
        }
        return false;
    }

    /** 可见分组集合（配置为空表示不限）。 */
    Set<String> allowedGroups() {
        Set<String> groups = new LinkedHashSet<String>();
        for (String group : properties.getGroups()) {
            if (!isBlank(group)) {
                groups.add(group.trim());
            }
        }
        return groups;
    }
}
