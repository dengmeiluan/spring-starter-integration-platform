package io.github.dengmeiluan.infra.core;

import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

@Component
public class InfrastructureJdkElasticsearchReadOnlyProbe
        implements InfrastructureElasticsearchConnectionVerifier.Probe {

    @Override
    public InfrastructureElasticsearchConnectionVerifier.ProbeOutcome getRoot(
            String endpoint,
            String username,
            char[] password,
            char[] apiKey,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(endpoint).openConnection();
            connection.setRequestMethod("GET");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(connectTimeoutSeconds * 1000);
            connection.setReadTimeout(operationTimeoutSeconds * 1000);
            connection.setRequestProperty("Accept", "application/json");
            if (apiKey != null && apiKey.length > 0) {
                connection.setRequestProperty("Authorization", "ApiKey " + new String(apiKey));
            } else if (username != null && !username.trim().isEmpty()
                    && password != null && password.length > 0) {
                byte[] bytes = (username + ":" + new String(password))
                        .getBytes(StandardCharsets.UTF_8);
                try {
                    connection.setRequestProperty("Authorization",
                            "Basic " + Base64.getEncoder().encodeToString(bytes));
                } finally {
                    java.util.Arrays.fill(bytes, (byte) 0);
                }
            }
            int status = connection.getResponseCode();
            closeResponse(connection, status);
            if (status >= 200 && status < 300) {
                return InfrastructureElasticsearchConnectionVerifier.ProbeOutcome.REACHABLE;
            }
            if (status == HttpURLConnection.HTTP_UNAUTHORIZED) {
                return InfrastructureElasticsearchConnectionVerifier.ProbeOutcome.AUTH_FAILED;
            }
            if (status == HttpURLConnection.HTTP_FORBIDDEN) {
                return InfrastructureElasticsearchConnectionVerifier.ProbeOutcome.PERMISSION_LIMITED;
            }
            return InfrastructureElasticsearchConnectionVerifier.ProbeOutcome.UNREACHABLE;
        } catch (RuntimeException exception) {
            return InfrastructureElasticsearchConnectionVerifier.ProbeOutcome.UNREACHABLE;
        } catch (java.io.IOException exception) {
            return InfrastructureElasticsearchConnectionVerifier.ProbeOutcome.UNREACHABLE;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private void closeResponse(HttpURLConnection connection, int status) {
        try (InputStream stream = status >= 400
                ? connection.getErrorStream() : connection.getInputStream()) {
            // Opening and closing the stream completes the read-only request without retaining content.
        } catch (java.io.IOException ignored) {
            // The response code is sufficient for the safe diagnostic.
        }
    }
}
