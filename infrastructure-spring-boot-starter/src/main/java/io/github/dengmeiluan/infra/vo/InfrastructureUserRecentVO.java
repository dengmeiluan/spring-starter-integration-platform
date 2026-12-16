package io.github.dengmeiluan.infra.vo;

/**
 * 最近使用（命令面板）出参。
 *
 * <p>为什么不让 controller 直接回 {@code InfrastructureUserRecent} 实体：
 * 实体带 {@code id} 与 {@code userId}（内部列），对前端无意义且扩大了暴露面；
 * {@code lastUsedAt} 的 LocalDateTime 序列化形态也依赖宿主的 Jackson 配置，
 * 前端契约只承诺 string。这里把形状固定成前端真正消费的四个字段。</p>
 */
public class InfrastructureUserRecentVO {

    private final String objectType;
    private final String objectKey;
    private final String lastUsedAt;
    private final Long useCount;

    public InfrastructureUserRecentVO(String objectType, String objectKey, String lastUsedAt, Long useCount) {
        this.objectType = objectType;
        this.objectKey = objectKey;
        this.lastUsedAt = lastUsedAt;
        this.useCount = useCount;
    }

    public String getObjectType() {
        return objectType;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public String getLastUsedAt() {
        return lastUsedAt;
    }

    public Long getUseCount() {
        return useCount;
    }
}
