package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;

/**
 * 系统自动化凭据通道(连接中心自动同步批):以<b>系统管理员名义</b>向同 JVM 内的
 * 自动化消费方(如 es console 连接同步引擎的宿主贡献者)交付连接真实凭据。
 *
 * <p><b>与其他账号的隔离</b>:本接口无任何 HTTP 端点暴露——普通账号/前端结构性
 * 不可达;仅当 {@code infrastructure.credential-automation.enabled=true} 时由
 * 自动配置注册(未启用时注入为空)。每次拉取落审计(以系统管理员名义,不含秘钥体)。</p>
 *
 * <p><b>与用户态 {@code reveal} 的差别</b>:不受 UI reveal 白名单与 prod 域只读
 * 权限证明限制(20260922 裁决:开关即闸门);产品可解析性校验保留。</p>
 *
 * @author aicoding
 */
public interface InfrastructureAutomationSecretAccess {

    /**
     * 以系统管理员名义拉取连接指定秘钥字段的真实值。
     *
     * @param connectionId 连接 ID
     * @param field        秘钥字段名(如 password / apiKey)
     * @return 秘钥值(含时效);连接不存在/产品不可解析/字段不存在时抛 BizException
     */
    InfrastructureSecretVO revealForAutomation(String connectionId, String field);
}
