package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.core.InfrastructureUserRecentService;
import io.github.dengmeiluan.infra.entity.InfrastructureUserRecent;
import io.github.dengmeiluan.infra.vo.InfrastructureUserRecentVO;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Plan2-C3：命令面板「最近使用」的 HTTP 面。Plan 1（Task 9）就绪的
 * {@link InfrastructureUserRecentService} 此前没有控制器消费——空态的
 * 「最近使用」区块一直无数据可取。
 *
 * <p>record 是火后即忘的副作用埋点：{@code service.record} 刻意吞掉一切异常
 * （服务类头注释的裁定），这里只透传布尔结果，失败不阻断主操作。</p>
 */
@RestController
@RequestMapping("/api/infrastructure/recents")
public class InfrastructureUserRecentController {

    /**
     * 2026-11-23 全栈审计：本控制器是全仓唯一漏权限注解的 web 面。
     * 「最近使用」跨连接/资源两类对象，任一读权限即可；写回同样要求读权限
     * （没有读权限的会话没有可记录的合法对象面）。
     */
    private static final String READ_ANY =
            "hasAnyAuthority('infra:connection:view','infra:resource-locator:view')";

    private final InfrastructureUserRecentService recentService;

    public InfrastructureUserRecentController(InfrastructureUserRecentService recentService) {
        this.recentService = recentService;
    }

    /** 当前用户的最近使用（服务侧已按 last_used_at/use_count 排序、截 RECENT_LIMIT）。 */
    @GetMapping
    @PreAuthorize(READ_ANY)
    public ResponseEntity<Result<List<InfrastructureUserRecentVO>>> list() {
        List<InfrastructureUserRecentVO> rows = new ArrayList<InfrastructureUserRecentVO>();
        for (InfrastructureUserRecent row : recentService.listRecent()) {
            rows.add(new InfrastructureUserRecentVO(
                    row.getObjectType(),
                    row.getObjectKey(),
                    row.getLastUsedAt() == null ? null : row.getLastUsedAt().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                    row.getUseCount()));
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .body(Result.ok(rows));
    }

    /** 记录一次取用；未登记类型/空 key 返回 false（不抛错，不阻断主操作）。 */
    @PostMapping("/{objectType}/{objectKey}")
    @PreAuthorize(READ_ANY)
    public ResponseEntity<Result<Boolean>> record(
            @PathVariable("objectType") String objectType,
            @PathVariable("objectKey") String objectKey) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .body(Result.ok(recentService.record(objectType, objectKey)));
    }
}
