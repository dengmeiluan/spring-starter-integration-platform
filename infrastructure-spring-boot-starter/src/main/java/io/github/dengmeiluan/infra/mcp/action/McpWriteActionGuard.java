package io.github.dengmeiluan.infra.mcp.action;

import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpResourceReader;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.catalog.InfrastructureConsolePageType;
import io.github.dengmeiluan.infra.catalog.InfrastructureMatchMode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearchResult;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearcher;
import io.github.dengmeiluan.infra.configcenter.ConfigSecretMasker;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigDeleteResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigPublishResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigRollbackResult;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureDbxConfigExporter;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchService;
import io.github.dengmeiluan.infra.core.UnifiedSearchQueryPlanner;
import io.github.dengmeiluan.infra.core.JdbcConfigPublishAuditStore;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureConsoleLinkRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceLiveSearchRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceVerifyRequest;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.key.McpKeyException;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRole;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpProductionGuard;

/** Shared authorization, credential-redaction, production, and configuration write checks. */
public final class McpWriteActionGuard {
    public static final String CONNECTION_VIEW = "infra:connection:view";
    public static final String CONNECTION_REFRESH = "infra:connection:refresh";
    public static final String CONNECTION_CONFIG = "infra:connection:config";
    public static final String RESOURCE_VIEW = "infra:resource-locator:view";
    public static final String RESOURCE_CONFIG = "infra:resource-locator:config";
    public static final String CONFIG_CENTER_VIEW = "infra:config:view";
    public static final String CONFIG_CENTER_WRITE = "infra:config:write";

    private McpWriteActionGuard() { }

// ═══ 2026-11-20 G1：受限档的配置内容按生产纪律脱敏（密码永不透出 MCP 面） ═══

    /**
     * 调用方是否处于**受限**凭据口径（可打码态）：{@link McpCredentialScope} 非 full，
     * **或 full 档但设了非空 fieldAllowlist**（2026-11-21 P0 旁路封堵补刀）。
     *
     * <p>2026-11-20 G1 斥候实锤：服务层（DefaultInfrastructureConfigCenterService）只对
     * **生产命名空间**脱敏——非生产的 {@code *_conn.properties} 原文含 {@code passwd=}
     * 明文，受限档（endpoint-account/endpoint/meta）key 只要带 {@code infra:config:view}
     * 就能读到。铁令「密码永不透出 MCP 面」落成纪律：**受限口径视一切命名空间按生产纪律**，
     * 工具面与资源面（McpResourceReader#configContent 复用本判定）的配置内容出参一律
     * 过 {@link ConfigSecretMasker}。
     *
     * <p>2026-11-21 P0 判例修正：原来只判 {@code scope != FULL}，full 档 + 非空 allowlist
     * 的 key 在非生产 ns 的配置原文**完全不打码**——allowlist 排除了 username，配置原文
     * 里的 {@code username=...} 照样出参，连接面收窄了、配置面原样漏，同一把 key 两个面
     * 两个口径。allowlist 是打码的**收窄器**（ConfigSecretMasker 三参 mask 的键可见判据），
     * 设了它就该按它打码，与本档位无关；full 档 + 无 allowlist 零变化（非生产看真值是
     * ConfigSecretMasker 类注释里的既定取舍，不因本条收紧）。四处出口
     * （{@link #maskConfigBodyIfRestricted} / {@link #maskedConfigContent} /
     * {@link #maskedDiff} / {@link #maskedHistoryContent}）都汇到本谓词，改这一处即全封。
     *
     * <p>2026-11-21 波8 兵蚁 P2-1 补刀：scopeOverrides 启用（非空）也算受限——override 是
     * 连接行维度的收窄，配置面无法按行映射哪条覆盖命中，唯一安全选择是整 key 按受限
     * 打码（保守方向；override 只可能比基线**更窄**，不会把受限误放宽）。full + 无
     * allowlist + 无 override 的 key 零变化。
     */

    public static boolean restrictedConfigScope(McpPrincipal principal) {
        return principal != null
                && (principal.getCredentialScope() != McpCredentialScope.FULL
                        || principal.getCredentialPolicy().getFieldAllowlist() != null
                        || principal.getCredentialPolicy().getScopeOverrideCount() > 0);
    }

/**
     * 文本出口的口径脱敏（受限档才施加；null/无命中原样返回，{@link ConfigSecretMasker#mask} 幂等）。
     * 2026-11-21 P0：脱敏档位=当前 key 的 credentialScope——原来固定 full 词汇表，
     * meta 档仍能从配置原文读到 host/username，旁路连接面裁剪。
     * 2026-11-21 策略化：allowlist 随 policy 传给三参 mask——字段白名单是打码的**收窄器**
     * （键可见 iff 档允许且叶段 ∈ allowlist，只收不放），出口不再各自散拼判定（choke point）。
     */

