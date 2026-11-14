package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;

import java.util.Set;
import java.util.function.Consumer;

public interface InfrastructureResourceScanner {
    Set<InfrastructureProductType> productTypes();

    InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes);

    /**
     * 声明该 scanner 对指定产品实际可扫描的资源类型集（能力声明）。
     * 返回 null 表示「未声明」——协调器将请求类型集原样透传，由 scan() 自身契约校验兜底。
     * 数据库族产品间能力有差异（MySQL 系无 SCHEMA，PG 系有），调用方（scheduler/手动刷新/
     * live 检索）统一发「最大请求」，协调器在唯一收口处与此能力集求交集后再调用 scan()。
     */
    default Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        return null;
    }

    default InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes,
            Consumer<InfrastructureScanProgress> progressObserver) {
        return scan(source, requestedResourceTypes);
    }

    InfrastructureVerificationResult verify(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerifyScope scope);

    default InfrastructureTableMetadataVO tableMetadata(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        throw new UnsupportedOperationException();
    }

    /** 1.0.5：KAFKA TOPIC 定义（describeConfigs 白名单 KV 文本）；不支持的产品抛异常。 */
    default InfrastructureResourceDefinitionVO topicConfigs(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        throw new UnsupportedOperationException();
    }

    /** 1.0.5：ES INDEX 定义（_mapping JSON 原文）；不支持的产品抛异常。 */
    default InfrastructureResourceDefinitionVO indexMapping(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        throw new UnsupportedOperationException();
    }

    /** 2026-09-01：KAFKA 消费组详情（state/成员/lag 只读快照）；不支持的产品抛异常。 */
    default InfrastructureResourceDefinitionVO consumerGroupDetails(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        throw new UnsupportedOperationException();
    }

    /** 2026-09-01：数据库视图定义（MySQL SHOW CREATE VIEW / PostgreSQL pg_get_viewdef）；不支持的产品抛异常。 */
    default InfrastructureResourceDefinitionVO viewDefinition(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        throw new UnsupportedOperationException();
    }
}
