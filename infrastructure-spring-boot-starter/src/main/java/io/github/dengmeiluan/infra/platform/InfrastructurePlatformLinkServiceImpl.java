package io.github.dengmeiluan.infra.platform;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.entity.InfrastructurePlatformLink;
import io.github.dengmeiluan.infra.catalog.InfraUnifiedSearchDocMaintainer;
import io.github.dengmeiluan.infra.mapper.InfrastructurePlatformLinkMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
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

    private final InfrastructurePlatformLinkMapper mapper;
    private final InfrastructurePlatformLinkCipher cipher;
    private final InfrastructureModuleProperties properties;
    private final Clock clock;
    private final InfrastructureSecurityContext securityContext;
    /** 统一搜索文档（V11）PLATFORM_LINK 分区的维护方——每次增删改后整段重算（几十行量级）。 */
    private final InfraUnifiedSearchDocMaintainer unifiedDocMaintainer;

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
        return toVO(persisted == null ? link : persisted);
    }

    @Override
    public InfrastructurePlatformLinkVO update(
            Long id, InfrastructurePlatformLinkSaveRequest request) {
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
        return toVO(requireExisting(id));
    }

    @Override
    public void delete(Long id) {
        if (mapper.logicalDelete(id, currentUsername()) == 0) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.PLATFORM_LINK_NOT_FOUND);
        }
        // 软删后必须重算：链接从命令面板消失，与它从列表消失同步。
        refreshUnifiedSearchDocs();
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
        InfrastructurePlatformLink existing = requireExisting(id);
        if (!hasText(existing.getSecretCipher())) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.PLATFORM_LINK_NO_SECRET);
        }
        String value = cipher.decrypt(existing.getSecretCipher());
        long ttl = Math.max(1, properties.getPlatformLink().getRevealSeconds());
        return new InfrastructureSecretVO(value,
                Instant.now(clock).plusSeconds(ttl));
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
