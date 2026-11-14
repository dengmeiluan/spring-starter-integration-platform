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
            return test.createCredential();
        }
        if (domain == AliyunCredentialDomain.PROD) {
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

        private com.aliyun.credentials.Client createCredential() {
            if (!isConfigured()) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            try {
                return new com.aliyun.credentials.Client(new Config()
                        .setType("access_key")
                        .setAccessKeyId(accessKeyId)
                        .setAccessKeySecret(accessKeySecret));
            } catch (Exception exception) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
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
