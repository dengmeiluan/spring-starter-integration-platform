package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;

import java.util.Set;

/**
 * 2026-09-04 资源元信息产品化 SPI：每产品一个 provider，返回结构化实时面板。
 *
 * <p>与官方控制台对齐的元信息深度（RocketMQ topic 状态+消费组堆积、ES 分片/别名、
 * Redis INFO 等）从这里出，不再往统一薄层 detail VO 上打补丁。实现约定：
 *
 * <ul>
 *   <li>只读——只允许枚举/统计类读端点，禁止任何写语义；</li>
 *   <li>fail-closed 同 data plane 纪律：取不到的键不下发，不编造占位值；</li>
 *   <li>值一律服务端格式化成字符串（口径单一大炮位），前端只渲染；</li>
 *   <li>目标类型不支持时抛 {@link UnsupportedOperationException}，
 *       服务层翻译为 UNSUPPORTED_RESOURCE_TYPE 域码（与定义端点先例一致）。</li>
 * </ul>
 */
public interface ResourceDetailPanelProvider {

    Set<InfrastructureProductType> productTypes();

    /** 声明产品下可出面板的资源类型集——注册表据此判 supports，前端据 capabilities 决定是否出「元信息」tab。 */
    Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType);

    InfrastructureResourcePanelVO buildPanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target);
}