    public static String maskConfigBodyIfRestricted(McpPrincipal principal, String content) {
        return restrictedConfigScope(principal)
                ? ConfigSecretMasker.mask(content, principal.getCredentialScope(),
                        principal.getCredentialPolicy().getFieldAllowlist())
                : content;
    }

/**
     * 单份配置原文的口径脱敏：受限档且确有凭据键被打码时重建 VO（masked 如实置真，
     * sizeBytes 保留数据面事实的原文大小——打码改的是出参不是原文）；否则原样返回同一实例
     * （幂等：服务层已打码的生产内容 / 无凭据键的普通配置零变化、不虚标 masked）。
     * 2026-11-21 策略化：allowlist 随 policy 下传（同 {@link #maskConfigBodyIfRestricted}）；
     * md5 原样透传（get-config 出口随后由 withContentMd5 对打码后的内容重算——
     * 打码改了出参，旧 md5 对新内容必然不等，透传只为 builder 完整性）。
     */

    public static InfrastructureConfigContentVO maskedConfigContent(
            McpPrincipal principal, InfrastructureConfigContentVO vo) {
        if (vo == null || !restrictedConfigScope(principal)) {
            return vo;
        }
        String maskedBody = ConfigSecretMasker.mask(vo.getContent(), principal.getCredentialScope(),
                principal.getCredentialPolicy().getFieldAllowlist());
        if (maskedBody.equals(vo.getContent())) {
            return vo;
        }
        return InfrastructureConfigContentVO.builder()
                .namespaceId(vo.getNamespaceId())
                .group(vo.getGroup())
                .dataId(vo.getDataId())
                .format(vo.getFormat())
                .content(maskedBody)
                .sizeBytes(vo.getSizeBytes())
                .truncated(vo.isTruncated())
                .publicGroup(vo.isPublicGroup())
                .masked(true)
                .md5(vo.getMd5())
                .build();
    }

/** diff 行文本（left/right）的口径脱敏——行文本是内容出参，与 get-config 同一条封堵线。 */

    public static InfrastructureConfigDiffVO maskedDiff(
            McpPrincipal principal, InfrastructureConfigDiffVO vo) {
        if (vo == null || !restrictedConfigScope(principal)
                || (vo.getLines() == null && vo.getKeyDiff() == null)) {
            return vo;
        }
        List<InfrastructureConfigDiffVO.DiffLineVO> lines = null;
        if (vo.getLines() != null) {
            lines = new ArrayList<InfrastructureConfigDiffVO.DiffLineVO>(vo.getLines().size());
            for (InfrastructureConfigDiffVO.DiffLineVO line : vo.getLines()) {
                if (line == null) {
                    lines.add(null);
                    continue;
                }
                lines.add(InfrastructureConfigDiffVO.DiffLineVO.builder()
                        .kind(line.getKind())
                        .leftNumber(line.getLeftNumber())
                        .rightNumber(line.getRightNumber())
                        .left(maskConfigBodyIfRestricted(principal, line.getLeft()))
                        .right(maskConfigBodyIfRestricted(principal, line.getRight()))
                        .build());
            }
        }
        InfrastructureConfigDiffVO.KeyDiffVO maskedKeyDiff = maskKeyDiff(principal, vo.getKeyDiff());
        return InfrastructureConfigDiffVO.builder()
                .paired(vo.isPaired())
                .pairingRule(vo.getPairingRule())
                .leftNamespaceId(vo.getLeftNamespaceId())
                .leftEnvironment(vo.getLeftEnvironment())
                .leftGroup(vo.getLeftGroup())
                .leftDataId(vo.getLeftDataId())
                .rightNamespaceId(vo.getRightNamespaceId())
                .rightEnvironment(vo.getRightEnvironment())
                .rightGroup(vo.getRightGroup())
                .rightDataId(vo.getRightDataId())
                .addedLines(vo.getAddedLines())
                .removedLines(vo.getRemovedLines())
                .changedLines(vo.getChangedLines())
                .identical(vo.isIdentical())
                .truncated(vo.isTruncated())
                .lines(lines)
                .keyDiff(maskedKeyDiff)
                .build();
    }


