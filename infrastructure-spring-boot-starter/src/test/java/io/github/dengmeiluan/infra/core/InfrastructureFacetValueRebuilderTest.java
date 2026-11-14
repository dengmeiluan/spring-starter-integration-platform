package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * facet 值域重算的纯逻辑契约。
 * 注：简报参考实现用了 {@code List.of(...)}（Java 9），本模块为 Java 8 starter，
 * 已按全局约束替换为 {@code Arrays.asList(...)}，断言语义不变。
 */
class InfrastructureFacetValueRebuilderTest {

    @Test
    void everyQueryDimensionHasAFacetDimension() {
        // 维度白名单必须覆盖 InfrastructureConnectionQuery 上所有可筛维度，
        // 否则命令面板会出现「这个条件筛得了但搜不到」的不对称。
        // exportFormats 是唯一的刻意例外（导出格式不是浏览属性，理由见类注释）。
        assertEquals(
                Arrays.asList("environment", "providerType", "productType", "category",
                        "architectureType", "accessMode", "parseStatus", "connectivityStatus",
                        "credentialStatus", "healthState",
                        "region", "instance", "namespace", "group"),
                InfrastructureFacetValueRebuilder.DIMENSIONS);
    }

    @Test
    void exportFormatsIsDeliberatelyExcluded() {
        // 守卫这个取舍本身：后人看到「15 个可筛维度只物化 14 个」时，
        // 该先撞上这条测试和它的理由，而不是顺手补齐。
        assertTrue(!InfrastructureFacetValueRebuilder.DIMENSIONS.contains("exportFormat")
                        && !InfrastructureFacetValueRebuilder.DIMENSIONS.contains("exportFormats"),
                "导出格式是导出动作发生时的能力，不是浏览连接时的属性；"
                        + "把 ZIP/ENV 放进 suggest 候选只是噪音");
    }

    @Test
    void parseStatusLabelsMatchWhatTheListColumnAlreadyShows() {
        // 逐字对齐前端 connectionsView.ts 的 STATUS_LABELS：用户敲的是他看到的词。
        assertEquals("解析完成", InfrastructureFacetValueRebuilder.labelOf("parseStatus", "SUCCESS"));
        assertEquals("仅元数据", InfrastructureFacetValueRebuilder.labelOf("parseStatus", "METADATA_ONLY"));
        assertEquals("配置需处理", InfrastructureFacetValueRebuilder.labelOf("parseStatus", "ERROR"));
        assertEquals("尚未识别", InfrastructureFacetValueRebuilder.labelOf("parseStatus", "UNKNOWN"));
    }

    @Test
    void credentialStatusCoversEveryPermissionProofStatus() {
        // credentialStatus 的原值就是 permissionProofStatus，取值域 = PermissionProofFact
        // 的四个常量。少一个就是那个值搜不到。
        assertEquals("权限未验证",
                InfrastructureFacetValueRebuilder.labelOf("credentialStatus", "UNPROVEN"));
        assertEquals("已验证只读",
                InfrastructureFacetValueRebuilder.labelOf("credentialStatus", "PROVEN_OBSERVE_ONLY"));
        assertEquals("已验证可写",
                InfrastructureFacetValueRebuilder.labelOf("credentialStatus", "PROVEN_READ_WRITE"));
        assertEquals("权限无法验证",
                InfrastructureFacetValueRebuilder.labelOf("credentialStatus", "UNVERIFIABLE"));
    }

    @Test
    void sameCodeInDifferentDimensionsGetsItsOwnLabel() {
        // UNKNOWN 在 parseStatus 与 healthState 下含义不同，标签表按维度隔离，
        // 不得互相污染。
        assertEquals("尚未识别", InfrastructureFacetValueRebuilder.labelOf("parseStatus", "UNKNOWN"));
        assertEquals("未验证", InfrastructureFacetValueRebuilder.labelOf("healthState", "UNKNOWN"));
    }

    @Test
    void regionAndInstanceAreFreeValuesThatFallBackToTheRawValue() {
        // 地域与实例名是来源侧自由值，没有可枚举的取值域——不造标签表，回落原值。
        assertEquals("cn-shanghai",
                InfrastructureFacetValueRebuilder.labelOf("region", "cn-shanghai"));
        assertEquals("mse-prod-01",
                InfrastructureFacetValueRebuilder.labelOf("instance", "mse-prod-01"));
    }

    @Test
    void environmentValuesCarryChineseLabels() {
        assertEquals("生产", InfrastructureFacetValueRebuilder.labelOf("environment", "prod"));
        assertEquals("生产", InfrastructureFacetValueRebuilder.labelOf("environment", "prd"));
        assertEquals("开发", InfrastructureFacetValueRebuilder.labelOf("environment", "dev"));
    }

    @Test
    void healthStateValuesCarryChineseLabels() {
        assertEquals("正常", InfrastructureFacetValueRebuilder.labelOf("healthState", "HEALTHY"));
        assertEquals("有损", InfrastructureFacetValueRebuilder.labelOf("healthState", "DEGRADED"));
        assertEquals("不可用", InfrastructureFacetValueRebuilder.labelOf("healthState", "BLOCKED"));
        assertEquals("未验证", InfrastructureFacetValueRebuilder.labelOf("healthState", "UNKNOWN"));
    }

    @Test
    void unlabelledValueFallsBackToRawValueRatherThanNull() {
        // 命名空间、Group 这类自由值没有标签表，label 必须回落原值，
        // 否则 suggest 会出现空白候选项。
        assertEquals("prod-ns-01", InfrastructureFacetValueRebuilder.labelOf("namespace", "prod-ns-01"));
    }

    @Test
    void facetValueCarriesShareForRelativeBarRendering() {
        InfrastructureFacetValue value = new InfrastructureFacetValue();
        value.setCount(42L);
        assertTrue(value.share(248L) > 0.16 && value.share(248L) < 0.18);
        assertEquals(0.0, value.share(0L));
    }

    @Test
    void nullDimensionOrValueDegradesInsteadOfThrowing() {
        // labelOf 在重算路径上对每条记录每个维度调用，任一 null 抛异常会让整次
        // 快照发布回滚——降级返回而非抛异常。
        assertEquals(null, InfrastructureFacetValueRebuilder.labelOf("environment", null));
        assertEquals("prod", InfrastructureFacetValueRebuilder.labelOf(null, "prod"));
        assertEquals("   ", InfrastructureFacetValueRebuilder.labelOf("environment", "   "));
    }

    @Test
    void dimensionsAreImmutableSoCallersCannotCorruptTheWhitelist() {
        List<String> dimensions = InfrastructureFacetValueRebuilder.DIMENSIONS;
        try {
            dimensions.add("bogus");
            org.junit.jupiter.api.Assertions.fail("DIMENSIONS 必须不可变");
        } catch (UnsupportedOperationException expected) {
            // 预期
        }
    }
}
