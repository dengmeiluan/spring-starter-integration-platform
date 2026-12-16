package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * locator category 三处口径一致门禁（2026-11-29）。
 *
 * <p>背景：OSS 资源扫描已跑通（{@code [OSS-SCAN] completed resources=1}），但
 * {@code reconcile} 恒 {@code INVALID_REQUEST}，生产日志堆栈落到
 * {@code copyLocatorSnapshot:673}。根因是「连接域 category」在三处各写一份：
 * resolver 的 {@code locatorCategoryOf} 已返回 {@code OBJECT_STORAGE}，
 * 而 catalog 的 {@code expectedLocatorCategory} 没有 OSS 分支（落 default 抛异常），
 * {@code LOCATOR_CATEGORIES} 白名单里也没有该值 —— 任一处漏掉，扫描结果都入不了库，
 * 且失败只体现为「request is invalid」，看不出漏在哪。
 *
 * <p>本类不猜某处写对，直接枚举全部产品值问结果：resolver 能给出 category 的产品，
 * catalog 必须返回同一个值，且该值必须被白名单收录。
 */
class LocatorCategoryWhitelistCoverageTest {

    private static Method declared(Class<?> owner, String name) {
        try {
            Method method = owner.getDeclaredMethod(name, InfrastructureProductType.class);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(owner.getSimpleName() + "." + name + " 不存在", failure);
        }
    }

    private static String resolverCategory(InfrastructureProductType product) {
        try {
            Method method = declared(
                    Class.forName("io.github.dengmeiluan.infra.catalog"
                            + ".InfrastructureResourceLocatorServiceImpl"),
                    "locatorCategoryOf");
            return (String) method.invoke(null, product);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(product + " 的 resolver 类目推导抛异常", failure);
        }
    }

    private static String catalogCategory(InfrastructureProductType product) {
        try {
            Method method = declared(InfrastructureResourceCatalogServiceImpl.class,
                    "expectedLocatorCategory");
            return (String) method.invoke(null, product);
        } catch (java.lang.reflect.InvocationTargetException wrapped) {
            // catalog 对不支持定位的产品抛 invalidRequest —— 语义即「无类目」，不是崩溃。
            return null;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(product + " 的 catalog 类目推导抛异常", failure);
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<String> whitelist() {
        try {
            Field field = InfrastructureResourceCatalogServiceImpl.class
                    .getDeclaredField("LOCATOR_CATEGORIES");
            field.setAccessible(true);
            return (Set<String>) field.get(null);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("LOCATOR_CATEGORIES 不可读", failure);
        }
    }

    @Test
    void resolverAndCatalogAgreeOnEveryProduct() {
        List<String> drift = new ArrayList<>();
        for (InfrastructureProductType product : InfrastructureProductType.values()) {
            String fromResolver = resolverCategory(product);
            String fromCatalog = catalogCategory(product);
            if (fromResolver == null && fromCatalog == null) {
                continue;
            }
            if (!fromResolver.equals(fromCatalog)) {
                drift.add(product + ": resolver=" + fromResolver + " catalog=" + fromCatalog);
            }
        }
        assertTrue(drift.isEmpty(),
                "连接域 category 两侧口径漂移（写入端与校验端不一致时扫描结果永不入库）：" + drift);
    }

    @Test
    void everyProducedCategoryPassesTheWhitelist() {
        Set<String> allowed = whitelist();
        assertNotNull(allowed);
        List<String> missing = new ArrayList<>();
        for (InfrastructureProductType product : InfrastructureProductType.values()) {
            String category = catalogCategory(product);
            if (category != null && !allowed.contains(category)) {
                missing.add(product + " -> " + category);
            }
        }
        assertTrue(missing.isEmpty(),
                "LOCATOR_CATEGORIES 未收录这些产品会产出的 category（copyLocatorSnapshot "
                        + "会恒 invalidRequest）：" + missing);
    }

    @Test
    void objectStorageIsExplicitlyMappedNotFallback() {
        // 显式钉住 OSS：它的漏配没有默认值兜底，会直接命中 default 抛异常。
        assertEquals("OBJECT_STORAGE", catalogCategory(InfrastructureProductType.OSS),
                "OSS 必须显式映射到 OBJECT_STORAGE，不能依赖 default");
        assertEquals("OBJECT_STORAGE", resolverCategory(InfrastructureProductType.OSS),
                "resolver 侧的 OSS 类目是写入端权威值");
        assertTrue(whitelist().contains("OBJECT_STORAGE"),
                "白名单必须收录 OBJECT_STORAGE，否则校验端仍拒收");
    }

    @Test
    void nonLocatableProductsStayAbsentOnBothSides() {
        // 两侧都「无类目」是合法状态（如 RDS/POLARDB 暂无 locator 反推），
        // 但必须是**同时**无：单边有值就是漂移，已在第一条门禁覆盖。
        for (InfrastructureProductType product : Arrays.asList(
                InfrastructureProductType.RDS, InfrastructureProductType.POLARDB)) {
            assertNull(resolverCategory(product), product + " resolver 不应产出类目");
            assertNull(catalogCategory(product), product + " catalog 不应产出类目");
        }
    }
}
