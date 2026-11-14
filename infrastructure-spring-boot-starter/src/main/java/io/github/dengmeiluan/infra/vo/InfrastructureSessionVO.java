package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.List;

/**
 * 2.0.51 会话权限自省 VO：console 按钮级门禁的数据源。
 *
 * <p>此前 console 的 hasPermission 恒 true——所有按钮（含「刷新来源」）对任何
 * 进入者可见，点击后才被服务端 @PreAuthorize 拒绝（403）。引入本端点后 console
 * 在启动时拉取当前用户的 infra 权限集，真实裁决按钮可见性；权限本体仍由宿主
 * （sys_menu/sys_role）授权，starter 只透传。</p>
 *
 * <p>permissions 仅含 {@code infra:} 前缀项：console 不需要也不应看到宿主其余
 * 权限面。</p>
 */
@Value
public class InfrastructureSessionVO {
    Long userId;
    String username;
    List<String> permissions;
}
