package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureSessionVO;
import io.github.dengmeiluan.infra.common.Result;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/**
 * 2.0.51 会话权限自省端点：console 按钮级门禁（如「刷新来源」仅超管可见）
 * 的唯一数据源。permissions 从宿主 SPI（InfrastructureSecurityContext）取，
 * 过滤 infra: 前缀并排序，宿主其余权限面不外泄。
 *
 * <p>守卫取两个 view 权限的或：console 双页任一可见即允许自省——按钮级裁决
 * 本身不含权限提升面（真正的动作端点各自收紧）。</p>
 */
@RestController
@RequestMapping("/api/infrastructure/session")
public class InfrastructureSessionController {

    private static final String INFRA_PERMISSION_PREFIX = "infra:";

    private final InfrastructureSecurityContext securityContext;

    @Autowired
    public InfrastructureSessionController(InfrastructureSecurityContext securityContext) {
        this.securityContext = securityContext;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('infra:connection:view') or hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<InfrastructureSessionVO>> session() {
        InfraUser user = securityContext.currentUser();
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .cacheControl(CacheControl.noStore())
                    .body(Result.fail(401, "请先登录"));
        }
        List<String> permissions = new ArrayList<>();
        if (user.getPermissions() != null) {
            new TreeSet<>(user.getPermissions()).stream()
                    .filter(permission -> permission.startsWith(INFRA_PERMISSION_PREFIX))
                    .forEach(permissions::add);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.ok(new InfrastructureSessionVO(
                        user.getId(), user.getUsername(),
                        Collections.unmodifiableList(permissions))));
    }
}