    public static InfrastructureConfigDiffVO.KeyDiffVO maskKeyDiff(
            McpPrincipal principal, InfrastructureConfigDiffVO.KeyDiffVO keyDiff) {
        if (keyDiff == null) {
            return null;
        }
        List<InfrastructureConfigDiffVO.KeyValueEntryVO> onlyLeft = maskKeyValueEntries(
                principal, keyDiff.getOnlyInLeft());
        List<InfrastructureConfigDiffVO.KeyValueEntryVO> onlyRight = maskKeyValueEntries(
                principal, keyDiff.getOnlyInRight());
        List<InfrastructureConfigDiffVO.ChangedKeyEntryVO> changed =
                new ArrayList<InfrastructureConfigDiffVO.ChangedKeyEntryVO>();
        if (keyDiff.getChanged() != null) {
            for (InfrastructureConfigDiffVO.ChangedKeyEntryVO item : keyDiff.getChanged()) {
                if (item == null) {
                    continue;
                }
                String maskedLeft = maskKeyDiffValue(principal, item.getKey(), item.getLeftValue());
                String maskedRight = maskKeyDiffValue(principal, item.getKey(), item.getRightValue());
                boolean diffMasked = item.isValueDiffMasked()
                        || (maskedLeft != null && maskedLeft.equals(maskedRight));
                changed.add(InfrastructureConfigDiffVO.ChangedKeyEntryVO.builder()
                        .key(item.getKey())
                        .leftValue(maskedLeft)
                        .rightValue(maskedRight)
                        .valueDiffMasked(diffMasked)
                        .build());
            }
        }
        return InfrastructureConfigDiffVO.KeyDiffVO.builder()
                .onlyInLeft(onlyLeft)
                .onlyInRight(onlyRight)
                .changed(changed)
                .sameCount(keyDiff.getSameCount())
                .build();
    }


    public static List<InfrastructureConfigDiffVO.KeyValueEntryVO> maskKeyValueEntries(
            McpPrincipal principal, List<InfrastructureConfigDiffVO.KeyValueEntryVO> entries) {
        if (entries == null) {
            return null;
        }
        List<InfrastructureConfigDiffVO.KeyValueEntryVO> out =
                new ArrayList<InfrastructureConfigDiffVO.KeyValueEntryVO>(entries.size());
        for (InfrastructureConfigDiffVO.KeyValueEntryVO item : entries) {
            if (item == null) {
                continue;
            }
            out.add(InfrastructureConfigDiffVO.KeyValueEntryVO.builder()
                    .key(item.getKey())
                    .value(maskKeyDiffValue(principal, item.getKey(), item.getValue()))
                    .build());
        }
        return out;
    }


    public static String maskKeyDiffValue(McpPrincipal principal, String key, String rawValue) {
        if (rawValue == null || rawValue.isEmpty() || "******".equals(rawValue.trim())) {
            return rawValue;
        }
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        if (ConfigSecretMasker.isMaskedKey(key, policy.getCredentialScope(), policy.getFieldAllowlist())) {
            return "******";
        }
        return ConfigSecretMasker.maskValue(key, rawValue);
    }

/**
     * 历史原文的口径脱敏（与 maskedConfigContent 同款取舍：确有打码才重建并置 masked）。
     * 2026-11-21 策略化：allowlist 随 policy 下传三参 mask（同款收窄器语义）。
     */

    public static InfrastructureConfigHistoryContentVO maskedHistoryContent(
            McpPrincipal principal, InfrastructureConfigHistoryContentVO vo) {
        if (vo == null || !restrictedConfigScope(principal)) {
            return vo;
        }
        String maskedBody = ConfigSecretMasker.mask(vo.getContent(), principal.getCredentialScope(),
                principal.getCredentialPolicy().getFieldAllowlist());
        if (maskedBody.equals(vo.getContent())) {
            return vo;
        }
        return InfrastructureConfigHistoryContentVO.builder()
                .namespaceId(vo.getNamespaceId())
                .group(vo.getGroup())
                .dataId(vo.getDataId())
                .nid(vo.getNid())
                .content(maskedBody)
                .masked(true)
                .truncated(vo.isTruncated())
                .build();
    }

// ═══ 2026-11-21 配置写路径与 per-key 命名空间作用域（infra_config_center） ═══

