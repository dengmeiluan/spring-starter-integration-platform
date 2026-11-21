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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

    /** 2026-11-21 波8 R166 B4：队列详情白名单键（面板口径收窄，不透传整份 JSON）。 */
    private static final String[] QUEUE_DETAIL_FIELDS = {
            "name", "type", "state", "durable", "auto_delete", "exclusive",
            "consumers", "messages", "messages_ready", "messages_unacknowledged",
            "arguments"};

    @Override
    public Map<String, String> getQueueDetail(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds,
            String queueName) {
        String body = detailRequest(managementBaseUri, virtualHost, username,
                password, timeoutSeconds, QUEUES_PATH, queueName);
        if (body == null) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isObject()) {
                return null;
            }
            Map<String, String> row = new LinkedHashMap<String, String>();
            for (String field : QUEUE_DETAIL_FIELDS) {
                JsonNode value = root.get(field);
                if (value == null || value.isNull()) {
                    continue;
                }
                if (value.isBoolean()) {
                    row.put(field, String.valueOf(value.asBoolean()));
                } else if (value.isNumber()) {
                    row.put(field, String.valueOf(value.asLong()));
                } else if (value.isTextual() && !value.textValue().isEmpty()) {
                    row.put(field, value.textValue());
                } else if (value.isObject() && value.size() > 0) {
                    // arguments 是对象：k=v 平铺进单值（面板 KV 一列一格的口径）
                    row.put(field, flattenArguments(value));
                }
            }
            return row.isEmpty() ? null : Collections.unmodifiableMap(row);
        } catch (java.io.IOException exception) {
            return null;
        }
    }

    @Override
    public List<Map<String, String>> listExchangeBindings(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds,
            String exchangeName) {
        String body = bindingRequest(managementBaseUri, virtualHost, username,
                password, timeoutSeconds, exchangeName);
        if (body == null) {
            return Collections.emptyList();
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isArray() || root.size() > MAX_ITEMS) {
                return Collections.emptyList();
            }
            List<Map<String, String>> rows = new ArrayList<Map<String, String>>();
            for (JsonNode item : root) {
                Map<String, String> row = new LinkedHashMap<String, String>();
                putText(row, item, "destination");
                putText(row, item, "destination_type");
                putText(row, item, "routing_key");
                putText(row, item, "properties_key");
                if (!row.isEmpty()) {
                    rows.add(Collections.unmodifiableMap(row));
                }
            }
            return Collections.unmodifiableList(rows);
        } catch (java.io.IOException exception) {
            return Collections.emptyList();
        }
    }

    /**
     * 2026-11-21 波10 R183：集群概览白名单键（面板口径收窄，不透传整份 JSON）。
     * 嵌套节点拍平命名：queue_total←object_totals.queues、messages 系←queue_totals.*、
     * publish_rate/deliver_get_rate←message_stats.*_details.rate（速率保留两位小数）。
     */
    @Override
    public Map<String, String> getOverview(
            String managementBaseUri,
            String username,
            char[] password,
            int timeoutSeconds) {
        URI base = validateBaseUri(managementBaseUri);
        if (base == null || username == null || username.trim().isEmpty()
                || password == null || password.length == 0) {
            return null;
        }
        URI target = append(base, "/api/overview");
        String body = executeForBody(target, username, password);
        if (body == null) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isObject()) {
                return null;
            }
            Map<String, String> row = new LinkedHashMap<String, String>();
            putText(row, root, "product_version");
            putText(row, root, "cluster_name");
            putNestedNumber(row, root, "queue_total", "object_totals", "queues");
            putNestedNumber(row, root, "messages", "queue_totals", "messages");
            putNestedNumber(row, root, "messages_ready",
                    "queue_totals", "messages_ready");
            putNestedNumber(row, root, "messages_unacknowledged",
                    "queue_totals", "messages_unacknowledged");
            putNestedRate(row, root, "publish_rate",
                    "message_stats", "publish_details");
            putNestedRate(row, root, "deliver_get_rate",
                    "message_stats", "deliver_get_details");
            return row.isEmpty() ? null : Collections.unmodifiableMap(row);
        } catch (java.io.IOException exception) {
            return null;
        }
    }

    /** 嵌套数字节点（object_totals.queues / queue_totals.messages 系）拍平进白名单行。 */
    private static void putNestedNumber(
            Map<String, String> row, JsonNode root, String targetKey,
            String parentKey, String childKey) {
        JsonNode value = root.path(parentKey).get(childKey);
        if (value != null && value.isNumber()) {
            row.put(targetKey, String.valueOf(value.asLong()));
        }
    }

    /** 嵌套速率节点（message_stats.*_details.rate）：保留两位小数，四舍五入。 */
    private static void putNestedRate(
            Map<String, String> row, JsonNode root, String targetKey,
            String parentKey, String detailsKey) {
        JsonNode value = root.path(parentKey).path(detailsKey).get("rate");
        if (value != null && value.isNumber()) {
            double rate = Math.round(value.asDouble() * 100.0) / 100.0;
            row.put(targetKey, String.valueOf(rate));
        }
    }

    private static void putText(Map<String, String> row, JsonNode item, String field) {
        JsonNode value = item.get(field);
        if (value != null && value.isTextual() && !value.textValue().isEmpty()) {
            row.put(field, value.textValue());
        }
    }

    /** arguments 对象 → "k=v, k2=v2"（按 key 排序，展示口径稳定）。 */
    private static String flattenArguments(JsonNode arguments) {
        List<String> parts = new ArrayList<String>();
        List<String> keys = new ArrayList<String>();
        for (java.util.Iterator<String> it = arguments.fieldNames(); it.hasNext(); ) {
            keys.add(it.next());
        }
        Collections.sort(keys);
        for (String key : keys) {
            JsonNode value = arguments.get(key);
            String text = value == null ? "null"
                    : value.isTextual() ? value.textValue() : value.toString();
            parts.add(key + "=" + text);
        }
        return parts.isEmpty() ? "" : join(", ", parts);
    }

    private static String join(String separator, List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (sb.length() > 0) {
                sb.append(separator);
            }
            sb.append(part);
        }
        return sb.toString();
    }

    /**
     * 单对象详情请求（{@code GET {path}/{vhost}/{name}}）。名字按同一 safeItem 形状
     * 校验后**URL 编码**拼路径——队列/交换机名与列表项同一字符集（拒绝 %、?、#、
     * 控制字符等路径注入面），且 RabbitMQ 名字合法可含 {@code /}（amq.topic 或
     * {@code a/b} 队列），不编码会被 URI 解析吃成多段 → 管理 API 404 → 面板恒
     * 「暂无详列数据」（2026-11-21 波8 兵蚁 P2-2，与 appendVhost 的 vhost 编码同判例）。
     * 非 200/超时/超限统一 null（fail-closed）。
     */
    private String detailRequest(
            String managementBaseUri, String virtualHost, String username,
            char[] password, int timeoutSeconds, String path, String name) {
        if (!safeItem(name)) {
            return null;
        }
        URI base = validateBaseUri(managementBaseUri);
        if (base == null || username == null || username.trim().isEmpty()
                || password == null || password.length == 0) {
            return null;
        }
        URI vhostUri = appendVhost(base, path, virtualHost);
        if (vhostUri == null) {
            return null;
        }
        URI target = append(vhostUri, "/" + encodePathSegment(name));
        return executeForBody(target, username, password);
    }

    /** 绑定请求（{@code GET /api/exchanges/{vhost}/{name}/bindings/source}）。 */
    private String bindingRequest(
            String managementBaseUri, String virtualHost, String username,
            char[] password, int timeoutSeconds, String exchangeName) {
        if (!safeItem(exchangeName)) {
            return null;
        }
        URI base = validateBaseUri(managementBaseUri);
        if (base == null || username == null || username.trim().isEmpty()
                || password == null || password.length == 0) {
            return null;
        }
        URI target = append(appendVhost(base, EXCHANGES_PATH, virtualHost),
                "/" + encodePathSegment(exchangeName) + "/bindings/source");
        return executeForBody(target, username, password);
    }

    /** 共享请求执行（basic auth + 体积上限 + UTF-8 读限），任何失败 null。 */
    private String executeForBody(URI target, String username, char[] password) {
        if (target == null) {
            return null;
        }
        try {
            return restTemplate.execute(target, HttpMethod.GET,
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
                        if (response.getHeaders().getContentLength() > MAX_RESPONSE_BYTES) {
                            return null;
                        }
                        return readLimited(response.getBody());
                    });
        } catch (RuntimeException exception) {
            return null;
        }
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

    /**
     * 队列/交换机名的路径段编码（2026-11-21 波8 兵蚁 P2-2）：名字可含 {@code /} 等
     * 保留字符，不编码会被 {@link URI} 解析吃成多段。与 {@link #appendVhost} 同款
     * （URLEncoder 是表单编码，空格变 + 须还原 %20）；调用方已过 safeItem（% 被拒，
     * 双重编码形态不存在）。
     */
    private static String encodePathSegment(String raw) {
        try {
            return URLEncoder.encode(raw, StandardCharsets.UTF_8.name())
                    .replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException exception) {
            // UTF-8 恒支持，理论不可达；防御路径按 fail-closed 归空（拼不出合法 URI）
            return "";
        }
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
