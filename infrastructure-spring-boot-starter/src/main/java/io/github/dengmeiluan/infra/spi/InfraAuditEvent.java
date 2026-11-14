package io.github.dengmeiluan.infra.spi;

/**
 * 审计事件（不可变值对象）。starter 内 HTTP/WS/INTERNAL 写操作各产生一条，
 * 经 {@link InfrastructureAuditLogger} 交给宿主 adapter 落宿主审计存储。
 *
 * <p>字段口径：
 * <ul>
 * <li>username 为审计展示名：宿主 adapter 应传 nickname/显示名而非登录名；</li>
 * <li>resource 为 SAFE-12 合规摘要：不含秘钥/URL/换行；</li>
 * <li>method 取值为 HTTP 方法或 "WS" 或 "INTERNAL"。</li>
 * </ul>
 */
public final class InfraAuditEvent {

    private final String module;
    private final String action;
    private final Long userId;
    private final String username;
    private final String method;
    private final String url;
    private final boolean success;
    private final String errorMsg;
    private final String resource;

    private InfraAuditEvent(Builder builder) {
        this.module = builder.module;
        this.action = builder.action;
        this.userId = builder.userId;
        this.username = builder.username;
        this.method = builder.method;
        this.url = builder.url;
        this.success = builder.success;
        this.errorMsg = builder.errorMsg;
        this.resource = builder.resource;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String getModule() {
        return module;
    }

    public String getAction() {
        return action;
    }

    public Long getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }

    public String getMethod() {
        return method;
    }

    public String getUrl() {
        return url;
    }

    public boolean isSuccess() {
        return success;
    }

    public String getErrorMsg() {
        return errorMsg;
    }

    public String getResource() {
        return resource;
    }

    /**
     * 全字段摘要（手写，与本包风格一致，不引 lombok）。resource 已是 SAFE-12
     * 摘要、其余字段无秘钥材质，供 no-op 适配点 DEBUG 痕迹（F2）与排障日志使用。
     */
    @Override
    public String toString() {
        return "InfraAuditEvent{" +
                "module='" + module + '\'' +
                ", action='" + action + '\'' +
                ", userId=" + userId +
                ", username='" + username + '\'' +
                ", method='" + method + '\'' +
                ", url='" + url + '\'' +
                ", success=" + success +
                ", errorMsg='" + errorMsg + '\'' +
                ", resource='" + resource + '\'' +
                '}';
    }

    /** 手写 Builder（与本包风格一致，不引 lombok）。 */
    public static final class Builder {
        private String module;
        private String action;
        private Long userId;
        private String username;
        private String method;
        private String url;
        private boolean success;
        private String errorMsg;
        private String resource;

        private Builder() {
        }

        public Builder module(String module) {
            this.module = module;
            return this;
        }

        public Builder action(String action) {
            this.action = action;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder username(String username) {
            this.username = username;
            return this;
        }

        public Builder method(String method) {
            this.method = method;
            return this;
        }

        public Builder url(String url) {
            this.url = url;
            return this;
        }

        public Builder success(boolean success) {
            this.success = success;
            return this;
        }

        public Builder errorMsg(String errorMsg) {
            this.errorMsg = errorMsg;
            return this;
        }

        public Builder resource(String resource) {
            this.resource = resource;
            return this;
        }

        public InfraAuditEvent build() {
            return new InfraAuditEvent(this);
        }
    }
}
