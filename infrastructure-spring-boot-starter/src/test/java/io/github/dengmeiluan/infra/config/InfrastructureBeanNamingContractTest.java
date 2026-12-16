package io.github.dengmeiluan.infra.config;

import org.junit.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.annotation.AnnotationBeanNameGenerator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 宿主冲突最小化守卫：starter 经 {@code @ComponentScan("io.github.dengmeiluan.infra")} 与
 * 自动配置注册的一切 bean，其 bean 名必须带 infra 标记。
 *
 * <p>为什么用类路径扫描而不是起完整上下文：bean 名由 {@link AnnotationBeanNameGenerator}
 * 从注解值或类名推导，扫描得到的 {@code AnnotatedBeanDefinition} 就是装配时用的那套定义
 * ——不需要数据库、SPI stub 或网络即可全量断言。未来有人加回裸名组件
 * （如 {@code kafkaResourceScanner}），本测试直接红。
 *
 * <p>只断言主类路径（target/classes）的类：测试树里的 fixture 不参与宿主装配，
 * 不在守卫范围（按 CodeSource 位置区分，避免测试桩误报）。
 */
public class InfrastructureBeanNamingContractTest {

    private static final String BASE_PACKAGE = "io.github.dengmeiluan.infra";

    /** 扫描到的主类路径 stereotype 组件（含 @Configuration / @RestController 等元注解形态）→ bean 名。 */
    private static Map<String, Class<?>> scanMainPathBeanNames() throws Exception {
        ClassPathScanningCandidateComponentProvider provider =
                new ClassPathScanningCandidateComponentProvider(false);
        provider.addIncludeFilter(new AnnotationTypeFilter(Component.class));
        Set<BeanDefinition> candidates = provider.findCandidateComponents(BASE_PACKAGE);
        assertFalse("组件扫描应有产出：空集说明扫描本身失效，本守卫失明", candidates.isEmpty());

        DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
        Map<String, Class<?>> names = new LinkedHashMap<>();
        for (BeanDefinition bd : candidates) {
            Class<?> clazz = Class.forName(bd.getBeanClassName());
            String location = clazz.getProtectionDomain().getCodeSource().getLocation().toString();
            if (location.contains("test-classes")) {
                continue;
            }
            names.put(AnnotationBeanNameGenerator.INSTANCE.generateBeanName(bd, beanFactory), clazz);
        }
        assertFalse("主类路径应有组件：只有测试桩说明过滤写反了", names.isEmpty());
        return names;
    }

    @Test
    public void everyScannedComponentHasInfraMarkedBeanName() throws Exception {
        List<String> offenders = new ArrayList<>();
        for (Map.Entry<String, Class<?>> e : scanMainPathBeanNames().entrySet()) {
            if (!e.getKey().toLowerCase().contains("infra")) {
                offenders.add(e.getKey() + " (" + e.getValue().getName() + ")");
            }
        }
        assertTrue("以下组件的默认 bean 名没有 infra 标记，宿主同名冲突面暴露:\n"
                + String.join("\n", offenders), offenders.isEmpty());
    }

    @Test
    public void everyBeanMethodHasInfraMarkedName() throws Exception {
        List<String> offenders = new ArrayList<>();
        for (Class<?> clazz : scanMainPathBeanNames().values()) {
            for (Method method : clazz.getDeclaredMethods()) {
                Bean bean = method.getAnnotation(Bean.class);
                if (bean == null) {
                    continue;
                }
                String name = bean.name().length > 0 ? bean.name()[0]
                        : (bean.value().length > 0 ? bean.value()[0] : method.getName());
                if (!name.toLowerCase().contains("infra")) {
                    offenders.add(clazz.getSimpleName() + "#" + name);
                }
            }
        }
        assertTrue("以下 @Bean 方法名没有 infra 标记（宿主按名引用/同名覆盖冲突面）:\n"
                + String.join("\n", offenders), offenders.isEmpty());
    }
}
