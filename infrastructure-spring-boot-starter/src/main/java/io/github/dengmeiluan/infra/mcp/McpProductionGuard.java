package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * MCP <b>生产写禁令</b>：生产环境的写操作**永远**不能经 MCP 暴露。
 *
 * <p>这不是一条可配置开关，是硬不变量。原因不是「风险偏高」，而是 MCP 的调用方在进程之外、
 * 不在任何一次评审里：{@code allow-write} + 权限串 + {@code confirm=true} 三道门都是
 * 「配置对了就放行」，而配置会漂。生产写一旦漂出去，代价不可逆；读不会。
 * 所以读全部放行（含生产只读观测），写在这里被**无条件**拦在生产之外。
 *
 * <p>判定不靠字符串相等：{@code prod} / {@code prd} / {@code production} / {@code pro}
 * 都算生产，且按分隔符切词后再比对，于是 {@code intl-prd}、{@code cn-prod}、
 * {@code PROD} 全部命中，而 {@code product} 不会误伤（它是整词，不在集合里）。
 *
 * <p>三条 fail-closed 细则（缺一条都等于没拦）：
 * <ol>
 *   <li>连接刷新：{@code environments} 为空 = 全环境（含生产）→ 拒绝，并告诉调用方该怎么写。</li>
 *   <li>资源单刷：先查该资源的全部位置，任一位置落在生产 → 拒绝；查不到位置 → 也拒绝。</li>
 *   <li>平台链接改/删：先查既有行的环境，既有行在生产 → 拒绝（改与删都算写）。</li>
 * </ol>
 */
public final class McpProductionGuard {