    /**
     * per-key 命名空间作用域判定（2026-11-21）：infra_config_center 一切带 namespaceId
     * 参数的 action（含 publish-config、diff 的 left/right 两侧）分派前过这一道——
     * key 的凭据策略圈了 namespaces 集合时，圈外命名空间一律 -32003（fail-closed：
     * 签发人明确圈了范围，就把「圈外的一切」挡住）。集合 null/空=不限制（yml/存量 key
     * 全零变化）。判定收敛在 {@link McpCredentialPolicy#namespaceAllowed}——唯一事实源，
     * 本方法只做 MCP 错误翻译，绝不复制第二套集合判定。
     */

    public static void requireConfigNamespaceAllowed(McpPrincipal principal, String namespaceId) {
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        if (!policy.namespaceAllowed(namespaceId)) {
            throw McpException.forbidden("key 未授权该命名空间（per-key namespaces 作用域）："
                    + namespaceId + " 不在本 key 的命名空间清单内——连接/配置两面的下钻被拒；"
                    + "需要访问请让签发人把该命名空间加进 key 的 namespaces，或换一把具备该作用域的 key");
        }
        /*
         * 2026-11-25 生产实测补洞：只圈了 environments 的 key 此前仍能读 prd 命名空间配置
         * （namespaces=null 被当成「不限制」）。「一键环境标识」在配置面同样是硬边界：
         * 没显式圈 namespaces 时，命名空间必须能映射到某个允许环境（id 等于 env，或以
         * env- / env_ 开头）。生产命名空间（prd/intl-prd…）因此自然被挡住，fail-closed。
         * 需要自定义命名空间（如 spider）请显式签发 namespaces。
         */
        java.util.Set<String> envs = policy.getEnvironments();
        if ((policy.getNamespaces() == null || policy.getNamespaces().isEmpty())
                && envs != null && !envs.isEmpty() && namespaceId != null
                && !namespaceMatchesEnvironments(namespaceId, envs)) {
            /*
             * 2.0.156：生产命名空间（prd / intl-prd …）的标签与环境名（prod）不同名，
             * 映射规则天然挡死「圈了 prod 也读不到生产配置」。生产读取按用户口径要
             * 「限制人群」：只有 key 显式圈了 prod 环境 **且** 持超管权限
             * （infra:connection:export-production，与生产导出同一权限串）才放行；
             * 出参仍走服务层生产脱敏（maskProductionSecrets 默认 true：密钥/账号/URL
             * 按 key 档位打码），生产可写凭证明文永不出现在任何回包。
             */
            if (!prodNamespaceAllowedForSuperAdmin(principal, namespaceId, envs)) {
                throw McpException.forbidden("key 的环境作用域不含命名空间 \"" + namespaceId
                        + "\"（允许环境=" + envs + "）：生产/未映射命名空间需显式 namespaces，"
                        + "或圈 prod 环境并持超管权限 "
                        + io.github.dengmeiluan.infra.export.ProductionExportProperties.PERMISSION
                        + "——不是参数错误，是作用域边界");
            }
        }
    }

/** 生产命名空间标签：按 [-_] 分词后含 prd/prod 段（prd、intl-prd、prd-xxx…）。 */

    public static boolean isProductionNamespaceLabel(String namespaceId) {
        if (namespaceId == null) {
            return false;
        }
        for (String token : namespaceId.trim().toLowerCase(java.util.Locale.ROOT).split("[-_]")) {
            if ("prd".equals(token) || "prod".equals(token)) {
                return true;
            }
        }
        return false;
    }

/** 生产配置读取的「限制人群」：显式 prod 环境 + 超管权限，两者缺一不可。 */

    public static boolean prodNamespaceAllowedForSuperAdmin(
            McpPrincipal principal, String namespaceId, java.util.Set<String> envs) {
        if (!isProductionNamespaceLabel(namespaceId)) {
            return false;
        }
        boolean prodEnv = false;
        for (String env : envs) {
            if (env != null && "prod".equalsIgnoreCase(env.trim())) {
                prodEnv = true;
                break;
            }
        }
        return prodEnv && principal.hasPermission(
                io.github.dengmeiluan.infra.export.ProductionExportProperties.PERMISSION);
    }

/** 命名空间 → 环境映射（只用于「没显式圈 namespaces」时的 fail-closed 兜底）。 */

