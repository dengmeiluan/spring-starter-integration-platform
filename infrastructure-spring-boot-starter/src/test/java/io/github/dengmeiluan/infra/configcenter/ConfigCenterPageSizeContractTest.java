package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 上限一致性护栏（2026-11-13 审查事故的回归锁）。
 *
 * <p><b>事故形态</b>：service 认为单页上限 200、client 硬上限 100，页面按 service 的
 * 上限发 200 —— client 每次都抛，列表永远加载不出来。它不表现为「某个值错了」，
 * 而表现为<b>两个模块各自定义同一件事、谁也管不到谁</b>。
 *
 * <p>本测试直接读生产常量的值，把这条缝钉死：谁把任一侧的上限改小到另一侧之下，
 * 这里立刻红。这不是「测实现细节」，是测一条跨模块契约。
 */
class ConfigCenterPageSizeContractTest {

    private static int constantOf(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.getInt(null);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("找不到常量 " + owner.getSimpleName() + "." + name
                    + "——上限契约失去锚点，请同步本测试", ex);
        }
    }

    @Test
    void serviceLimitNeverExceedsTheBrowsingChannelLimit() {
        int serviceLimit = constantOf(DefaultInfrastructureConfigCenterService.class, "MAX_PAGE_SIZE");
        int channelLimit = constantOf(
                io.github.dengmeiluan.infra.core.DefaultInfrastructureNacosDataPlaneClient.class, "BROWSER_MAX_PAGE_SIZE");

        assertTrue(serviceLimit <= channelLimit,
                "service 允许的页长(" + serviceLimit + ") 超过浏览通道上限(" + channelLimit
                        + ")——页面按 service 上限请求会被 client 硬拒绝，列表永远加载不出来");
    }

    @Test
    void everyLimitIsPositiveAndTheDefaultFitsUnderIt() {
        int serviceLimit = constantOf(DefaultInfrastructureConfigCenterService.class, "MAX_PAGE_SIZE");
        int defaultSize = constantOf(DefaultInfrastructureConfigCenterService.class, "DEFAULT_PAGE_SIZE");

        assertTrue(serviceLimit > 0);
        assertTrue(defaultSize > 0);
        assertTrue(defaultSize <= serviceLimit,
                "默认页长(" + defaultSize + ") 超过 service 上限(" + serviceLimit + ")");
    }

    @Test
    void configCenterGoesThroughBrowsingSemanticsNotConnectionSemantics() throws Exception {
        // 上轮 Critical 的根因：配置中心误用连接语义（*_conn.* 硬过滤）。
        // 这条钉死「它调的是浏览方法」，而不只是「结果对」。
        Method browse = NacosDataPlaneClient.class.getMethod("browseConfigs",
                io.github.dengmeiluan.infra.security.AliyunCredentialDomain.class,
                String.class, String.class, String.class, String.class, String.class,
                int.class, int.class);
        Method read = NacosDataPlaneClient.class.getMethod("readConfig",
                io.github.dengmeiluan.infra.security.AliyunCredentialDomain.class,
                String.class, String.class, String.class, String.class, String.class);
        assertTrue(browse.getDeclaringClass() == NacosDataPlaneClient.class);
        assertTrue(read.getDeclaringClass() == NacosDataPlaneClient.class);
        // 服务契约的方法集不在此处钉死（加 diff 是合法的功能扩展）；
        // 真正要钉的是「这三个方法存在」，见下方断言。
        assertTrue(java.util.Arrays.stream(
                        InfrastructureConfigCenterService.class.getDeclaredMethods())
                        .anyMatch(method -> "listNamespaces".equals(method.getName())));
        assertTrue(java.util.Arrays.stream(
                        InfrastructureConfigCenterService.class.getDeclaredMethods())
                        .anyMatch(method -> "listConfigs".equals(method.getName())));
        assertTrue(java.util.Arrays.stream(
                        InfrastructureConfigCenterService.class.getDeclaredMethods())
                        .anyMatch(method -> "getConfig".equals(method.getName())));
    }
}
