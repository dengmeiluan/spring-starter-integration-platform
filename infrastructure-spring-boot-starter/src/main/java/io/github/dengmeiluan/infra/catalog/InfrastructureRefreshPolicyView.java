package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 刷新策略快照（2026-11-28）：回答「数据为什么没有自动更新」。
 *
 * <p>线上实证：宿主 {@code stale-refresh-enabled} 默认 false → 定时重扫从不运行 →
 * 队列承载坐标（2.0.300 新增）永远不回填。配置本身是安全设计（不让 starter 替宿主扫生产），
 * 但**没有任何出口能说明这一点**，用户只能怀疑「是不是坏了」。REST {@code /sources} 与
 * MCP {@code infra_resources(action=refresh-policy)} 共用本组件，保证两处判据一致。</p>
 *
 * <p>只读、无密钥、无副作用；properties 缺席时 {@code known=false}，不臆测。</p>
 */
@Component("infraRefreshPolicyView")
public class InfrastructureRefreshPolicyView {

    private final ObjectProvider<InfrastructureModuleProperties> properties;

    public InfrastructureRefreshPolicyView(
            ObjectProvider<InfrastructureModuleProperties> properties) {
        this.properties = properties;
    }

    public Map<String, Object> snapshot() {
        InfrastructureModuleProperties moduleProperties =
                properties == null ? null : properties.getIfAvailable();
        InfrastructureModuleProperties.ResourceCatalog catalog =
                moduleProperties == null ? null : moduleProperties.getResourceCatalog();
        Map<String, Object> policy = new LinkedHashMap<String, Object>();
        if (catalog == null) {
            policy.put("known", Boolean.FALSE);
            return policy;
        }
        policy.put("known", Boolean.TRUE);
        policy.put("staleRefreshEnabled", catalog.isStaleRefreshEnabled());
        policy.put("staleRefreshOlderThanSeconds", catalog.getStaleRefreshOlderThanSeconds());
        policy.put("staleRefreshFixedDelayMillis", catalog.getStaleRefreshFixedDelayMillis());
        policy.put("productionObservationEnabled", catalog.isProductionObservationEnabled());
        policy.put("productionObservationProducts", catalog.getProductionObservationProducts());
        policy.put("catalogEnabled", catalog.isEnabled());
        if (!catalog.isStaleRefreshEnabled()) {
            policy.put("hint", "自动重扫已关闭：来源只在被手动刷新时更新；新增的承载坐标/队列需一次"
                    + "带 QUEUE 的刷新或开启 stale-refresh 才会回填。");
        }
        return policy;
    }
}
