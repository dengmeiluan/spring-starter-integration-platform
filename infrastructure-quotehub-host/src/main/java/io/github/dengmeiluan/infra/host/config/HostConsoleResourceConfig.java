package io.github.dengmeiluan.infra.host.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 统一入口别名：控制台静态资源同时挂到 {@code /console/**}。
 *
 * <p>物理产物仍打在 {@code classpath:/static/infrastructure-console/}（starter 构建约定不变），
 * 对外唯一入口是 {@code https://host/quotehub/infra/console/index.html}（兼容 {@code /console} 与 {@code /console/}）。</p>
 */
@Configuration
public class HostConsoleResourceConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/console/**")
                .addResourceLocations("classpath:/static/infrastructure-console/");
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/console").setViewName("redirect:/console/");
        registry.addViewController("/console/").setViewName("forward:/console/index.html");
    }
}