    public static boolean namespaceMatchesEnvironments(String namespaceId, java.util.Set<String> envs) {
        String id = namespaceId.trim().toLowerCase(java.util.Locale.ROOT);
        for (String env : envs) {
            if (env == null) {
                continue;
            }
            String normalized = env.trim().toLowerCase(java.util.Locale.ROOT);
            if (normalized.isEmpty()) {
                continue;
            }
            if (id.equals(normalized) || id.startsWith(normalized + "-")
                    || id.startsWith(normalized + "_")) {
                return true;
            }
        }
        return false;
    }

/**
     * get-config 出口补 md5（2026-11-21 配置写路径）：对<b>出参 content</b>（本 key 实际
     * 拿到的、已过截断与口径脱敏的内容）计算 MD5——与 REST GET /config 的 ETag 头同算法
     * 同值（UTF-8 字节的 MD5 hex 小写，算法副本见下 {@link #md5Hex}）。null VO 原样返回
     * （服务层 getConfig 对不可见/不存在走异常，null 只是防御替身）。
     */

    public static InfrastructureConfigContentVO withContentMd5(InfrastructureConfigContentVO vo) {
        if (vo == null) {
            return vo;
        }
        return InfrastructureConfigContentVO.builder()
                .namespaceId(vo.getNamespaceId())
                .group(vo.getGroup())
                .dataId(vo.getDataId())
                .format(vo.getFormat())
                .content(vo.getContent())
                .sizeBytes(vo.getSizeBytes())
                .truncated(vo.isTruncated())
                .publicGroup(vo.isPublicGroup())
                .masked(vo.isMasked())
                .md5(md5Hex(vo.getContent()))
                .build();
    }

/**
     * UTF-8 字节的 MD5 十六进制小写——与服务层/REST 控制器的同名算法是第三份**有意副本**
     *（那两份各自 package-private，跨包够不着；「同一算法三处」由契约测试的等值断言钉住，
     * 与 phrasePrefixTokens 的副本判例同款：合并需要跨包公开一个 util，为一个算法
     * 扩公开面不值）。与 GET /config 的 ETag、publish 的 baseMd5/casMd5 同值。
     */

    public static String md5Hex(String value) {
        try {
            byte[] bytes = java.security.MessageDigest.getInstance("MD5")
                    .digest((value == null ? "" : value)
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte item : bytes) {
                result.append(Character.forDigit((item >>> 4) & 0x0f, 16));
                result.append(Character.forDigit(item & 0x0f, 16));
            }
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("MD5 is unavailable", ex);
        }
    }


    public static void requirePermission(McpPrincipal principal, String permission) {
        if (!principal.hasPermission(permission)) {
            throw McpException.forbidden("缺少权限 " + permission);
        }
    }

/** 写操作总闸：API-key 必须显式 allow-write（默认 false，fail-closed）。 */

    public static void requireWrite(McpPrincipal principal) {
        if (!principal.isAllowWrite()) {
            throw McpException.forbidden("写操作未授权（该 API-key allow-write=false）");
        }
    }

/** 破坏性动作需调用方显式 confirm=true——对齐 ES 工作台的 elicitation 确认语义。 */

    public static void requireConfirm(Map<String, Object> args) {
        Object confirm = args.get("confirm");
        if (!(confirm instanceof Boolean) || !((Boolean) confirm)) {
            throw McpException.invalidParams("写操作需 confirm=true 显式确认");
        }
    }

/**
     * 统一搜索的门禁：三域查看权任一即可（与 REST 控制器的 @PreAuthorize「或」同构）。
     * 2026-11-21 补第三权 {@code infra:config:view}（波7 K9）：CONFIG 走活桥后，
     * config-only 用户在统一搜索里有自己可检索的域——挡住他会把「你有权搜的东西」
     * 藏在一个你调不动的工具里（与 Task 7 的失效模式同款）。真正的裁剪仍按
     * searchableObjectTypes 白名单下推（config-only 只出 CONFIG 分组）。
     */

    public static void requireAnyViewPermission(McpPrincipal principal) {
        if (!principal.hasPermission(CONNECTION_VIEW)
                && !principal.hasPermission(RESOURCE_VIEW)
                && !principal.hasPermission(CONFIG_CENTER_VIEW)) {
            throw McpException.forbidden(
                    "缺少权限 " + CONNECTION_VIEW + " / " + CONFIG_CENTER_VIEW + " / "
                            + RESOURCE_VIEW + "（任一即可）");
        }
    }

    public static String requireExpectedMd5(Map<String, Object> arguments) {
        return McpActionArguments.requireText(arguments, "expectedMd5");
    }

    public static String requireBaseMd5(Map<String, Object> arguments) {
        return McpActionArguments.requireText(arguments, "baseMd5");
    }

    public static void requireNonProductionConfigWrite(
            String namespaceId, InfrastructureConfigCenterService configCenterService) {
        McpProductionGuard.requireNonProductionConfigWrite(namespaceId, configCenterService);
    }
}
