package io.github.dengmeiluan.infra.catalog;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

public class InfrastructureResourceKeyFactory {
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final InfrastructureResourceIdentityValidator identityValidator;

    public InfrastructureResourceKeyFactory() {
        this(new InfrastructureResourceIdentityValidator());
    }

    InfrastructureResourceKeyFactory(InfrastructureResourceIdentityValidator identityValidator) {
        this.identityValidator = identityValidator;
    }

    public String sourceKey(InfrastructureSource source) {
        identityValidator.validateSource(source);
        List<String> components = new ArrayList<>();
        components.add("source-v1");
        components.add(canonical(source.getProviderType().name()));
        switch (source.getProviderType()) {
            case ALIYUN:
            case TENCENT:
                // 2026-11-30：腾讯云与阿里云同形态（region × product × instanceId），
                // provider 分量已在 source-v1 头部区分，键空间不重叠。
                components.add(canonical(source.getRegionId()));
                components.add(canonical(source.getProductType().name()));
                components.add(canonical(source.getInstanceId()));
                break;
            case NACOS:
                components.add(canonical(source.getRegionId()));
                components.add(canonical(source.getInstanceId()));
                components.add(canonical(source.getNamespaceId()));
                components.add(canonical(source.getGroup()));
                components.add(canonical(source.getDataId()));
                break;
            case SELF_HOSTED:
                components.add(canonical(source.getClusterAlias()));
                break;
            default:
                throw invalidRequest();
        }
        return sha256(components);
    }

    /**
     * NACOS 连接的 canonical source key（2.0.53 第八轮补）。
     *
     * <p>组件序列与 {@link #sourceKey(InfrastructureSource)} 的 NACOS 分支逐字一致
     * （source-v1 / NACOS / region / instance / namespace / group / dataId）——
     * 供快照发布路径在还没有 {@link InfrastructureSource} 对象时复用同一算法。
     * 此前快照记录写入的是连接解析器自己的旧摘要（无 source-v1 域、无 provider 分量、
     * 规范化不同），与扫描侧键空间零交集，连接→资源计数投影 JOIN 恒空
     * （298 条连接 resourceCount 全 null 的实测根因）。connectionId 的旧摘要
     * 保持不动：连接身份不能因键统一而漂移。</p>
     */
    public String nacosConnectionSourceKey(String regionId,
                                           String instanceId,
                                           String namespaceId,
                                           String group,
                                           String dataId) {
        List<String> components = new ArrayList<>();
        components.add("source-v1");
        components.add(canonical(InfrastructureProviderType.NACOS.name()));
        components.add(canonical(nullable(regionId)));
        components.add(canonical(nullable(instanceId)));
        components.add(canonical(nullable(namespaceId)));
        components.add(canonical(nullable(group)));
        components.add(canonical(nullable(dataId)));
        return sha256(components);
    }

    private static String nullable(String value) {
        return value == null ? "" : value;
    }

    public String resourceKey(
            InfrastructureSource source, ScannedInfrastructureResource resource) {
        identityValidator.validateSource(source);
        identityValidator.validateResource(resource);
        List<String> components = new ArrayList<>();
        components.add("resource-v1");
        components.add(sourceKey(source));
        components.add(canonical(resource.getResourceType().name()));
        components.add(freeForm(resource.getParentPath()));
        components.add(freeForm(resource.getResourceName()));
        return sha256(components);
    }

    public String logicalFamilyKey(
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            String parentPath,
            String logicalResourceName) {
        identityValidator.validateLogicalIdentity(
                productType, resourceType, parentPath, logicalResourceName);
        List<String> components = new ArrayList<>();
        components.add("logical-family-v1");
        // 2.0.51：族键的 product 维度取逻辑兼容类而非原始 productType——同一物理
        // 实例可被不同配置分别声明为 MYSQL 与 POLARDB_MYSQL（endpoint 相同），
        // 按原始产品裂键会把同库同表拆成多个逻辑族。productType 参数仍参与
        // validateLogicalIdentity 的合法性校验。
        components.add(productType.logicalCompatibilityClass());
        components.add(canonical(resourceType.name()));
        components.add(freeForm(parentPath));
        components.add(freeForm(logicalResourceName));
        return sha256(components);
    }

    private static String sha256(List<String> components) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String component : components) {
                byte[] bytes = component.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                digest.update(bytes);
            }
            byte[] value = digest.digest();
            char[] result = new char[value.length * 2];
            for (int index = 0; index < value.length; index++) {
                int current = value[index] & 0xff;
                result[index * 2] = HEX[current >>> 4];
                result[index * 2 + 1] = HEX[current & 0x0f];
            }
            return new String(result);
        } catch (NoSuchAlgorithmException exception) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INTERNAL_ERROR);
        }
    }

    private static String canonical(String value) {
        return InfrastructureResourceIdentityValidator.canonical(value);
    }

    private static String freeForm(String value) {
        return value == null ? "" : InfrastructureResourceIdentityValidator.normalize(value);
    }

    private static InfrastructureCatalogException invalidRequest() {
        return new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }
}
