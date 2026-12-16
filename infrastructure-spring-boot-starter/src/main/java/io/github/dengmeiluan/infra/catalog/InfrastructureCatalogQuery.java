package io.github.dengmeiluan.infra.catalog;

import lombok.Builder;
import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 物理表目录查询参数（catalog mapper 读路径）。
 *
 * <p>2.0.0 起仅承载两类参数：{@code catalogOrigin}（读写分区键）与
 * {@code allowedCatalogLocations}（权限 location 白名单，TrustedLocationFilter 消费）。
 * 检索过滤（keyword/matchMode/环境/产品/资源类型/结构状态/父路径/分页）由投影表
 * Router whereSql 承载（消费 NormalizedQuery 而非本类），历史字段已随物理表检索
 * 退役删除；selectAuthorizedIdentities 随 2.0.0 权限下推重构（EXISTS 半连接）退役，
 * 消费方仅剩 selectLatestSeenAt 链。</p>
 */
@Value
public class InfrastructureCatalogQuery {

    InfrastructureCatalogOrigin catalogOrigin;
    List<InfrastructureAllowedLocation> allowedCatalogLocations;

    @Builder
    public InfrastructureCatalogQuery(
            InfrastructureCatalogOrigin catalogOrigin,
            List<InfrastructureAllowedLocation> allowedCatalogLocations) {
        this.catalogOrigin = catalogOrigin;
        this.allowedCatalogLocations = immutableCopy(allowedCatalogLocations);
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return values == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(values));
    }
}
