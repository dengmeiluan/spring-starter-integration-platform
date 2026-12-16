package io.github.dengmeiluan.infra.platform;

import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;

import java.util.List;

public interface InfrastructurePlatformLinkService {

    List<InfrastructurePlatformLinkVO> list();

    InfrastructurePlatformLinkVO create(InfrastructurePlatformLinkSaveRequest request);

    InfrastructurePlatformLinkVO update(Long id, InfrastructurePlatformLinkSaveRequest request);

    void delete(Long id);

    /** reveal 与 copy 共用同一解密语义；审计差异由 Controller 层 action 区分。 */
    InfrastructureSecretVO reveal(Long id);
}
