package io.github.dengmeiluan.infra.platform;

import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.EnvironmentDomains;
import io.github.dengmeiluan.infra.core.WritableSecretAccessDeniedException;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.entity.InfrastructurePlatformLink;
import io.github.dengmeiluan.infra.catalog.InfraUnifiedSearchDocMaintainer;
import io.github.dengmeiluan.infra.mapper.InfrastructurePlatformLinkMapper;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 平台链接管理服务。
 * 并发写为 last-writer-wins（read-modify-write 无版本守卫），管理台低并发域的可接受取舍。
 */
@Service
public class InfrastructurePlatformLinkServiceImpl
        implements InfrastructurePlatformLinkService {

    private static final String AUDIT_MODULE = "infrastructure-platform-link";
    private static final ThreadLocal<Boolean> CONTROLLER_AUDIT_ACTIVE = new ThreadLocal<Boolean>();

    private final InfrastructurePlatformLinkMapper mapper;
    private final InfrastructurePlatformLinkCipher cipher;
    private final InfrastructureModuleProperties properties;
    private final Clock clock;
    private final InfrastructureSecurityContext securityContext;
    /** 统一搜索文档（V11）PLATFORM_LINK 分区的维护方——每次增删改后整段重算（几十行量级）。 */
    private final InfraUnifiedSearchDocMaintainer unifiedDocMaintainer;
    /** 可选审计记录器（软注入保持既有 6 参构造器兼容）。 */
    private InfrastructureAuditLogger auditLogger;
    /** 可选统一安全审计服务（W2 纵深防御守卫拒绝落账，软注入保持既有 6 参构造器兼容）。 */
    private InfraSecurityAuditService securityAuditService;

    public InfrastructurePlatformLinkServiceImpl(
            InfrastructurePlatformLinkMapper mapper,
            InfrastructurePlatformLinkCipher cipher,
            InfrastructureModuleProperties properties,
            Clock clock,
            InfrastructureSecurityContext securityContext,
            InfraUnifiedSearchDocMaintainer unifiedDocMaintainer) {
        this.mapper = mapper;
        this.cipher = cipher;
        this.properties = properties;
        this.clock = clock;
        this.securityContext = securityContext;
        this.unifiedDocMaintainer = unifiedDocMaintainer;
    }

    @Autowired(required = false)
    public void setAuditLogger(InfrastructureAuditLogger auditLogger) {
        this.auditLogger = auditLogger;
    }

    @Autowired(required = false)
    public void setSecurityAuditService(InfraSecurityAuditService securityAuditService) {
        this.securityAuditService = securityAuditService;
    }

    /** 供 REST 控制器声明已自行记录同次调用审计，避免同一 HTTP 请求落两条重复记录。 */
    public static void setControllerAuditActive(boolean active) {
        if (active) {
            CONTROLLER_AUDIT_ACTIVE.set(Boolean.TRUE);
        } else {
            CONTROLLER_AUDIT_ACTIVE.remove();
        }
    }

    @Override
    public List<InfrastructurePlatformLinkVO> list() {
        List<InfrastructurePlatformLinkVO> result = new ArrayList<>();
        List<InfrastructurePlatformLink> rows = mapper.selectAllActive();
        if (rows != null) {
            for (InfrastructurePlatformLink row : rows) {
                result.add(toVO(row));
            }
        }
        return result;
    }

    @Override
    public InfrastructurePlatformLinkVO create(
            InfrastructurePlatformLinkSaveRequest request) {
        String env = request == null ? null : request.getEnvironment();
        String group = request == null ? null : request.getPlatformGroup();
        try {
            requireHttpUrl(request.getUrl());
            InfrastructurePlatformLink link = new InfrastructurePlatformLink();
            applyEditableFields(link, request);
            link.setSecretCipher(resolveCipherForSave(null, request.getPassword()));
            link.setCreatedBy(currentUsername());
            link.setUpdatedBy(link.getCreatedBy());
            link.setCreatedAt(LocalDateTime.now(clock));
            link.setUpdatedAt(link.getCreatedAt());
            mapper.insert(link);
            InfrastructurePlatformLink persisted = mapper.selectActiveById(link.getId());
            refreshUnifiedSearchDocs();
            InfrastructurePlatformLinkVO vo = toVO(persisted == null ? link : persisted);
            audit("PLATFORM_LINK_CREATE", "POST", "/api/infrastructure/platform-links", true, null,
                    "id=" + vo.getId() + ";group=" + safeAuditValue(vo.getPlatformGroup())
                            + ";env=" + safeAuditValue(vo.getEnvironment())
                            + ";hasSecret=" + vo.isHasSecret());
            return vo;
        } catch (RuntimeException ex) {
            audit("PLATFORM_LINK_CREATE", "POST", "/api/infrastructure/platform-links", false, errorCodeOf(ex),
                    "group=" + safeAuditValue(group) + ";env=" + safeAuditValue(env));
            throw ex;
        }
    }

    @Override
    public InfrastructurePlatformLinkVO update(
            Long id, InfrastructurePlatformLinkSaveRequest request) {
        String env = request == null ? null : request.getEnvironment();
        String group = request == null ? null : request.getPlatformGroup();
        try {
            requireHttpUrl(request.getUrl());
            InfrastructurePlatformLink existing = requireExisting(id);
            InfrastructurePlatformLink link = new InfrastructurePlatformLink();
            link.setId(id);
            applyEditableFields(link, request);
            link.setSecretCipher(
                    resolveCipherForSave(existing.getSecretCipher(), request.getPassword()));
            link.setUpdatedBy(currentUsername());
            link.setUpdatedAt(LocalDateTime.now(clock));
            mapper.updateActive(link);
            refreshUnifiedSearchDocs();
            InfrastructurePlatformLinkVO vo = toVO(requireExisting(id));
            audit("PLATFORM_LINK_UPDATE", "PUT", "/api/infrastructure/platform-links/" + id, true, null,
                    "id=" + id + ";group=" + safeAuditValue(vo.getPlatformGroup())
                            + ";env=" + safeAuditValue(vo.getEnvironment())
                            + ";hasSecret=" + vo.isHasSecret());
            return vo;
        } catch (RuntimeException ex) {
            audit("PLATFORM_LINK_UPDATE", "PUT", "/api/infrastructure/platform-links/" + id, false, errorCodeOf(ex),
                    "id=" + id + ";group=" + safeAuditValue(group) + ";env=" + safeAuditValue(env));
            throw ex;
        }
    }

    @Override
    public void delete(Long id) {
        try {
            if (mapper.logicalDelete(id, currentUsername()) == 0) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.PLATFORM_LINK_NOT_FOUND);
            }
            // 软删后必须重算：链接从命令面板消失，与它从列表消失同步。
            refreshUnifiedSearchDocs();
            audit("PLATFORM_LINK_DELETE", "DELETE", "/api/infrastructure/platform-links/" + id, true, null,
                    "id=" + id);
        } catch (RuntimeException ex) {
            audit("PLATFORM_LINK_DELETE", "DELETE", "/api/infrastructure/platform-links/" + id, false,
                    errorCodeOf(ex), "id=" + id);
            throw ex;
        }
    }

    /**
     * 统一搜索文档 PLATFORM_LINK 分区整段重算。
     *
     * <p>置于写库之后而非之前，且**失败不影响本次保存的返回**——维护方内部已降级
     * （refreshPlatformLinkDocsQuietly 只记 warn）。本服务的三个写方法都不带
     * @Transactional（autocommit），故这里不存在「重算失败毒化外层事务」的问题。</p>
     *
     * <p>整段重算而非按行增删：这张表是几十行量级，一条 DELETE + 一条 INSERT…SELECT
     * 比维护三条不同形态的行级语句便宜，也不会因为漏掉某个写入点而漂移。</p>
     */
    private void refreshUnifiedSearchDocs() {
        unifiedDocMaintainer.refreshPlatformLinkDocsQuietly();
    }

    @Override
    public InfrastructureSecretVO reveal(Long id) {
        String env = null;
        try {
            InfrastructurePlatformLink existing = requireExisting(id);
            env = existing.getEnvironment();
            if (EnvironmentDomains.isProductionDomain(env)) {
                WritableSecretAccessDeniedException denied = new WritableSecretAccessDeniedException(
                        WritableSecretAccessDeniedException.CODE_PROD_PLATFORM_LINK_SECRET_FORBIDDEN,
                        "生产环境平台链接凭据禁止通过控制台查看或复制",
                        String.valueOf(id),
                        env,
                        "PLATFORM_LINK",
                        "password");
                recordProdRevealDenial(id, existing, env, denied);
                throw denied;
            }
            if (!hasText(existing.getSecretCipher())) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.PLATFORM_LINK_NO_SECRET);
            }
            String value = cipher.decrypt(existing.getSecretCipher());
            long ttl = Math.max(1, properties.getPlatformLink().getRevealSeconds());
            audit("PLATFORM_LINK_SECRET_REVEAL", "POST",
                    "/api/infrastructure/platform-links/" + id + "/secret/reveal", true, null,
                    "id=" + id + ";group=" + safeAuditValue(existing.getPlatformGroup())
                            + ";env=" + safeAuditValue(env));
            return new InfrastructureSecretVO(value,
                    Instant.now(clock).plusSeconds(ttl));
        } catch (RuntimeException ex) {
            audit("PLATFORM_LINK_SECRET_REVEAL", "POST",
                    "/api/infrastructure/platform-links/" + id + "/secret/reveal", false, errorCodeOf(ex),
                    "id=" + id + (hasText(env) ? ";env=" + safeAuditValue(env) : ""));
            throw ex;
        }
    }

    private void audit(String action, String method, String url, boolean success,
                       String errorMsg, String resource) {
        if (auditLogger == null || Boolean.TRUE.equals(CONTROLLER_AUDIT_ACTIVE.get())) {
            return;
        }
        try {
            InfraUser user = securityContext == null ? null : securityContext.currentUser();
            auditLogger.audit(InfraAuditEvent.builder()
                    .module(AUDIT_MODULE)
                    .action(action)
                    .userId(user == null ? null : user.getId())
                    .username(user == null ? null : user.getUsername())
                    .method(method)
                    .url(url)
                    .success(success)
                    .errorMsg(errorMsg)
                    .resource(resource)
                    .build());
        } catch (RuntimeException ignored) {
            // 审计落盘异常不得阻断业务流程
        }
    }

    private void recordProdRevealDenial(Long id,
                                      InfrastructurePlatformLink existing,
                                      String env,
                                      WritableSecretAccessDeniedException denied) {
        if (securityAuditService == null) {
            return;
        }
        try {
            InfraUser user = securityContext == null ? null : securityContext.currentUser();
            String userId = user == null || user.getId() == null ? null : String.valueOf(user.getId());
            String username = user == null ? null : user.getUsername();
            String resource = "id=" + id
                    + ";group=" + safeAuditValue(existing.getPlatformGroup())
                    + ";env=" + safeAuditValue(env);
            securityAuditService.recordGuardDenial(
                    InfraSecurityAuditRecord.CHANNEL_UI,
                    InfraSecurityAuditRecord.ACTOR_HUMAN,
                    userId,
                    username,
                    InfraSecurityAuditRecord.DOMAIN_PLATFORM_LINKS,
                    AUDIT_MODULE,
                    "PLATFORM_LINK_SECRET_REVEAL",
                    resource,
                    env,
                    InfraSecurityAuditService.GUARD_PROD_PLATFORM_LINK_SECRET_FORBIDDEN,
                    InfraSecurityAuditRecord.RISK_HIGH,
                    denied.getMessage(),
                    null,
                    null,
                    false);
        } catch (RuntimeException ignored) {
            // 审计落盘异常不得阻断安全拒绝响应
        }
    }

    private static String errorCodeOf(RuntimeException ex) {
        if (ex instanceof WritableSecretAccessDeniedException) {
            return ((WritableSecretAccessDeniedException) ex).getErrorCode();
        }
        if (ex instanceof InfrastructureCatalogException) {
            InfrastructureCatalogErrorCode code = ((InfrastructureCatalogException) ex).getErrorCode();
            return code == null ? ex.getClass().getSimpleName() : code.name();
        }
        return ex.getClass().getSimpleName();
    }

    private static String safeAuditValue(String value) {
        if (value == null) {
            return "";
        }
        String sanitized = value.replace(';', '_').replace('=', '_')
                .replace('\r', '_').replace('\n', '_').trim();
        return sanitized.length() > 64 ? sanitized.substring(0, 64) : sanitized;
    }

    private InfrastructurePlatformLink requireExisting(Long id) {
        InfrastructurePlatformLink existing = mapper.selectActiveById(id);
        if (existing == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.PLATFORM_LINK_NOT_FOUND);
        }
        return existing;
    }

    private void applyEditableFields(InfrastructurePlatformLink link,
                                     InfrastructurePlatformLinkSaveRequest request) {
        link.setPlatformGroup(request.getPlatformGroup().trim());
        link.setLinkName(request.getLinkName().trim());
        link.setEnvironment(request.getEnvironment() == null
                ? "" : request.getEnvironment().trim());
        link.setUrl(request.getUrl().trim());
        link.setAccount(trimToNull(request.getAccount()));
        link.setRemark(trimToNull(request.getRemark()));
        link.setSortNo(request.getSortNo() == null ? 0 : request.getSortNo());
    }

    /**
     * 密码三态：null=沿用原密文；空串=清除；非空=重新加密。
     * 密码不 trim：首尾空白是合法密码内容；清除语义仅认空串 ""。
     * 与 applyEditableFields 的 trim 口径不对称是有意为之，防后人误改。
     */
    private String resolveCipherForSave(String existingCipher, String password) {
        if (password == null) {
            return existingCipher;
        }
        if (password.isEmpty()) {
            return null;
        }
        return cipher.encrypt(password);
    }

    private static void requireHttpUrl(String url) {
        String value = url == null ? "" : url.trim().toLowerCase();
        if (!(value.startsWith("http://") || value.startsWith("https://"))) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.PLATFORM_LINK_INVALID_URL);
        }
    }

    private InfrastructurePlatformLinkVO toVO(InfrastructurePlatformLink row) {
        return new InfrastructurePlatformLinkVO(
                row.getId(), row.getPlatformGroup(), row.getLinkName(),
                row.getEnvironment(), row.getUrl(), row.getAccount(),
                hasText(row.getSecretCipher()), row.getRemark(), row.getSortNo(),
                row.getUpdatedBy(),
                row.getUpdatedAt() == null ? null
                        : row.getUpdatedAt().atZone(clock.getZone()).toInstant());
    }

    private String currentUsername() {
        if (securityContext == null) {
            return null;
        }
        InfraUser user = securityContext.currentUser();
        return user == null ? null : user.getUsername();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
