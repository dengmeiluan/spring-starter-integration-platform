package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * SPI 守卫：starter 的 HTTP/WS 链路强依赖宿主安全适配点。缺失时宁可启动期失败，
 * 也不让端点运行期裸奔。仅在 infrastructure.enabled=true 时随自动配置注册。
 */
public class InfrastructureSpiGuard implements SmartInitializingSingleton, BeanFactoryAware {

    private BeanFactory beanFactory;

    @Override
    public void setBeanFactory(BeanFactory beanFactory) throws BeansException {
        this.beanFactory = beanFactory;
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (beanFactory.getBeanProvider(InfrastructureSecurityContext.class).getIfAvailable() == null) {
            throw new IllegalStateException(
                    "[Infrastructure] 缺少 SPI 实现 Bean：io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext。"
                    + "请宿主提供实现（见 README「宿主接入」），或置 infrastructure.enabled=false。");
        }
    }
}
