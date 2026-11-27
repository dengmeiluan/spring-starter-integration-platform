package io.github.dengmeiluan.infra.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 云 OpenAPI 兜底取证凭据（2026-11-27）。
 *
 * <p>为什么独立于 {@code infrastructure.credential-domains}：那是既有 Aliyun SDK 网关的
 * 凭据域；这里供**纯 JDK 只读客户端**（aliyun 包 ACS3/RPC-V1、tencent 包 TC3）使用，
 * 两者密钥轮换节奏不同，合一会让「关掉云盘点不影响取证」这类操作互相牵连。</p>
 *
 * <p>安全纪律：凭据只在本进程内存参与签名；任何回包/日志/异常都不允许出现 secret。</p>
 */
@Component
@ConfigurationProperties(prefix = "infrastructure.cloud-api")
public class InfrastructureCloudApiProperties {

    private final DomainHolder aliyun = new DomainHolder();
    private final DomainHolder tencent = new DomainHolder();

    public DomainHolder getAliyun() {
        return aliyun;
    }

    public DomainHolder getTencent() {
        return tencent;
    }

    /** test/prod 两个域；环境映射与既有项目一致：prod/prd → prod，其余 → test。 */
    public static final class DomainHolder {
        private final Credential test = new Credential();
        private final Credential prod = new Credential();

        public Credential getTest() {
            return test;
        }

        public Credential getProd() {
            return prod;
        }

        public Credential forEnvironment(String environment) {
            String env = environment == null ? "" : environment.trim().toLowerCase();
            boolean prod = "prod".equals(env) || "prd".equals(env) || "production".equals(env);
            return prod ? prod() : test;
        }

        private Credential prod() {
            return prod;
        }
    }

    public static final class Credential {
        private boolean enabled;
        private String accessKeyId;
        private String accessKeySecret;

        public boolean isConfigured() {
            return enabled
                    && accessKeyId != null && !accessKeyId.trim().isEmpty()
                    && accessKeySecret != null && !accessKeySecret.trim().isEmpty();
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getAccessKeyId() {
            return accessKeyId;
        }

        public void setAccessKeyId(String accessKeyId) {
            this.accessKeyId = accessKeyId;
        }

        public String getAccessKeySecret() {
            return accessKeySecret;
        }

        public void setAccessKeySecret(String accessKeySecret) {
            this.accessKeySecret = accessKeySecret;
        }

        @Override
        public String toString() {
            return "Credential(configured=" + isConfigured() + ")";
        }
    }

    @Override
    public String toString() {
        return "InfrastructureCloudApiProperties(aliyunTest=" + aliyun.getTest().isConfigured()
                + ", aliyunProd=" + aliyun.getProd().isConfigured()
                + ", tencentTest=" + tencent.getTest().isConfigured()
                + ", tencentProd=" + tencent.getProd().isConfigured() + ")";
    }
}
