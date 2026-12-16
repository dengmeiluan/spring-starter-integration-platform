package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import org.springframework.stereotype.Component;

@Component
public class InfrastructureSelfHostedRocketMqCredentialGuard {
    private final InfrastructureSelfHostedRocketMqProperties properties;

    public InfrastructureSelfHostedRocketMqCredentialGuard(InfrastructureSelfHostedRocketMqProperties properties) {
        this.properties = properties;
    }

    public void requireAvailable() {
        if (properties == null || !properties.isEnabled()
                || !valid(properties.getUsername(), 256)
                || !valid(properties.getPassword(), 4096)) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED);
        }
    }

    <T> T withCredentials(CredentialCallback<T> callback) {
        requireAvailable();
        return callback.apply(properties.getUsername(), properties.getPassword());
    }

    private static boolean valid(String value, int maxLength) {
        if (value == null || value.trim().isEmpty() || value.length() > maxLength) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    @FunctionalInterface
    interface CredentialCallback<T> {
        T apply(String username, String password);
    }
}