    /**
     * 生产环境的**词元**集合（小写、按分隔符切词后比对）。
     *
     * <p>只用于「同名识别」：{@code intl-prod} / {@code cn_prd} 这类带前后缀的写法。
     * 它**不再单独作为判定依据**——见 {@link #isProduction(String)}。
     */
    private static final Set<String> PRODUCTION_TOKENS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList("prod", "prd", "production", "pro")));

    /**
     * 明确属于**测试**的环境名（小写、按分隔符切词后比对）。
     *
     * <p>与 {@code EnvironmentDomains.isTestEnvironment} 的白名单口径一致：
     * 只有 dev / qa / uat 是测试。**这是 fail-closed 的那一半**——
     * 任何不在这里出现的环境都按生产处理。
     */
    private static final Set<String> TEST_TOKENS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList("dev", "qa", "uat", "test", "testing", "sit")));

    private static final String CONNECTION_SCOPE_HINT =
            "请在 environments 中显式列出非生产环境（如 [\"qa\",\"uat\"]）；"
                    + "留空等于全环境（含生产），一律拒绝";

    private McpProductionGuard() {
    }

    /**
     * 环境名是否是生产 —— **fail-closed 判定**。
     *
     * <h3>2026-11-14 修正：从「黑名单」改成「白名单」</h3>
     * 原实现只看词元是否命中 {@code prod/prd/production/pro}。这有**两个真实缺口**：
     *
     * <ul>
     *   <li>{@code prod1} / {@code production01} —— 数字后缀切不出单独词元，**漏判**；</li>
     *   <li>{@code staging} / {@code gray} / {@code live} / 任意未知名字 —— 完全不在黑名单里，**漏判**。</li>
     * </ul>
     *
     * 而业务侧的 {@code EnvironmentDomains.isProductionDomain} 用的是**白名单**：
     * 只有 dev/qa/uat 是测试，**其余一律生产**。两套口径不一致，
     * 意味着「业务侧认为是生产、MCP 侧认为不是」的环境可以**通过 MCP 触发写操作**——
     * 这正是红线「生产写绝对不可以通过 MCP 暴露」要禁止的情况。
     *
     * <h3>现在的判据</h3>
     * <ol>
     *   <li>null / 空白 → **算生产**（fail-closed：没写环境不等于不是生产）；</li>
     *   <li>切词后**任一词元是测试白名单**（dev/qa/uat/test/testing/sit）→ 不算生产；</li>
     *   <li>其余一律**算生产**（含 prod1 / staging / 未知名字）。</li>
     * </ol>
     *
     * <p>保留词元解析而不改成字符串相等，是为了让 {@code intl-qa}、{@code cn_uat}、
     * {@code qa2} 这类带前后缀的测试环境仍被正确识别为测试（否则会把它们误锁）。
     */
    public static boolean isProduction(String environment) {
        if (environment == null || environment.trim().isEmpty()) {
            // 没配置环境 ≠ 不是生产。这是 fail-closed 的核心一条。
            return true;
        }
        String normalized = environment.trim().toLowerCase(Locale.ROOT)
                .replace('_', '-').replace('.', '-').replace('/', '-')
                .replace('\\', '-').replace(':', '-').replace(' ', '-');
        String[] tokens = normalized.split("-");
        for (String token : tokens) {
            if (!token.isEmpty() && isProductionToken(token)) {
                return true;
            }
        }
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            if (TEST_TOKENS.contains(token)) {
                return false;
            }
        }
        // 白名单之外一律生产（含 prod1 / staging / 未知名字）
        return true;
    }

    /** 环境集合里是否含生产。 */
    public static boolean containsProduction(Iterable<String> environments) {
        if (environments == null) {
            return false;
        }
        for (String environment : environments) {
            if (isProduction(environment)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 连接刷新的生产写禁令。
     *
     * <p>空 {@code environments} 不是「不限」，而是「全部」——它会扫到生产连接，
     * 所以与显式写 {@code prod} 同罪，一样拒绝。
     */
    public static void requireNonProductionConnectionRefresh(InfrastructureConnectionQuery query) {
        List<String> environments = query == null ? null : query.getEnvironments();
        if (environments == null || environments.isEmpty()) {
            throw McpException.forbidden("MCP 不得触发生产写：连接刷新必须显式限定非生产环境。"
                    + CONNECTION_SCOPE_HINT);
        }
        if (containsProduction(environments)) {
            throw McpException.forbidden(
                    "MCP 不得触发生产写：连接刷新的 environments 含生产环境 " + environments);
        }
    }

    /**
     * 资源单刷的生产写禁令：以资源**实际所在位置**判定，而不是调用方自报的环境。
     *
     * <p>调用方自报的环境可以撒慌（把 prod 资源说成 qa），所以必须回查服务。
     * 查不到位置时也拒绝——「查不到」不等于「不在生产」。
     */
    public static void requireNonProductionResourceRefresh(
            InfrastructureResourceLocatorService resources,
            String resourceKey,
            io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope access) {
        InfrastructureResourceDetailVO detail;
        try {
            detail = resources.detail(resourceKey, access);
        } catch (RuntimeException ex) {
            throw McpException.forbidden("MCP 不得触发生产写：无法确认资源 " + resourceKey
                    + " 的环境（" + ex.getClass().getSimpleName() + "），按 fail-closed 拒绝");
        }
        if (detail == null || detail.getLocations() == null || detail.getLocations().isEmpty()) {
            throw McpException.forbidden("MCP 不得触发生产写：资源 " + resourceKey
                    + " 没有任何已知位置，无法排除生产，按 fail-closed 拒绝");
        }
        Set<String> production = new LinkedHashSet<String>();
        for (InfrastructureResourceLocationVO location : detail.getLocations()) {
            if (location != null && isProduction(location.getEnvironment())) {
                production.add(String.valueOf(location.getEnvironment()));
            }
        }
        if (!production.isEmpty()) {
            throw McpException.forbidden("MCP 不得触发生产写：资源 " + resourceKey
                    + " 存在于生产环境 " + production);
        }
    }

    /**
     * 配置中心写操作（publish-config / delete-config / rollback-config）的 MCP 硬性生产禁令。
     *
     * <p>无论宿主是否打开 {@code allow-publish-production} / {@code allow-delete-production}，
     * 生产/public/未确认为测试域的命名空间永远不允许经 MCP 写入（绝对红线，fail-closed）：</p>
     * <ol>
     *   <li>{@code namespaceId} 为空、{@code public} 或含生产词元 → 立即拒绝；</li>
     *   <li>若配置中心服务已装配，回查命名空间元数据（支持 Nacos UUID 命名空间按真实
     *       {@code environment} / {@code namespaceName} 判定）：命中条目若其 {@code environment}
     *       或 {@code namespaceName} 落在生产/未知域 → 拒绝；命中且 {@code environment} 明确在
     *       测试白名单且命名不含生产词元 → 放行；</li>
     *   <li>未查到命名空间元数据时，按 {@link #isProduction(String)} 对 {@code namespaceId}
     *       fail-closed 判定（只有明确属于测试白名单的命名空间放行）。</li>
     * </ol>
     */
    public static void requireNonProductionConfigWrite(
            String namespaceId,
            InfrastructureConfigCenterService configCenterService) {
        String trimmed = namespaceId == null ? null : namespaceId.trim();
        if (trimmed == null || trimmed.isEmpty() || "public".equalsIgnoreCase(trimmed)) {
            throw McpException.forbidden(
                    "MCP 不得触发生产写：配置中心命名空间 \"" + namespaceId
                            + "\" 属于生产或公共命名空间，硬禁止经 MCP 写入");
        }
        if (containsProductionToken(trimmed)) {
            throw McpException.forbidden(
                    "MCP 不得触发生产写：配置中心命名空间 \"" + trimmed
                            + "\" 属于生产命名空间，硬禁止经 MCP 写入");
        }
        InfrastructureConfigNamespaceVO matched = findNamespaceMetadata(configCenterService, trimmed);
        if (matched != null) {
            if (matched.getNamespaceName() != null && containsProductionToken(matched.getNamespaceName())) {
                throw McpException.forbidden(
                        "MCP 不得触发生产写：配置中心命名空间 \"" + trimmed
                                + "\"（" + matched.getNamespaceName() + "）属于生产命名空间，硬禁止经 MCP 写入");
            }
            if (matched.getEnvironment() != null && !matched.getEnvironment().trim().isEmpty()) {
                if (isProduction(matched.getEnvironment())) {
                    throw McpException.forbidden(
                            "MCP 不得触发生产写：配置中心命名空间 \"" + trimmed
                                    + "\" 所属环境为生产（" + matched.getEnvironment() + "），硬禁止经 MCP 写入");
                }
                return;
            }
            if (isProduction(matched.getNamespaceName()) && isProduction(trimmed)) {
                throw McpException.forbidden(
                        "MCP 不得触发生产写：配置中心命名空间 \"" + trimmed
                                + "\" 无法确认为非生产测试环境，按 fail-closed 拒绝写入");
            }
            return;
        }
        if (isProduction(trimmed)) {
            throw McpException.forbidden(
                    "MCP 不得触发生产写：配置中心命名空间 \"" + trimmed
                            + "\" 属于生产或未知环境，硬禁止经 MCP 写入");
        }
    }

    private static boolean containsProductionToken(String text) {
        if (text == null || text.trim().isEmpty()) {
            return false;
        }
        String normalized = text.trim().toLowerCase(Locale.ROOT)
                .replace('_', '-').replace('.', '-').replace('/', '-')
                .replace('\\', '-').replace(':', '-').replace(' ', '-');
        for (String token : normalized.split("-")) {
            if (isProductionToken(token)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 命中生产词元或带数字后缀的生产词元（如 prod1、prd2、production2、pro1），
     * 但不误伤普通英文单词（如 product、profile）。
     */
    private static boolean isProductionToken(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        if (PRODUCTION_TOKENS.contains(token)) {
            return true;
        }
        for (String base : PRODUCTION_TOKENS) {
            if (token.startsWith(base) && token.length() > base.length()
                    && isAllAsciiDigits(token, base.length())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAllAsciiDigits(String text, int fromIndex) {
        for (int i = fromIndex; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch < '0' || ch > '9') {
                return false;
            }
        }
        return true;
    }

    private static InfrastructureConfigNamespaceVO findNamespaceMetadata(
            InfrastructureConfigCenterService configCenterService, String namespaceId) {
        if (configCenterService == null || namespaceId == null) {
            return null;
        }
        List<InfrastructureConfigNamespaceVO> namespaces;
        try {
            namespaces = configCenterService.listNamespaces();
        } catch (RuntimeException ex) {
            return null;
        }
        if (namespaces == null) {
            return null;
        }
        for (InfrastructureConfigNamespaceVO item : namespaces) {
            if (item != null && namespaceId.equals(item.getNamespaceId())) {
                return item;
            }
        }
        return null;
    }

    /** 平台链接写入（新增/修改）的生产写禁令：看请求里要写进去的环境。 */
    public static void requireNonProductionPlatformLinkWrite(InfrastructurePlatformLinkSaveRequest request) {
        if (request != null && isProduction(request.getEnvironment())) {
            throw McpException.forbidden("MCP 不得触发生产写：平台链接的 environment 指向生产环境 "
                    + request.getEnvironment());
        }
    }

    /**
     * 平台链接改/删的生产写禁令：既看**既有行**的环境，也看**新值**的环境。
     *
     * <p>只查新值不够——把一条生产链接「改到 qa」同样是对生产行的写；
     * 只查既有行也不够——把一条 qa 链接「改到 prod」等于在生产建档。两边都查。
     */
    public static void requireNonProductionPlatformLinkMutation(
            InfrastructurePlatformLinkService platformLinks,
            Long id,
            InfrastructurePlatformLinkSaveRequest request) {
        InfrastructurePlatformLinkVO existing = findById(platformLinks, id);
        if (existing != null && isProduction(existing.getEnvironment())) {
            throw McpException.forbidden("MCP 不得触发生产写：平台链接 " + id
                    + " 属于生产环境 " + existing.getEnvironment());
        }
        requireNonProductionPlatformLinkWrite(request);
    }

    /** 按 id 找既有行；找不到返回 null（让服务自己抛「不存在」，不抢先改错误语义）。 */
    private static InfrastructurePlatformLinkVO findById(
            InfrastructurePlatformLinkService platformLinks, Long id) {
        if (platformLinks == null || id == null) {
            return null;
        }
        List<InfrastructurePlatformLinkVO> all;
        try {
            all = platformLinks.list();
        } catch (RuntimeException ex) {
            // 连既有行都读不到时，不能假设它「不在生产」。
            throw McpException.forbidden("MCP 不得触发生产写：无法读取平台链接 "
                    + id + " 的现状（" + ex.getClass().getSimpleName() + "），按 fail-closed 拒绝");
        }
        if (all == null) {
            return null;
        }
        for (InfrastructurePlatformLinkVO link : all) {
            if (link != null && id.equals(link.getId())) {
                return link;
            }
        }
        return null;
    }
}
