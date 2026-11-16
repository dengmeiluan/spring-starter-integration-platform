package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Milvus REST API read-only enumerator.
 *
 * <p>Queries {@code POST /v2/vectordb/collections/list} with HTTP basic auth.
 * Every failure path returns an empty list (fail closed); no write endpoint
 * is ever called.</p>
 */
@Component
public class DefaultInfrastructureMilvusCatalogDataPlane implements MilvusCatalogDataPlane {

    private static final Logger log =
            LoggerFactory.getLogger(DefaultInfrastructureMilvusCatalogDataPlane.class);

    private static final String COLLECTIONS_PATH = "/v2/vectordb/collections/list";
    private static final String DESCRIBE_PATH = "/v2/vectordb/collections/describe";
    private static final String STATS_PATH = "/v2/vectordb/collections/get_stats";
    private static final String LOAD_STATE_PATH = "/v2/vectordb/collections/get_load_state";
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final int MAX_ITEMS = 2000;
    private static final int MAX_ITEM_LENGTH = 256;

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DefaultInfrastructureMilvusCatalogDataPlane() {
        this(new RestTemplate(new NoRedirectRequestFactory()));
    }

    DefaultInfrastructureMilvusCatalogDataPlane(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
        this.restTemplate.getMessageConverters().add(0,
                new StringHttpMessageConverter(StandardCharsets.UTF_8));
    }

