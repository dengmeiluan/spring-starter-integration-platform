package io.github.dengmeiluan.infra.model;

public enum SecretState {
    AVAILABLE,
    MISSING,
    ENCRYPTED,
    EXTERNAL_REFERENCE,
    UNSUPPORTED,
    /**
     * 免密/无需凭据：该中间件形态本身不使用凭据即可连接（如自建免密 RocketMQ、
     * PLAINTEXT Kafka、无密码 Redis、无认证 ES）。与 MISSING 的区别：MISSING 是
     * 「应当有凭据但没解析到」（补配置），NONE 是「本来就不需要」（合法终态，
     * 健康链不因它 BLOCKED）。二百九十七批（用户实报 AK/SK 解析弱+免密形态）。
     */
    NONE
}
