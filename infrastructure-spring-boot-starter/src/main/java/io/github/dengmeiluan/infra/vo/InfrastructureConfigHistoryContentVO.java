package io.github.dengmeiluan.infra.vo;

import lombok.Builder;
import lombok.Value;

/**
 * 服务配置中心：某个历史版本的配置原文。
 *
 * <p>脱敏纪律与 {@link InfrastructureConfigContentVO} 同一条链：生产命名空间默认
 * {@link io.github.dengmeiluan.infra.configcenter.ConfigSecretMasker} 打码——历史原文
 * 不能成为「凭据不外泄」纪律的旁路（历史版本里同样躺着旧口令，且旧口令往往还是有效的）。
 */
@Value
@Builder
public class InfrastructureConfigHistoryContentVO {

    String namespaceId;
    String group;
    String dataId;
    long nid;
    /** 历史版本原文（生产环境已脱敏、超长已截断）。 */
    String content;
    /** 是否被脱敏（页面必须显式提示，否则读者会把打码值当成真实历史内容）。 */
    boolean masked;
    /** 原文是否被截断到 max-content-chars。 */
    boolean truncated;
}
