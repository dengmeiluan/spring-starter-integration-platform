package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 命令面板跨对象搜索端点（Task 8b）。
 *
 * <h3>为什么是独立控制器</h3>
 * <p>本端点横跨连接 / 资源 / 平台链接三类对象，**不属于**任何一个既有控制器的域。
 * 挂进 {@code /connections} 或 {@code /resource-locator} 会让下一个人顺手给它套上
 * 那个控制器的单一权限——而那正是 Task 7 记过的失效模式（简报把两个控制器的权限
 * 坐标混在一起，照做会让只有资源定位权限的用户枚举连接维度分布）。独立落位使
 * 「这里必须是权限的或」在代码形态上就成立，不依赖后人记得。</p>
 *
 * <h3>门禁是「或」，裁剪在服务层</h3>
 * <p>{@code @PreAuthorize} 只负责挡住权限皆无的调用者；**真正的授权发生在
 * {@code InfrastructureUnifiedSearchQueryService}**，它按调用者权限串裁出可检索的
 * object_type 白名单并下推进 SQL（2026-11-21 波7 补第三个或分支
 * {@code infra:config:view}：CONFIG 分区走活桥只在服务层取目录坐标，同理
 * 单挂配置权不应放行连接/平台链接维度——白名单裁剪兜住）。
 * 单挂 {@code infra:connection:view} 会让只有该权限的用户搜到平台链接；
 * 单挂 {@code infra:resource-locator:view} 则反过来泄露连接清单。
 * 用 {@code and} 也不对——那会把只有一类权限的用户整个挡在门外，
 * 而他本就有权搜自己那一类。</p>
 *
 * <p>{@code no-store}：候选里含连接标识与健康状态，与本模块其余读端点同款，不进缓存。</p>
 */
@RestController
@RequestMapping("/api/infrastructure/search")
public class InfrastructureUnifiedSearchController {

    private final InfrastructureUnifiedSearchQueryService queryService;

    public InfrastructureUnifiedSearchController(
            InfrastructureUnifiedSearchQueryService queryService) {
        this.queryService = queryService;
    }

    /**
     * 跨对象搜索。
     *
     * @param keyword 用户原始输入；空白/超长/含控制字符返回空分组而非报错
     * @param limit   条目总数上限，服务层收敛到 [1, 20]
     */
    @GetMapping
    // 2026-11-21 波7 K9：补第三权 infra:config:view——CONFIG 活桥上线，config-only 用户同权放行。
    // 2026-11-21 波8 R166 兵蚁 P1-1：补第四权 infra:mcp:overview——searchableObjectTypes
    // 扩出 MCP_TOOL/MCP_KEY 两组（infra:mcp:overview 门），MCP-only 用户被挡在门外搜不到
    // 自己有全权看的工具/密钥，与 K9 判例同款同步（方向是少放不是泄漏，fail-closed）。
    @PreAuthorize("hasAuthority('infra:connection:view')"
            + " or hasAuthority('infra:config:view')"
            + " or hasAuthority('infra:resource-locator:view')"
            + " or hasAuthority('infra:mcp:overview')")
    public ResponseEntity<Result<List<InfrastructureUnifiedSearchGroupVO>>> search(
            @RequestParam("q") String keyword,
            @RequestParam(value = "limit", required = false, defaultValue = "8") int limit) {
        return noStore(Result.ok(queryService.search(keyword, limit)));
    }

    private <T> ResponseEntity<Result<T>> noStore(Result<T> body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .body(body);
    }
}
