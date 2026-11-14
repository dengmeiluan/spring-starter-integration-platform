package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.configcenter.DefaultInfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 服务配置中心自动装配。
 *
 * <p>默认关闭：只有 {@code infrastructure.config-center.enabled=true} 才装配 service。
 * 只装配 service，<b>不</b>在这里 new controller——{@code InfrastructureAutoConfiguration} 上的
 * {@code @ComponentScan("io.github.dengmeiluan.infra")} 会自动收录 {@code @RestController}，
 * 手动再注册一个会得到两个冲突的请求映射。
 *
 * <p>bean 挂 {@code @ConditionalOnMissingBean}：宿主可替换实现（换成自己的配置后端），
 * starter 不锁死。
 */
@Configuration
@ConditionalOnProperty(prefix = "infrastructure.config-center", name = "enabled",
        havingValue = "true")
public class InfrastructureConfigCenterAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public InfrastructureConfigCenterService infrastructureConfigCenterService(
            InfrastructureModuleProperties moduleProperties,
            MseNacosGateway mseNacosGateway,
            NacosDataPlaneClient nacosDataPlaneClient) {
        return new DefaultInfrastructureConfigCenterService(
                moduleProperties.getConfigCenter(), moduleProperties,
                mseNacosGateway, nacosDataPlaneClient);
    }
}
