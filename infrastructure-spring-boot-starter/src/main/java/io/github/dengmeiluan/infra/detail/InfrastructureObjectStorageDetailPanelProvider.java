package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 对象存储（OSS / 云 COS）桶元信息面板（2026-11-29）。
 *
 * <p>此前 OSS 在注册表里没有 provider，抽屉点开是空面板（kind=null / sections=0）——
 * 六条 OSS 连接虽已产出 INSTANCE（桶）资源，却「有行、无内容」。这里补齐如实面板：
 * 桶名、端点、承载方式、对象级清册的真实边界。</p>
 *
 * <p><b>只读且不新造端点</b>：桶已经是资源行本身，端点来自解析期落库的
 * {@code endpointUrl} safeAttribute（有白名单约束）。对象级列举需要云 OpenAPI
 * （阿里云 OSS ListObjects / 腾讯 COS），当前未接入——面板如实说明这条边界，
 * 不编造对象数或容量。</p>
 *
 * <p>面板不放凭据/账号字段：值的可见性由 MCP 侧按 {@code McpCredentialPolicy} 裁剪，
 * 本面板不经手那道口径（与 Milvus/RabbitMQ provider 同一纪律）。</p>
 */
@Component
public class InfrastructureObjectStorageDetailPanelProvider implements ResourceDetailPanelProvider {

    private static final long TTL_SECONDS = 60;

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.OSS);
    }

    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        // 对象存储只有「桶」这一层进目录；对象级清册需云 OpenAPI（未接入）。
        return productType == InfrastructureProductType.OSS
                ? Collections.singleton(InfrastructureResourceType.INSTANCE)
                : Collections.<InfrastructureResourceType>emptySet();
    }

    @Override
    public InfrastructureResourcePanelVO buildPanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        if (target == null
                || target.getResourceType() != InfrastructureResourceType.INSTANCE) {
            throw new UnsupportedOperationException(
                    "OSS panels only cover bucket (INSTANCE) resources");
        }
        String bucket = target.getResourceName();
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "桶（Bucket）", textOrDash(bucket), "目录资源名即桶名",
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));

        // 端点来自解析期 safeAttribute（SafeResourceAttributeValidator 已白名单放行 endpointUrl）。
        String endpoint = null;
        if (source != null && source.getSafeAttributes() != null) {
            endpoint = source.getSafeAttributes().get("endpointUrl");
        }
        if (endpoint != null && !endpoint.trim().isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "端点地址", endpoint.trim(), "SDK/客户端访问该桶的 endpoint",
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }

        entries.add(new InfrastructureResourcePanelVO.Entry(
                "承载方式", "云对象存储（桶即实例层资源）", null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "对象级清册", "需云 OpenAPI（OSS ListObjects / COS），当前未接入", null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));

        InfrastructureResourcePanelVO.Section section = new InfrastructureResourcePanelVO.Section(
                "bucket", "桶元信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null,
                "桶由连接配置解析入库；对象数量/容量/生命周期等对象级元数据需要云 OpenAPI 只读权限，"
                        + "当前未接入，故不展示（不编造数值）。");
        return new InfrastructureResourcePanelVO(
                "OSS_BUCKET", System.currentTimeMillis(), TTL_SECONDS,
                Collections.singletonList(section));
    }

    private static String textOrDash(String value) {
        return value == null || value.trim().isEmpty() ? "-" : value.trim();
    }
}