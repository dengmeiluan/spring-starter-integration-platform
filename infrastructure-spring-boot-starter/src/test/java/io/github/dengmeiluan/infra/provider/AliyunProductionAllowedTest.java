package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 云盘点的生产准入口径门禁（2026-11-28，线上实测）。
 *
 * <p>线上现象：生产凭据配好、`cloud-api` 调用成功、`aliyun-sources` 三条也登记了，
 * 但调度日志只有 `NACOS-DISCOVERY`、没有任何 ALIYUN 行——云来源永远发现不到。</p>
 *
 * <p>根因：{@code InfrastructureAliyunCloudInventoryProvider.productionAllowed} 只认
 * `production-enabled` + `production-products`（默认仅 RDS/POLARDB），**不看
 * `production-observation-*` 白名单**；而调度器与 {@link InfrastructureResourcePolicy}
 * 用的是 observation 口径（默认开、含 ROCKETMQ/RABBITMQ/KAFKA）。两边判据不一致。</p>
 */
class AliyunProductionAllowedTest {

    private static InfrastructureModuleProperties.ResourceCatalog catalog(
            boolean observationEnabled, String[] observationProducts,
            boolean productionEnabled, String[] productionProducts) {
        InfrastructureModuleProperties.ResourceCatalog catalog =
                new InfrastructureModuleProperties.ResourceCatalog();
        catalog.setProductionObservationEnabled(observationEnabled);
        catalog.setProductionObservationProducts(observationProducts == null
                ? Collections.<String>emptyList() : Arrays.asList(observationProducts));
        catalog.setProductionEnabled(productionEnabled);
        catalog.setProductionProducts(productionProducts == null
                ? Collections.<String>emptyList() : Arrays.asList(productionProducts));
        return catalog;
    }

    @Test
    void observationWhitelistAloneAdmitsProduction() {
        InfrastructureModuleProperties.ResourceCatalog c = catalog(
                true, new String[]{"ROCKETMQ", "RABBITMQ", "KAFKA"},
                false, new String[]{"RDS", "POLARDB"});
        assertTrue(InfrastructureAliyunCloudInventoryProvider.productionAllowed(
                        c, "prod", InfrastructureProductType.ROCKETMQ),
                "observation 白名单命中就必须放行——这是线上配置的真实形态");
        assertTrue(InfrastructureAliyunCloudInventoryProvider.productionAllowed(
                c, "prod", InfrastructureProductType.RABBITMQ));
    }

    @Test
    void productOutsideBothWhitelistsIsRejected() {
        InfrastructureModuleProperties.ResourceCatalog c = catalog(
                true, new String[]{"ROCKETMQ"}, false, new String[]{"RDS"});
        assertFalse(InfrastructureAliyunCloudInventoryProvider.productionAllowed(
                c, "prod", InfrastructureProductType.MILVUS));
    }

    @Test
    void legacyProductionWhitelistStillWorks() {
        InfrastructureModuleProperties.ResourceCatalog c = catalog(
                false, null, true, new String[]{"RDS"});
        assertTrue(InfrastructureAliyunCloudInventoryProvider.productionAllowed(
                c, "prod", InfrastructureProductType.RDS));
        assertFalse(InfrastructureAliyunCloudInventoryProvider.productionAllowed(
                c, "prod", InfrastructureProductType.ROCKETMQ));
    }

    @Test
    void nonProductionEnvironmentsAreAlwaysAllowed() {
        InfrastructureModuleProperties.ResourceCatalog c = catalog(false, null, false, null);
        for (String env : new String[]{"qa", "uat", "dev"}) {
            assertTrue(InfrastructureAliyunCloudInventoryProvider.productionAllowed(
                    c, env, InfrastructureProductType.ROCKETMQ),
                    env + " 不受生产白名单约束");
        }
    }
}
