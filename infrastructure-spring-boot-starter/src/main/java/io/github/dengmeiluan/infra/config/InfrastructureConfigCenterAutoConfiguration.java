package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.configcenter.DefaultInfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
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
 *
 * <p>主闸门对齐（2026-11-16，与 MCP 自动配置同因同修）：本配置依赖组件扫描装配的
 * {@code MseNacosGateway} / {@code NacosDataPlaneClient}。若 config-center 单独开门而
 * {@code infrastructure.enabled} 显式 false，核心未装配、这里却要注入它们——宿主启动
 * 直接失败。@ConditionalOnProperty 不可重复标注，用等值表达式锁双闸：总闸缺省 true
 * （与主自动配置 matchIfMissing 同语义）、功能闸缺省 false。
 *
 * <p>资源目录反查协作者（2026-11-22 配置→资源反查）：catalog mapper / 授权 policy /
 * 运行时 origin 用 ObjectProvider 可选注入——config-center 单独开门（资源目录未装配）
 * 时它们缺席，service 的反查按「不可达」诚实降级（accessible=false），启动不受影响。
 */
@Configuration
@ConditionalOnExpression("'${infrastructure.enabled:true}'.equals('true')"
        + " && '${infrastructure.config-center.enabled:false}'.equals('true')")
public class InfrastructureConfigCenterAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public InfrastructureConfigCenterService infrastructureConfigCenterService(
            InfrastructureModuleProperties moduleProperties,
            MseNacosGateway mseNacosGateway,
            NacosDataPlaneClient nacosDataPlaneClient,
            InfrastructureConfigPublishAuditService publishAuditService,
            ObjectProvider<InfrastructureResourceCatalogMapper> catalogMapperProvider,
            ObjectProvider<InfrastructureResourcePolicy> resourcePolicyProvider,
            ObjectProvider<InfrastructureCatalogRuntime> catalogRuntimeProvider,
            ObjectProvider<InfraSecurityAuditService> securityAuditServiceProvider,
            ObjectProvider<InfrastructureSecurityContext> securityContextProvider) {
        DefaultInfrastructureConfigCenterService service = new DefaultInfrastructureConfigCenterService(
                moduleProperties.getConfigCenter(), moduleProperties,
                mseNacosGateway, nacosDataPlaneClient, publishAuditService);
        service.setCatalogLookup(
                catalogMapperProvider.getIfAvailable(),
                resourcePolicyProvider.getIfAvailable(),
                catalogRuntimeProvider.getIfAvailable());
        service.setSecurityAuditService(securityAuditServiceProvider.getIfAvailable());
        service.setSecurityContext(securityContextProvider.getIfAvailable());
        return service;
    }
}
