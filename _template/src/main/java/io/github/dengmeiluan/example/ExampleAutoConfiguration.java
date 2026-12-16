package io.github.dengmeiluan.example;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 模板自动配置。拷本目录后改包名、类名，并同步 AutoConfiguration.imports 的全限定名。
 *
 * <p>{@code @ConditionalOnMissingBean} 让宿主注册同类型 Bean 即可完整接管 ——
 * starter 的每个对外 Bean 都应带它，否则宿主无法替换实现。
 */
@AutoConfiguration
public class ExampleAutoConfiguration {

    /** 占位 Bean：替换成本 starter 真正要暴露的组件。 */
    @Bean
    @ConditionalOnMissingBean
    public ExampleService exampleService() {
        return new ExampleService();
    }

    /** 占位服务：替换成本 starter 的实际实现。 */
    public static class ExampleService {
        /** 供接入方冒烟验证 starter 是否装配成功。 */
        public String hello() {
            return "example-spring-boot-starter wired";
        }
    }
}