    @Override
    public List<String> listCollections(
            String baseUri,
            String username,
            char[] password,
            int timeoutSeconds) {
        if (baseUri == null || baseUri.trim().isEmpty()
                || username == null || username.trim().isEmpty()
                || password == null || password.length == 0) {
            return Collections.emptyList();
        }
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set(HttpHeaders.AUTHORIZATION,
                    basicAuth(username, password));
            String payload = "{}";
            String body = restTemplate.exchange(
                    baseUri + COLLECTIONS_PATH,
                    HttpMethod.POST,
                    new HttpEntity<>(payload, headers),
                    String.class).getBody();
            return parseCollections(body);
        } catch (RuntimeException exception) {
            return Collections.emptyList();
        }
    }

    @Override
    public List<java.util.Map<String, String>> listCollectionsDetailed(
            String baseUri,
            String username,
            char[] password,
            int timeoutSeconds) {
        List<String> names = listCollections(baseUri, username, password, timeoutSeconds);
        if (names.isEmpty()) {
            return Collections.emptyList();
        }
        // describe（向量维度）+ get_stats（行数）各一次轻量只读调用；
        // 单 collection 失败仅缺对应属性，行不丢。
        List<java.util.Map<String, String>> result = new ArrayList<>();
        for (String name : names) {
            java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
            row.put("name", name);
            String dimension = describeDimension(baseUri, username, password, name);
            if (dimension != null) {
                row.put("dimension", dimension);
            }
            String rowCount = statsRowCount(baseUri, username, password, name);
            if (rowCount != null) {
                row.put("rowCount", rowCount);
            }
            result.add(row);
        }
        return result;
    }

    /** 2026-09-04 面板：collection schema 字段行（describe 全量 fields，非仅向量维）。 */
    @Override
    public java.util.List<java.util.Map<String, String>> describeCollectionFields(
            String baseUri,
            String username,
            char[] password,
            int timeoutSeconds,
            String collectionName) {
        if (collectionName == null || !safeChars(collectionName.trim())) {
            return java.util.Collections.emptyList();
        }
        String body = postJson(baseUri, DESCRIBE_PATH, username, password,
                "{\"collectionName\":\"" + collectionName.trim() + "\"}");
        if (body == null) {
            log.warn("[MILVUS-PANEL] describe_fields request failed collection={}",
                    collectionName);
            return java.util.Collections.emptyList();
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || root.path("code").asInt(-1) != 0) {
                log.warn("[MILVUS-PANEL] describe_fields code={} message={} collection={}",
                        root == null ? -1 : root.path("code").asInt(-1),
                        root == null ? "" : root.path("message").asText(""),
                        collectionName);
                return java.util.Collections.emptyList();
            }
            JsonNode fields = root.path("data").path("fields");
            if (fields == null || !fields.isArray() || fields.size() > MAX_ITEMS) {
                return java.util.Collections.emptyList();
            }
            java.util.List<java.util.Map<String, String>> rows = new ArrayList<>();
            for (JsonNode field : fields) {
                java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                String name = field.path("name").asText("");
                if (name.isEmpty()) {
                    continue;
                }
                row.put("field", name);
                row.put("type", field.path("type").asText("—"));
                JsonNode params = field.path("params");
                JsonNode dim = params == null ? null : params.get("dimension");
                row.put("dimension",
                        dim == null || dim.isNull() ? "—" : dim.asText("—"));
                JsonNode primary = root.path("data").path("primaryFieldName");
                row.put("primary", name.equals(primary.asText(""))
                        ? "是" : "");
                rows.add(row);
            }
            return rows;
        } catch (java.io.IOException exception) {
            return java.util.Collections.emptyList();
        }
    }

    /** 2026-09-04 面板：加载状态（get_load_state 的 data.state），fail-closed null。 */
    @Override
    public String getLoadState(
            String baseUri,
            String username,
            char[] password,
            int timeoutSeconds,
            String collectionName) {
        if (collectionName == null || !safeChars(collectionName.trim())) {
            return null;
        }
        String body = postJson(baseUri, LOAD_STATE_PATH, username, password,
                "{\"collectionName\":\"" + collectionName.trim() + "\"}");
        if (body == null) {
            log.warn("[MILVUS-PANEL] load_state request failed collection={}",
                    collectionName);
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || root.path("code").asInt(-1) != 0) {
                log.warn("[MILVUS-PANEL] load_state code={} message={} collection={}",
                        root == null ? -1 : root.path("code").asInt(-1),
                        root == null ? "" : root.path("message").asText(""),
                        collectionName);
                return null;
            }
            // 阿里云托管版实测形状：data.loadState=LoadStateLoaded（2026-09-04 产线实证）
            JsonNode loadStateNode = root.path("data").path("loadState");
            if (loadStateNode.isTextual() && !loadStateNode.asText().isEmpty()) {
                return loadStateNode.asText();
            }
            String state = root.path("data").path("state").asText(null);
            if (state == null || state.isEmpty()) {
                // 形状观测：code=0 但 state 缺失（托管版响应形状差异归因）
                log.warn("[MILVUS-PANEL] load_state ok but state missing collection={} data={}",
                        collectionName,
                        root.path("data").toString().substring(0,
                                Math.min(300, root.path("data").toString().length())));
                return null;
            }
            return state;
        } catch (java.io.IOException exception) {
            log.warn("[MILVUS-PANEL] load_state parse failed collection={} reason={}",
                    collectionName, exception.getMessage());
            return null;
        }
    }

    private String describeDimension(
            String baseUri, String username, char[] password, String collectionName) {
        String body = postJson(baseUri, DESCRIBE_PATH, username, password,
                "{\"collectionName\":\"" + collectionName + "\"}");
        if (body == null) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode fields = root == null ? null : root.path("data").path("fields");
            if (fields == null || !fields.isArray()) {
                return null;
            }
            for (JsonNode field : fields) {
                String type = field.path("type").asText("");
                JsonNode params = field.path("params");
                JsonNode dim = params == null ? null : params.get("dimension");
                if (dim != null && !dim.isNull()
                        && (type.contains("Vector") || type.contains("Binary"))) {
                    String value = dim.asText("").trim();
                    if (!value.isEmpty()) {
                        return value;
                    }
                }
            }
            return null;
        } catch (java.io.IOException exception) {
            return null;
        }
    }

    private String statsRowCount(
            String baseUri, String username, char[] password, String collectionName) {
        String body = postJson(baseUri, STATS_PATH, username, password,
                "{\"collectionName\":\"" + collectionName + "\"}");
        if (body == null) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || root.path("code").asInt(-1) != 0) {
                return null;
            }
            JsonNode data = root.path("data");
            // 阿里云托管版实测形状：data 直接带 rowCount（2026-09-04 产线 409 万行实证）
            JsonNode rowCountCamel = data == null ? null : data.get("rowCount");
            if (rowCountCamel != null && rowCountCamel.isNumber()) {
                return String.valueOf(rowCountCamel.asLong());
            }
            JsonNode rowCount = data == null ? null : data.get("row_count");
            if (rowCount != null && rowCount.isNumber()) {
                return String.valueOf(rowCount.asLong());
            }
            JsonNode stats = data == null ? null : data.get("stats");
            if (stats != null && stats.isArray()) {
                for (JsonNode item : stats) {
                    if ("row_count".equals(item.path("name").asText(""))) {
                        return item.path("value").asText(null);
                    }
                }
            }
            // 形状观测：code=0 但行数不可提取（托管版响应形状差异归因）
            log.warn("[MILVUS-PANEL] stats ok but rowCount missing collection={} data={}",
                    collectionName,
                    data == null ? "null" : data.toString().substring(0,
                            Math.min(300, data.toString().length())));
            return null;
        } catch (java.io.IOException exception) {
            return null;
        }
    }

    private String postJson(
            String baseUri, String path, String username, char[] password,
            String payload) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set(HttpHeaders.AUTHORIZATION, basicAuth(username, password));
            return restTemplate.exchange(
                    baseUri + path,
                    HttpMethod.POST,
                    new HttpEntity<>(payload, headers),
                    String.class).getBody();
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private List<String> parseCollections(String body) {
        if (body == null || body.length() > MAX_RESPONSE_BYTES) {
            // 哑剧防线（第十六轮）：面板依赖本方法，失败必须留痕原因
            log.warn("[MILVUS-PANEL] list response unavailable (null or oversize)");
            return Collections.emptyList();
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isObject()) {
                log.warn("[MILVUS-PANEL] list response is not an object");
                return Collections.emptyList();
            }
            int code = root.path("code").asInt(-1);
            if (code != 0) {
                log.warn("[MILVUS-PANEL] list code={} message={}", code,
                        root.path("message").asText(""));
                return Collections.emptyList();
            }
            JsonNode data = root.get("data");
            // 形状兼容：v2 老版本 data 为名字数组；部分版本包装为 data.collections 数组
            if (data != null && data.isObject() && data.has("collections")) {
                data = data.get("collections");
            }
            if (data == null || !data.isArray()) {
                log.warn("[MILVUS-PANEL] list data is not an array (shape changed?)");
                return Collections.emptyList();
            }
            List<String> names = new ArrayList<>();
            for (JsonNode item : data) {
                if (names.size() >= MAX_ITEMS) {
                    break;
                }
                String name = item.isTextual() ? item.asText()
                        : item.path("collection_name").asText(null);
                if (name == null) {
                    continue;
                }
                String normalized = name.trim();
                if (normalized.isEmpty() || normalized.length() > MAX_ITEM_LENGTH
                        || !safeChars(normalized)) {
                    continue;
                }
                names.add(normalized);
            }
            return names;
        } catch (java.io.IOException exception) {
            return Collections.emptyList();
        } catch (RuntimeException exception) {
            return Collections.emptyList();
        }
    }

    private static boolean safeChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean alnum = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9');
            if (!alnum && c != '_' && c != '-' && c != '.' && c != ' ') {
                return false;
            }
        }
        return true;
    }

    private static String basicAuth(String username, char[] password) {
        String credentials = username + ":" + new String(password);
        return "Basic " + Base64.getEncoder()
                .encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    static final class NoRedirectRequestFactory extends SimpleClientHttpRequestFactory {
        NoRedirectRequestFactory() {
            setConnectTimeout(3_000);
            setReadTimeout(3_000);
        }
    }
}
