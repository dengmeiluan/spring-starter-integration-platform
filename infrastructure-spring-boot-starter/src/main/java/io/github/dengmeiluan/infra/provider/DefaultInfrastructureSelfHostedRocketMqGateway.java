package io.github.dengmeiluan.infra.provider;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class DefaultInfrastructureSelfHostedRocketMqGateway implements SelfHostedRocketMqGateway {

    private static final String TOPIC_PATH = "/topic/list.query";
    private static final String GROUP_PATH = "/consumer/group.query";
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final int MAX_ITEMS = 1000;
    private static final int MAX_ITEM_LENGTH = 256;
    private static final int REQUEST_TIMEOUT_MILLIS = 10_000;
    private static final Pattern HOST = Pattern.compile(
            "^[a-z0-9](?:[a-z0-9.-]{0,251}[a-z0-9])?$");
    private static final Pattern IDENTITY = Pattern.compile(
            "^[a-z0-9][a-z0-9._-]{0,255}$");

    private final InfrastructureSelfHostedRocketMqProperties properties;
    private final InfrastructureSelfHostedRocketMqCredentialGuard credentialGuard;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    @Autowired
    public DefaultInfrastructureSelfHostedRocketMqGateway(
            InfrastructureSelfHostedRocketMqProperties properties,
            InfrastructureSelfHostedRocketMqCredentialGuard credentialGuard) {
        this(properties, credentialGuard,
                new RestTemplate(new NoRedirectRequestFactory()));
    }

    DefaultInfrastructureSelfHostedRocketMqGateway(
            InfrastructureSelfHostedRocketMqProperties properties,
            InfrastructureSelfHostedRocketMqCredentialGuard credentialGuard,
            RestTemplate restTemplate) {
        this.properties = properties;
        this.credentialGuard = credentialGuard;
        this.restTemplate = restTemplate;
        this.restTemplate.setErrorHandler(new NoOpResponseErrorHandler());
    }

    @Override
    public List<String> listTopics(String clusterAlias) {
        return request(clusterAlias, TOPIC_PATH, "topicList");
    }

    @Override
    public List<String> listConsumerGroups(String clusterAlias) {
        return request(clusterAlias, GROUP_PATH, "groupList");
    }

    private List<String> request(String clusterAlias, String path, String listField) {
        SelfHostedRocketMqClusterRegistration registration = resolve(clusterAlias);
        credentialGuard.requireAvailable();
        URI baseUri = validateRegistration(clusterAlias, registration);
        URI requestUri = append(baseUri, path);
        try {
            return credentialGuard.withCredentials((username, password) -> restTemplate.execute(
                    requestUri,
                    HttpMethod.GET,
                    request -> request.getHeaders().setBasicAuth(
                            username, password, StandardCharsets.UTF_8),
                    response -> {
                        if (!response.getStatusCode().isSameCodeAs(HttpStatus.OK)) {
                            throw discoveryFailed();
                        }
                        long contentLength = response.getHeaders().getContentLength();
                        if (contentLength > MAX_RESPONSE_BYTES) {
                            throw discoveryFailed();
                        }
                        return parse(readLimited(response.getBody()), listField);
                    }));
        } catch (InfrastructureCatalogException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw discoveryFailed();
        }
    }

    private SelfHostedRocketMqClusterRegistration resolve(String clusterAlias) {
        String canonicalAlias = canonicalIdentity(clusterAlias);
        if (!canonicalAlias.equals(clusterAlias) || properties == null
                || properties.getClusters() == null) {
            throw registrationInvalid();
        }
        SelfHostedRocketMqClusterRegistration registration =
                properties.getClusters().get(clusterAlias);
        if (registration == null) {
            throw registrationInvalid();
        }
        return registration;
    }

    private URI validateRegistration(
            String clusterAlias,
            SelfHostedRocketMqClusterRegistration registration) {
        if (registration == null || !registration.isEnabled()) {
            throw registrationInvalid();
        }
        requireCanonicalEnvironment(registration.getEnvironment());
        requireCanonicalIdentity(registration.getRegionId(), 64);
        requireCanonicalIdentity(registration.getInstanceId(), 256);
        requireUniqueCanonicalAlias(clusterAlias);
        return requireBaseUri(registration.getBaseUri());
    }

    private void requireUniqueCanonicalAlias(String expected) {
        int matches = 0;
        for (Map.Entry<String, SelfHostedRocketMqClusterRegistration> entry
                : properties.getClusters().entrySet()) {
            if (entry.getValue() != null && entry.getValue().isEnabled()
                    && expected.equals(canonicalIdentity(entry.getKey()))) {
                matches++;
            }
        }
        if (matches != 1) {
            throw registrationInvalid();
        }
    }

    private List<String> parse(byte[] body, String listField) {
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isObject() || root.size() != 1) {
                throw discoveryFailed();
            }
            JsonNode data = root.get("data");
            if (data == null || !data.isObject() || data.size() != 1) {
                throw discoveryFailed();
            }
            JsonNode values = data.get(listField);
            if (values == null || !values.isArray() || values.size() > MAX_ITEMS) {
                throw discoveryFailed();
            }
            List<String> result = new ArrayList<>(values.size());
            Set<String> unique = new HashSet<>();
            for (JsonNode value : values) {
                if (!value.isTextual()) {
                    throw discoveryFailed();
                }
                String item = value.textValue();
                if (!safeItem(item) || !unique.add(item)) {
                    throw discoveryFailed();
                }
                result.add(item);
            }
            return Collections.unmodifiableList(result);
        } catch (InfrastructureCatalogException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw discoveryFailed();
        }
    }

    private static byte[] readLimited(java.io.InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() + count > MAX_RESPONSE_BYTES) {
                throw discoveryFailed();
            }
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static boolean safeItem(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_ITEM_LENGTH
                || !value.equals(Normalizer.normalize(value, Normalizer.Form.NFC))
                || !value.equals(value.trim()) || value.contains("..")
                || value.indexOf('/') >= 0 || value.indexOf('\\') >= 0
                || value.indexOf('%') >= 0 || value.indexOf('?') >= 0
                || value.indexOf('#') >= 0) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    static URI requireBaseUri(String value) {
        try {
            if (value == null || value.isEmpty()
                    || !value.equals(value.trim())
                    || !value.equals(Normalizer.normalize(value, Normalizer.Form.NFC))
                    || hasControl(value) || value.indexOf('%') >= 0
                    || value.indexOf('\\') >= 0) {
                throw registrationInvalid();
            }
            URI uri = new URI(value);
            String host = uri.getHost();
            String rawPath = uri.getRawPath();
            if (!"https".equals(uri.getScheme()) || host == null
                    || !host.equals(host.toLowerCase(Locale.ROOT))
                    || !HOST.matcher(host).matches() || host.contains("..")
                    || uri.getUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || !validPort(uri.getPort())
                    || !exactAuthority(uri, host)
                    || rawPath == null || rawPath.contains("//")
                    || rawPath.endsWith("/")
                    || !rawPath.equals(uri.normalize().getRawPath())
                    || !value.equals(uri.toASCIIString())) {
                throw registrationInvalid();
            }
            return uri;
        } catch (URISyntaxException | IllegalArgumentException exception) {
            throw registrationInvalid();
        }
    }

    private static boolean exactAuthority(URI uri, String host) {
        String expected = uri.getPort() == -1
                ? host : host + ":" + uri.getPort();
        return expected.equals(uri.getRawAuthority());
    }

    private static boolean validPort(int port) {
        return port == -1 || port >= 1 && port <= 65535;
    }

    private static URI append(URI baseUri, String path) {
        try {
            return new URI(baseUri.toASCIIString() + path);
        } catch (URISyntaxException exception) {
            throw registrationInvalid();
        }
    }

    private static String canonicalIdentity(String value) {
        if (value == null) {
            throw registrationInvalid();
        }
        String canonical = Normalizer.normalize(value.trim(), Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT);
        if (!IDENTITY.matcher(canonical).matches() || canonical.contains("..")
                || hasControl(canonical)) {
            throw registrationInvalid();
        }
        return canonical;
    }

    private static void requireCanonicalIdentity(String value, int maximumLength) {
        String canonical = canonicalIdentity(value);
        if (!canonical.equals(value) || canonical.length() > maximumLength) {
            throw registrationInvalid();
        }
    }

    private static void requireCanonicalEnvironment(String value) {
        requireCanonicalIdentity(value, 32);
        if (!"dev".equals(value) && !"qa".equals(value)
                && !"uat".equals(value) && !"prod".equals(value)) {
            throw registrationInvalid();
        }
    }

    private static boolean hasControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    private static InfrastructureCatalogException registrationInvalid() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
    }

    private static InfrastructureCatalogException discoveryFailed() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
    }

    static final class NoRedirectRequestFactory
            extends SimpleClientHttpRequestFactory {
        NoRedirectRequestFactory() {
            setConnectTimeout(REQUEST_TIMEOUT_MILLIS);
            setReadTimeout(REQUEST_TIMEOUT_MILLIS);
        }

        @Override
        protected void prepareConnection(HttpURLConnection connection, String httpMethod)
                throws IOException {
            super.prepareConnection(connection, httpMethod);
            connection.setInstanceFollowRedirects(false);
        }
    }

    private static final class NoOpResponseErrorHandler implements ResponseErrorHandler {
        @Override
        public boolean hasError(org.springframework.http.client.ClientHttpResponse response) {
            return false;
        }

        @Override
        public void handleError(java.net.URI url, HttpMethod method,
                                org.springframework.http.client.ClientHttpResponse response) {
        }
    }
}
