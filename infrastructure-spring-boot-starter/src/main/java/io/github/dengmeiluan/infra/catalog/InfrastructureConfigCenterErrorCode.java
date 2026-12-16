package io.github.dengmeiluan.infra.catalog;

/**
 * 服务配置中心的错误码。
 *
 * <p>三个码各自对应一种**必须区分**的失败，任何一个被渲染成「空列表」都是事故：
 * <ul>
 *   <li>{@link #NAMESPACE_NOT_VISIBLE}：命名空间不存在**或**存在但未登记——两者返回同一个码，
 *       不泄露「存在但你没权限」这一事实；</li>
 *   <li>{@link #DATA_PLANE_TIMEOUT}：数据面超时——页面必须显示可重试的失败态，
 *       绝不能显示「该命名空间没有配置」；</li>
 *   <li>{@link #CONFIG_NOT_FOUND}：单份配置读取不到（已删除/无权限/不存在）。</li>
 *   <li>{@link #HISTORY_NOT_AVAILABLE}：该数据面不支持配置历史查询（Nacos v1 history
 *       端点在 MSE 上是否开放不确定——可达即用，不可达如实报「不可用」，绝不伪造
 *       「没有历史」的空列表）。</li>
 *   <li>{@link #LISTENER_NOT_AVAILABLE}：该数据面不支持监听者查询（Nacos v1 listener
 *       端点同上不确定——不可达/形态不对如实报「不可用」，绝不伪造「没有实例在监听」
 *       的空列表，那会把推送故障误判成正常）。</li>
 *   <li>{@link #PUBLISH_CONFLICT}：乐观锁冲突——远端内容已被别人修改（baseMd5/casMd5
 *       未命中），与「数据面拒发」必须可区分：前者的正确动作是「刷新后重试」。</li>
 *   <li>{@link #PRODUCTION_PUBLISH_FORBIDDEN}：生产命名空间默认拒发
 *       （{@code infrastructure.config-center.allow-publish-production} 显式打开才放行）。</li>
 *   <li>{@link #PUBLIC_WRITE_FORBIDDEN}：public 命名空间无条件拒发（2026-11-21 用户红线：
 *       「配置中心即使提供写功能，生产public分组不允许提供写功能严格禁止」——public 是
 *       共享命名空间，一切环境共用，写入即全局生效，**无任何开关可放行**。判定优先级高于
 *       {@code allow-publish-production}：开关打开也只放行「生产其他命名空间」，放不出 public）。</li>
 *   <li>{@link #PUBLISH_REJECTED}：数据面拒绝/发布失败——包括响应体 {@code false} 之外的
 *       一切失败形态：HTTP 400（该数据面不认识 casMd5 参数，fail-closed 绝不裸发重试）、
 *       其余非 2xx、响应形态不对。</li>
 *   <li>{@link #DELETE_CONFLICT}（2026-11-21 波10 DELETE 链）：删除的乐观锁冲突——
 *       expectedMd5 与远端当前内容不符（想删的版本已被别人改）。与 PUBLISH_CONFLICT
 *       分码：审计流水 opType=DELETE 配 PUBLISH_CONFLICT 会误导排障；语义同样是
 *       「刷新后重试」（重试时按新事实重删或放弃）。</li>
 *   <li>{@link #PRODUCTION_DELETE_FORBIDDEN}：生产命名空间默认拒删——独立开关
 *       {@code infrastructure.config-center.allow-delete-production}（与 allow-publish-production
 *       分开：敢开发布不等于敢开删除，删除不可逆、恢复只能靠 Nacos /history 回滚）。</li>
 *   <li>{@link #DELETE_REJECTED}：数据面拒删/删除失败——响应体 false、非 2xx、形态不对、
 *       或删后回读兜底发现内容仍在（没删掉却报成功是事故）。</li>
 *   <li>{@link #ROLLBACK_CONFLICT}（2026-11-22 一键回滚）：回滚的乐观锁冲突——expectedMd5
 *       与远端当前内容不符（想覆盖的基线已被别人改）。与 PUBLISH_CONFLICT 分码，判例同
 *       DELETE_CONFLICT：审计流水 opType=ROLLBACK 配 PUBLISH 前缀的码会误导排障；语义同样
 *       是「刷新后重试」。</li>
 *   <li>{@link #PRODUCTION_ROLLBACK_FORBIDDEN}：生产命名空间默认拒回滚——与发布**同门开关**
 *       {@code infrastructure.config-center.allow-publish-production}（回滚就是覆盖写，
 *       风险同级，不另设第三开关）；分码只为报文文案与审计流水可区分「拒的是回滚」。</li>
 *   <li>{@link #MASKED_CONFIG_WRITE_FORBIDDEN}（2026-12-08 W3）：含脱敏密钥的配置文件在控制台与
 *       MCP 面统一只读写锁，拒绝覆盖发布、回滚或删除，防止真实凭据被 {@code ******} 覆盖或误删。</li>
 * </ul>
 */
public enum InfrastructureConfigCenterErrorCode {
    NAMESPACE_NOT_VISIBLE("NAMESPACE_NOT_VISIBLE"),
    DATA_PLANE_TIMEOUT("DATA_PLANE_TIMEOUT"),
    CONFIG_NOT_FOUND("CONFIG_NOT_FOUND"),
    HISTORY_NOT_AVAILABLE("HISTORY_NOT_AVAILABLE"),
    LISTENER_NOT_AVAILABLE("LISTENER_NOT_AVAILABLE"),
    PUBLISH_CONFLICT("PUBLISH_CONFLICT"),
    PRODUCTION_PUBLISH_FORBIDDEN("PRODUCTION_PUBLISH_FORBIDDEN"),
    PUBLIC_WRITE_FORBIDDEN("PUBLIC_WRITE_FORBIDDEN"),
    PUBLISH_REJECTED("PUBLISH_REJECTED"),
    DELETE_CONFLICT("DELETE_CONFLICT"),
    PRODUCTION_DELETE_FORBIDDEN("PRODUCTION_DELETE_FORBIDDEN"),
    DELETE_REJECTED("DELETE_REJECTED"),
    ROLLBACK_CONFLICT("ROLLBACK_CONFLICT"),
    PRODUCTION_ROLLBACK_FORBIDDEN("PRODUCTION_ROLLBACK_FORBIDDEN"),
    MASKED_CONFIG_WRITE_FORBIDDEN("MASKED_CONFIG_WRITE_FORBIDDEN");

    private final String code;

    InfrastructureConfigCenterErrorCode(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
