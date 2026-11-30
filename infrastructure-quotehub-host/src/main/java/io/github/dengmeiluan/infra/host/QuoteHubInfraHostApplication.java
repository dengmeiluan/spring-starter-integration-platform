package io.github.dengmeiluan.infra.host;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;
import org.springframework.web.socket.config.annotation.EnableWebSocket;

/**
 * QuoteHub 的 infrastructure 独立生产宿主。
 *
 * <p><b>为什么独立部署</b>：QuoteHub 主站目前把 starter 嵌在自己的进程里（共享 7788 端口、
 * 共享 Tomcat 线程池、后台扫描/巡检任务与业务请求抢资源）。本模块把「连接中心 + 资源目录 +
 * MCP + 全部 starter 定时任务」搬到独立进程：独立端口 {@code 7791}、独立日志文件、
 * nginx 按路径转发，主站后续可以移除该依赖而不影响用户入口。</p>
 *
 * <p><b>复用而不是另起一套身份</b>：JWT 验签（{@code JWT_SECRET}）、Redis 单点登录黑名单
 * （{@code quotehub:blacklist:&lt;jti&gt;}）、MySQL {@code sys_user/sys_role/sys_menu}
 * 权限全部指向 QuoteHub 现有基础设施，本服务不建自己的账号体系。放开一个用户 =
 * 在主站给角色授 {@code infra:*} 权限点，无需重登本服务的任何配置。</p>
 *
 * <p><b>为什么包名在 {@code io.github.dengmeiluan.infra} 下</b>：starter 自动配置带
 * {@code @ComponentScan("io.github.dengmeiluan.infra")}，本包的 {@code @Component} /
 * {@code @Configuration} 会被它一并扫到——重复注册同一类时 Spring 判定同名同类直接跳过，
 * 因此把宿主实现放在这个包下是安全且刻意的（换包反而要额外维护扫描范围）。</p>
 *
 * <ul>
 *   <li>{@code @EnableWebSocket}：starter 的 {@code /ws/infrastructure} 端点注册入口，
 *       本宿主是独立进程，没有其他模块替它开启。</li>
 *   <li>{@code @EnableScheduling}：连接中心/资源目录的扫描、快照刷新、审计清理等后台任务
 *       全部由本服务自己跑，不再依赖主站进程存活。</li>
 *   <li>{@code @EnableGlobalMethodSecurity}：starter 控制器用 {@code @PreAuthorize}
 *       做按钮级门禁（{@code infra:connection:view} 等）。</li>
 * </ul>
 */
@SpringBootApplication
@EnableWebSocket
@EnableScheduling
@EnableGlobalMethodSecurity(prePostEnabled = true)
public class QuoteHubInfraHostApplication {

    public static void main(String[] args) {
        SpringApplication.run(QuoteHubInfraHostApplication.class, args);
    }
}
