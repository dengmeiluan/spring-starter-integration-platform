package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.common.Result;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.Map;

/**
 * MCP 运营面板的只读数据面：{@code GET /api/infrastructure/mcp/overview}。
 *
 * <p><b>为什么另起端点，而不是让外部 MCP 客户端自己 {@code tools/list}</b>：
 * 那需要先有一把能调 MCP 的 key，而「想确认 MCP 配置对不对」的人恰恰可能还没有——
 * 他要看的就是 key 清单本身。这道门禁因此走**宿主会话权限**（{@code infra:mcp:overview}），
 * 与浏览器里其它控制台页面同一套鉴权。
 *
 * <h3>为什么是「非构造型」（类级 @RequestMapping + @ResponseBody，不是 @RestController）</h3>
 * 构造型注解会被 {@code @ComponentScan("io.github.dengmeiluan.infra")} **无条件**收录，
 * 绕过 {@code @ConditionalOnProperty(infrastructure.mcp.enabled)}：
 * 于是 {@code mcp.enabled=false} 的宿主里这个 bean 仍被创建，而它依赖的
 * {@code McpProperties} 只在开关打开时才注册 → 启动直接失败。
 * 这正是 {@link McpController} 当年踩过的同一个坑（实测 19 个既有测试上下文红），
 * 也是本仓已固化的规矩：**门禁 bean 用非构造型 + gated @Bean**。
 * Spring MVC 仍会依据类级 @RequestMapping 把它识别成 handler，请求映射与 JSON 序列化不变。
 *
 * <p>安全口径（三条，缺一条面板就是新的泄漏面）：
 * <ol>
 *   <li>返回体**永不含 token**，只给 {@code tokenConfigured}；</li>
 *   <li>{@code Cache-Control: no-store}——配置视图不该留在任何中间缓存里；</li>
 *   <li>独立只读权限串 {@code infra:mcp:overview}：看 MCP 配置面 ≠ 能用 MCP 写。</li>
 * </ol>
 */
@RequestMapping("/api/infrastructure/mcp")
@ResponseBody
public class McpAdminController {

    /** 独立的只读权限串：看 MCP 配置面 ≠ 能用 MCP 写。 */
    static final String OVERVIEW_PERMISSION = "infra:mcp:overview";

    private final McpProperties properties;
    private final McpToolRegistry registry;

    public McpAdminController(McpProperties properties, McpToolRegistry registry) {
        this.properties = properties;
        this.registry = registry;
    }

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('" + OVERVIEW_PERMISSION + "')")
    public ResponseEntity<Result<Map<String, Object>>> overview() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.ok(McpAdminOverview.of(
                        properties, registry, properties.getPath(), currentAuthorities())));
    }

    /**
     * 当前调用者的权限串（即 {@code @PreAuthorize} 检查的那一撮）。
     *
     * <p>取 Spring Security 的 authorities 而不是宿主 SPI 的 permissions：
     * 门禁就是按 authorities 判的，报「你有什么」必须与「拦不拦你」同源，
     * 否则矩阵会出现「显示有权限但按钮 403」这种更糟的错。
     */
    private static java.util.Collection<String> currentAuthorities() {
        org.springframework.security.core.Authentication authentication =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getAuthorities() == null) {
            return java.util.Collections.emptyList();
        }
        java.util.List<String> granted = new java.util.ArrayList<String>();
        for (org.springframework.security.core.GrantedAuthority authority : authentication.getAuthorities()) {
            granted.add(authority.getAuthority());
        }
        return granted;
    }
}
