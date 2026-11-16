package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * RabbitMQ management API read-only enumerator.
 *
 * <p>Queries {@code GET /api/queues} and {@code GET /api/exchanges} with basic auth.
 * Every failure path returns an empty list (fail closed); no write endpoint is ever called.</p>
 */
@Component
public class DefaultInfrastructureRabbitMqCatalogDataPlane implements RabbitMqCatalogDataPlane {

    private static final String QUEUES_PATH = "/api/queues";
    private static final String EXCHANGES_PATH = "/api/exchanges";
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final int MAX_ITEMS = 2000;
    private static final int MAX_ITEM_LENGTH = 256;
    private static final Pattern HOST = Pattern.compile(
            "^[a-z0-9](?:[a-z0-9.-]{0,251}[a-z0-9])?$");
    private static final Pattern VHOST = Pattern.compile(
            "^[a-zA-Z0-9._/\\-]{0,255}$");

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DefaultInfrastructureRabbitMqCatalogDataPlane() {
        this(new RestTemplate(new NoRedirectRequestFactory()));
    }

    DefaultInfrastructureRabbitMqCatalogDataPlane(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
        this.restTemplate.getMessageConverters().add(0,
                new StringHttpMessageConverter(StandardCharsets.UTF_8));
    }

    @Override
    public List<String> listQueues(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds) {
        return request(managementBaseUri, virtualHost, username, password,
                timeoutSeconds, QUEUES_PATH);
    }

    @Override
    public List<String> listExchanges(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds) {
        return request(managementBaseUri, virtualHost, username, password,
                timeoutSeconds, EXCHANGES_PATH);
    }

    private List<String> request(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds,
            String path) {
        URI base = validateBaseUri(managementBaseUri);
        if (base == null || username == null || username.trim().isEmpty()
                || password == null || password.length == 0) {
            return Collections.emptyList();
        }
        URI requestUri = appendVhost(base, path, virtualHost);
        if (requestUri == null) {
            return Collections.emptyList();
        }
        try {
            String body = restTemplate.execute(requestUri, HttpMethod.GET,
                    request -> {
                        request.getHeaders().setBasicAuth(
                                username, new String(password), StandardCharsets.UTF_8);
                        request.getHeaders().setAccept(
                                Collections.singletonList(
                                        org.springframework.http.MediaType.APPLICATION_JSON));
                    },
                    response -> {
                        if (response.getStatusCode() != HttpStatus.OK) {
                            return null;
                        }
                        long contentLength = response.getHeaders().getContentLength();
                        if (contentLength > MAX_RESPONSE_BYTES) {
                            return null;
                        }
                        return readLimited(response.getBody());
                    });
            if (body == null) {
                return Collections.emptyList();
            }
            return parse(body, virtualHost);
        } catch (RuntimeException exception) {
            return Collections.emptyList();
        }
    }

    private List<String> parse(String body, String virtualHost) {
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isArray() || root.size() > MAX_ITEMS) {
                return Collections.emptyList();
            }
            String targetVhost = normalizeVhost(virtualHost);
            List<String> result = new ArrayList<>();
            Set<String> unique = new HashSet<>();
            for (JsonNode item : root) {
                JsonNode name = item.get("name");
                JsonNode vhost = item.get("vhost");
                if (name == null || !name.isTextual()) {
                    return Collections.emptyList();
                }
                String nameValue = name.textValue();
                if (!safeItem(nameValue)
                        || !targetVhost.equals(normalizeVhost(
                        vhost == null || !vhost.isTextual() ? "/" : vhost.textValue()))
                        || !unique.add(nameValue)) {
                    continue;
                }
                result.add(nameValue);
            }
            Collections.sort(result);
            return Collections.unmodifiableList(result);
        } catch (RuntimeException | java.io.IOException exception) {
            return Collections.emptyList();
        }
    }

    private static String normalizeVhost(String value) {
        if (value == null || value.trim().isEmpty()) {
            return "/";
        }
        String normalized = Normalizer.normalize(value.trim(), Normalizer.Form.NFC);
        return VHOST.matcher(normalized).matches() ? normalized : "/";
    }

    private static boolean safeItem(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_ITEM_LENGTH
                || !value.equals(Normalizer.normalize(value, Normalizer.Form.NFC))
                || !value.equals(value.trim()) || value.contains("..")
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

    private static URI validateBaseUri(String value) {
        try {
            if (value == null || value.isEmpty()
                    || !value.equals(value.trim())
                    || !value.equals(Normalizer.normalize(value, Normalizer.Form.NFC))
                    || value.indexOf('%') >= 0 || value.indexOf('\\') >= 0) {
                return null;
            }
            URI uri = new URI(value);
            String host = uri.getHost();
            if ((!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()))
                    || host == null || !host.equals(host.toLowerCase(Locale.ROOT))
                    || !HOST.matcher(host).matches() || host.contains("..")
                    || uri.getUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || !validPort(uri.getPort())
                    || uri.getRawPath() != null && !uri.getRawPath().isEmpty()
                    && !"/".equals(uri.getRawPath())) {
                return null;
            }
            return uri;
        } catch (URISyntaxException | IllegalArgumentException exception) {
            return null;
        }
    }

    private static boolean validPort(int port) {
        return port == -1 || port >= 1 && port <= 65535;
    }

    private static URI append(URI baseUri, String path) {
        try {
            return new URI(baseUri.toASCIIString() + path);
        } catch (URISyntaxException exception) {
            return null;
        }
    }

    /**
     * RabbitMQ management API scopes queue/exchange listing to a virtual host
     * path ({@code /api/queues/{vhost}}). Older brokers (3.x) return an empty
     * body for the un-scoped endpoint, so a missing/blank vhost falls back to
     * the default "/" (encoded as {@code %2F}).
     */
    private static URI appendVhost(URI baseUri, String path, String virtualHost) {
        String vhost = virtualHost == null || virtualHost.trim().isEmpty()
                ? "/" : virtualHost.trim();
        String encoded;
        try {
            encoded = URLEncoder.encode(vhost, StandardCharsets.UTF_8.name())
                    .replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException exception) {
            return null;
        }
        return append(baseUri, path + "/" + encoded);
    }

    private static String readLimited(java.io.InputStream input) throws java.io.IOException {
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() + count > MAX_RESPONSE_BYTES) {
                throw new java.io.IOException("response too large");
            }
            output.write(buffer, 0, count);
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    static final class NoRedirectRequestFactory extends SimpleClientHttpRequestFactory {
        NoRedirectRequestFactory() {
            // 3s connect/read cap keeps fail-closed fast against brokers that do not
            // actually expose the RabbitMQ management API (e.g. Tencent TDMQ).
            setConnectTimeout(3_000);
            setReadTimeout(3_000);
        }

        @Override
        protected void prepareConnection(java.net.HttpURLConnection connection, String httpMethod)
                throws java.io.IOException {
            super.prepareConnection(connection, httpMethod);
            connection.setInstanceFollowRedirects(false);
        }
    }
}
