package io.github.dengmeiluan.infra.config;

import com.aliyun.credentials.models.Config;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.security.InfrastructureAliyunCredentialProvider;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!e2e")
@ConfigurationProperties(prefix = "infrastructure.credential-domains")
public class InfrastructureAliyunCredentialProperties
        implements InfrastructureAliyunCredentialProvider {

    private final Domain test = new Domain();
    private final Domain prod = new Domain();

    public Domain getTest() {
        return test;
    }

    public Domain getProd() {
        return prod;
    }

    @Override
    public com.aliyun.credentials.Client create(AliyunCredentialDomain domain) {
        if (domain == AliyunCredentialDomain.TEST) {
            test.setDomainName("test");
            return test.createCredential();
        }
        if (domain == AliyunCredentialDomain.PROD) {
            prod.setDomainName("prod");
            return prod.createCredential();
        }
        throw new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
    }

    @Override
    public String toString() {
        return "InfrastructureAliyunCredentialProperties(testConfigured="
                + test.isConfigured() + ", prodConfigured=" + prod.isConfigured() + ")";
    }

    public static final class Domain {
        private boolean enabled;
        private String accessKeyId;
        private String accessKeySecret;

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public void setAccessKeyId(String accessKeyId) {
            this.accessKeyId = accessKeyId;
        }

        public void setAccessKeySecret(String accessKeySecret) {
            this.accessKeySecret = accessKeySecret;
        }

        public boolean isConfigured() {
            return enabled && hasText(accessKeyId) && hasText(accessKeySecret);
        }

        /** 档位名（test/prod），仅用于错误文案——让「凭据没配」能说清缺哪一档。 */
        private String domainName = "unknown";

        void setDomainName(String domainName) {
            this.domainName = domainName == null ? "unknown" : domainName;
        }

        private com.aliyun.credentials.Client createCredential() {
            if (!isConfigured()) {
                // 2026-11-28：此前只回 SOURCE_DISABLED，调用方无法判断是「域没启用」还是
                // 「AK/SK 没填」，只能翻配置逐项猜。带上档位与配置键名，一次就能定位。
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                        "阿里云凭据域 " + domainName + " 未配置（需 enabled=true 且 access-key-id/"
                                + "access-key-secret 非空；配置键 infrastructure.credential-domains."
                                + domainName + ".*）");
            }
            try {
                return new com.aliyun.credentials.Client(new Config()
                        .setType("access_key")
                        .setAccessKeyId(accessKeyId)
                        .setAccessKeySecret(accessKeySecret));
            } catch (Exception exception) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                        "阿里云凭据域 " + domainName + " 的 AK/SK 无法构建客户端（"
                                + exception.getClass().getSimpleName() + "）；请核对 key 是否有效");
            }
        }

        private static boolean hasText(String value) {
            return value != null && !value.trim().isEmpty();
        }
    }
}

@Component
@Profile("e2e")
final class E2eInfrastructureAliyunCredentialProvider
        implements InfrastructureAliyunCredentialProvider {

    @Override
    public com.aliyun.credentials.Client create(AliyunCredentialDomain domain) {
        throw new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISABLED);
    }
}
