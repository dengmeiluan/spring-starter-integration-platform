package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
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
 * Elasticsearch {@code _cat} REST read-only enumerator.
 *
 * <p>Queries {@code _cat/indices}, {@code _cat/aliases} and {@code _cat/data_streams}
 * with JSON output. Every failure path returns an empty list (fail closed); no write or
 * cluster-mutation endpoint is ever called.</p>
 */
@Component
public class DefaultInfrastructureElasticsearchCatalogDataPlane implements ElasticsearchCatalogDataPlane {

    /** 2026-09-05 哑剧防线：_cat/segments 失败/空解析留痕（INFO 被 logback 吞）。 */
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(
            DefaultInfrastructureElasticsearchCatalogDataPlane.class);


    private static final String INDICES_PATH = "/_cat/indices?format=json&h=index&expand_wildcards=all";
    /** 2026-09-01 元信息增强：详列（健康/分片/文档数/存储/UUID）。bytes=b 让 store.size 以纯字节数下发（默认人读格式如 225.4kb 过不了数字校验）。 */
    private static final String INDICES_DETAILED_PATH =
            "/_cat/indices?format=json&h=index,health,pri,rep,docs.count,store.size,uuid,creation.date,status&bytes=b&expand_wildcards=all";
    private static final String ALIASES_PATH = "/_cat/aliases?format=json&h=alias";
    private static final String DATA_STREAMS_PATH = "/_cat/data_streams?format=json&h=name";
    /** 2026-09-01 元信息增强：别名→索引计数、数据流代际/后备索引数（_cat h 扩展）。 */
    private static final String ALIASES_DETAILED_PATH = "/_cat/aliases?format=json&h=alias,index";
    private static final String DATA_STREAMS_DETAILED_PATH =
            "/_cat/data_streams?format=json&h=name,generation,backing_indices";
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_ITEMS = 5000;
    private static final int MAX_ITEM_LENGTH = 256;
    private static final Pattern HOST = Pattern.compile(
            "^[a-z0-9](?:[a-z0-9.-]{0,251}[a-z0-9])?$");
    private static final Pattern ES_NAME = Pattern.compile(
            "^[a-zA-Z0-9._\\-]{1,255}$");

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DefaultInfrastructureElasticsearchCatalogDataPlane() {
        this(new RestTemplate(new NoRedirectRequestFactory()));
    }

    DefaultInfrastructureElasticsearchCatalogDataPlane(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
        this.restTemplate.getMessageConverters().add(0,
                new StringHttpMessageConverter(StandardCharsets.UTF_8));
    }

    @Override
    public List<String> listIndices(
            String baseUri, String username, char[] password, int timeoutSeconds) {
        return request(baseUri, username, password, timeoutSeconds, INDICES_PATH, "index");
    }

    /** 2026-09-01 元信息增强：详列版本，JSON 行逐条映射为属性 KV。 */
    @Override
    public java.util.List<java.util.Map<String, String>> listIndicesDetailed(
            String baseUri, String username, char[] password, int timeoutSeconds) {
        String body = requestRaw(baseUri, username, password, timeoutSeconds, INDICES_DETAILED_PATH);
        if (body == null) {
            return java.util.Collections.emptyList();
        }
        try {
            return parseDetailedIndexRows(body);
        } catch (java.io.IOException exception) {
            return java.util.Collections.emptyList();
        }
    }

    @Override
    public java.util.Map<String, String> getIndexRow(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        if (index == null || !ES_NAME.matcher(index).matches()) {
            return java.util.Collections.emptyMap();
        }
        String path = "/_cat/indices/" + index
                + "?format=json&h=index,health,pri,rep,docs.count,store.size,uuid,creation.date,status&bytes=b";
        String body = requestRaw(baseUri, username, password, timeoutSeconds, path);
        if (body == null) {
            return java.util.Collections.emptyMap();
        }
        try {
            java.util.List<java.util.Map<String, String>> rows = parseDetailedIndexRows(body);
            for (java.util.Map<String, String> row : rows) {
                if (index.equals(row.get("index"))) {
                    return row;
                }
            }
            return rows.isEmpty() ? java.util.Collections.emptyMap() : rows.get(0);
        } catch (java.io.IOException exception) {
            return java.util.Collections.emptyMap();
        }
    }

    @Override
    public java.util.Map<String, String> getIndexSettings(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        if (index == null || !ES_NAME.matcher(index).matches()) {
            return java.util.Collections.emptyMap();
        }
        String body = requestRaw(baseUri, username, password, timeoutSeconds, "/" + index + "/_settings");
        if (body == null) {
            return java.util.Collections.emptyMap();
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isObject()) {
                return java.util.Collections.emptyMap();
            }
            JsonNode indexNode = root.get(index);
            if (indexNode == null && root.fields().hasNext()) {
                indexNode = root.fields().next().getValue();
            }
            if (indexNode == null || !indexNode.isObject()) {
                return java.util.Collections.emptyMap();
            }
            JsonNode settingsIndex = indexNode.path("settings").path("index");
            if (settingsIndex == null || !settingsIndex.isObject()) {
                return java.util.Collections.emptyMap();
            }
            java.util.Map<String, String> result = new java.util.LinkedHashMap<>();
            copyNumericField(settingsIndex, "number_of_shards", "number_of_shards", result);
            copyNumericField(settingsIndex, "number_of_replicas", "number_of_replicas", result);
            copyField(settingsIndex, "refresh_interval", result);
            return result.isEmpty()
                    ? java.util.Collections.emptyMap()
                    : java.util.Collections.unmodifiableMap(result);
        } catch (java.io.IOException exception) {
            return java.util.Collections.emptyMap();
        }
    }

    private java.util.List<java.util.Map<String, String>> parseDetailedIndexRows(String body)
            throws java.io.IOException {
        JsonNode root = objectMapper.readTree(body);
        if (root == null || !root.isArray() || root.size() > MAX_ITEMS) {
            return java.util.Collections.emptyList();
        }
        java.util.List<java.util.Map<String, String>> result = new java.util.ArrayList<>();
        java.util.Set<String> unique = new java.util.HashSet<>();
        for (JsonNode item : root) {
            JsonNode nameNode = item.get("index");
            if (nameNode == null || !nameNode.isTextual()) {
                continue;
            }
            String name = nameNode.textValue();
            if (name == null || !safeName(name) || !unique.add(name)) {
                continue;
            }
            java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
            row.put("index", name);
            JsonNode healthNode = item.get("health");
            if (healthNode != null && healthNode.isTextual()
                    && !healthNode.textValue().isEmpty()) {
                row.put("health", healthNode.textValue()
                        .toUpperCase(java.util.Locale.ROOT));
            }
            copyNumericField(item, "pri", "primaryShards", row);
            copyNumericField(item, "rep", "replicaShards", row);
            copyNumericField(item, "docs.count", "docsCount", row);
            copyNumericField(item, "store.size", "storeSize", row);
            copyField(item, "uuid", row);
            copyNumericField(item, "creation.date", "creationDate", row);
            JsonNode statusNode = item.get("status");
            if (statusNode != null && statusNode.isTextual()
                    && !statusNode.textValue().isEmpty()) {
                row.put("status", statusNode.textValue()
                        .toUpperCase(java.util.Locale.ROOT));
            }
            result.add(row);
        }
        return result;
    }

    private void copyField(JsonNode item, String field, java.util.Map<String, String> target) {
        JsonNode value = item.get(field);
        if (value != null && value.isTextual() && !value.textValue().isEmpty()) {
            target.put(field, value.textValue());
        }
    }

    private void copyNumericField(JsonNode item, String source, String targetName,
                                  java.util.Map<String, String> target) {
        JsonNode value = item.get(source);
        if (value == null) {
            return;
        }
        // _cat JSON 的数字列以字符串形态下发（"pri":"1"），数字/文本两种节点都接受
        if (value.isNumber()) {
            target.put(targetName, String.valueOf(value.asLong()));
        } else if (value.isTextual() && value.asText().trim().matches("\\d+")) {
            target.put(targetName, value.asText().trim());
        }
    }

    private String requestRaw(
            String baseUri, String username, char[] password, int timeoutSeconds, String path) {
        return requestRawWithLimit(baseUri, username, password, timeoutSeconds, path, MAX_RESPONSE_BYTES);
    }

    private String requestRawWithLimit(
            String baseUri, String username, char[] password, int timeoutSeconds, String path, int maxBytes) {
        List<URI> bases = validateBaseUris(baseUri);
        if (bases.isEmpty()) {
            return null;
        }
        Integer previousTimeout = NoRedirectRequestFactory.TIMEOUT_OVERRIDE_MS.get();
        if (timeoutSeconds > 0) {
            NoRedirectRequestFactory.TIMEOUT_OVERRIDE_MS.set(Integer.valueOf(timeoutSeconds * 1000));
        }
        try {
            for (URI base : bases) {
                InfrastructureCancelContext.checkCancelled();
                URI requestUri = append(base, path);
                if (requestUri == null) {
                    continue;
                }
                try {
                    String body = restTemplate.execute(requestUri, HttpMethod.GET,
                            request -> {
                                if (username != null && !username.trim().isEmpty()
                                        && password != null && password.length > 0) {
                                    request.getHeaders().setBasicAuth(
                                            username, new String(password), StandardCharsets.UTF_8);
                                }
                                request.getHeaders().setAccept(
                                        Collections.singletonList(
                                                org.springframework.http.MediaType.APPLICATION_JSON));
                            },
                            response -> {
                                if (!response.getStatusCode().isSameCodeAs(HttpStatus.OK)) {
                                    return null;
                                }
                                long contentLength = response.getHeaders().getContentLength();
                                if (contentLength > maxBytes) {
                                    return null;
                                }
                                return readLimited(response.getBody(), maxBytes);
                            });
                    if (body != null) {
                        return body;
                    }
                } catch (RuntimeException exception) {
                    // 多节点 fail-over：当前节点不可达/非 200 时继续尝试下一个节点
                }
            }
            return null;
        } finally {
            if (previousTimeout == null) {
                NoRedirectRequestFactory.TIMEOUT_OVERRIDE_MS.remove();
            } else {
                NoRedirectRequestFactory.TIMEOUT_OVERRIDE_MS.set(previousTimeout);
            }
        }
    }

    @Override
    public List<String> listAliases(
            String baseUri, String username, char[] password, int timeoutSeconds) {
        return request(baseUri, username, password, timeoutSeconds, ALIASES_PATH, "alias");
    }

    /** 2026-09-01 元信息增强：别名→所属索引计数（同一 alias 多 index 时计总数）。 */
    @Override
    public java.util.List<java.util.Map<String, String>> listAliasesDetailed(
            String baseUri, String username, char[] password, int timeoutSeconds) {
        String body = requestRaw(baseUri, username, password, timeoutSeconds, ALIASES_DETAILED_PATH);
        if (body == null) {
            return java.util.Collections.emptyList();
        }
        // _cat/aliases 每行是「alias→index」对：按 alias 聚合 index 计数
        java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root != null && root.isArray() && root.size() <= MAX_ITEMS) {
                for (JsonNode item : root) {
                    JsonNode aliasNode = item.get("alias");
                    JsonNode indexNode = item.get("index");
                    if (aliasNode == null || !aliasNode.isTextual()
                            || indexNode == null || !indexNode.isTextual()) {
                        continue;
                    }
                    counts.merge(aliasNode.textValue(), 1, Integer::sum);
                }
            }
        } catch (java.io.IOException exception) {
            return java.util.Collections.emptyList();
        }
        java.util.List<java.util.Map<String, String>> result = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, Integer> entry : counts.entrySet()) {
            java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
            row.put("alias", entry.getKey());
            row.put("indexCount", String.valueOf(entry.getValue()));
            result.add(row);
        }
        return result;
    }

    /** 2026-09-01 元信息增强：数据流代际/后备索引数（_cat h 扩展）。 */
    @Override
    public java.util.List<java.util.Map<String, String>> listDataStreamsDetailed(
            String baseUri, String username, char[] password, int timeoutSeconds) {
        String body = requestRaw(baseUri, username, password, timeoutSeconds, DATA_STREAMS_DETAILED_PATH);
        if (body == null) {
            return java.util.Collections.emptyList();
        }
        java.util.List<java.util.Map<String, String>> result = new java.util.ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root != null && root.isArray() && root.size() <= MAX_ITEMS) {
                for (JsonNode item : root) {
                    JsonNode nameNode = item.get("name");
                    if (nameNode == null || !nameNode.isTextual()) {
                        continue;
                    }
                    java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                    row.put("name", nameNode.textValue());
                    JsonNode generation = item.get("generation");
                    if (generation != null && generation.isTextual()) {
                        row.put("generation", generation.textValue());
                    }
                    JsonNode backing = item.get("backing_indices");
                    if (backing != null && backing.isTextual()) {
                        row.put("backingIndexCount",
                                String.valueOf(backing.textValue().split(",").length));
                    }
                    result.add(row);
                }
            }
        } catch (java.io.IOException exception) {
            return java.util.Collections.emptyList();
        }
        return result;
    }

    @Override
    public List<String> listDataStreams(
            String baseUri, String username, char[] password, int timeoutSeconds) {
        return request(baseUri, username, password, timeoutSeconds, DATA_STREAMS_PATH, "name");
    }

    private List<String> request(
            String baseUri, String username, char[] password, int timeoutSeconds,
            String path, String field) {
        String body = requestRaw(baseUri, username, password, timeoutSeconds, path);
        if (body == null) {
            return Collections.emptyList();
        }
        return parse(body, field);
    }

    /** 定义区：mapping/definition 响应上限（2 MB，与 MAX_RESPONSE_BYTES 对齐）。 */
    private static final int MAX_MAPPING_BYTES = 2 * 1024 * 1024;

    @Override
    public String getMapping(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        // 索引名按 ES 命名字符集校验（防路径注入）
        if (index == null || !ES_NAME.matcher(index).matches()) {
            return null;
        }
        return requestRawWithLimit(baseUri, username, password, timeoutSeconds,
                "/" + index + "/_mapping", MAX_MAPPING_BYTES);
    }

    @Override
    public String getIndexDefinition(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        // 索引名按 ES 命名字符集校验（防路径注入）
        if (index == null || !ES_NAME.matcher(index).matches()) {
            return null;
        }
        // 1.0.19：单一 GET /{index} 同时含 mappings+settings（支持多节点 fail-over）
        String body = requestRawWithLimit(baseUri, username, password, timeoutSeconds,
                "/" + index, MAX_MAPPING_BYTES);
        if (body == null) {
            return null;
        }
        return extractDefinition(body, index);
    }

    /** 2026-09-04 面板：单索引分片路由表（_cat/shards/{index}）。 */
    @Override
    public java.util.List<java.util.Map<String, String>> listShardsForIndex(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        if (index == null || !ES_NAME.matcher(index).matches()) {
            return java.util.Collections.emptyList();
        }
        String body = requestRaw(baseUri, username, password, timeoutSeconds,
                "/_cat/shards/" + index + "?format=json&h=shard,prirep,state,docs,store,node,ip");
        if (body == null) {
            return java.util.Collections.emptyList();
        }
        return copyRows(body, "shard", "prirep", "state", "docs", "store", "node", "ip");
    }

    /**
     * P0-5 修复：单索引的别名必须走 {@code GET /{index}/_alias}（而非 {@code /_cat/aliases/{index}}，
     * 后者路径参数语义是 alias 名称而不是 index 名称，会导致索引别名恒空或错配）。
     */
    @Override
    public java.util.List<java.util.Map<String, String>> listAliasesForIndex(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        if (index == null || !ES_NAME.matcher(index).matches()) {
            return java.util.Collections.emptyList();
        }
        String body = requestRaw(baseUri, username, password, timeoutSeconds, "/" + index + "/_alias");
        if (body == null) {
            return java.util.Collections.emptyList();
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isObject()) {
                return java.util.Collections.emptyList();
            }
            java.util.List<java.util.Map<String, String>> rows = new java.util.ArrayList<>();
            java.util.Iterator<java.util.Map.Entry<String, JsonNode>> indexFields = root.fields();
            while (indexFields.hasNext()) {
                java.util.Map.Entry<String, JsonNode> idxEntry = indexFields.next();
                String resolvedIndex = idxEntry.getKey();
                JsonNode aliasesNode = idxEntry.getValue() == null ? null : idxEntry.getValue().get("aliases");
                if (aliasesNode == null || !aliasesNode.isObject()) {
                    continue;
                }
                java.util.List<String> aliasNames = new java.util.ArrayList<>();
                for (java.util.Iterator<String> aliasIt = aliasesNode.fieldNames(); aliasIt.hasNext(); ) {
                    String aliasName = aliasIt.next();
                    if (aliasName != null && !aliasName.isEmpty()) {
                        aliasNames.add(aliasName);
                    }
                }
                Collections.sort(aliasNames);
                for (String aliasName : aliasNames) {
                    if (rows.size() >= MAX_ITEMS) {
                        break;
                    }
                    java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                    row.put("alias", aliasName);
                    row.put("index", resolvedIndex);
                    rows.add(row);
                }
            }
            return rows;
        } catch (IOException exception) {
            return java.util.Collections.emptyList();
        }
    }

    /** 2026-09-05 面板：单索引 segment 明细（_cat/segments/{index}?bytes=b——原始字节）。 */
    @Override
    public java.util.List<java.util.Map<String, String>> listSegmentsForIndex(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        if (index == null || !ES_NAME.matcher(index).matches()) {
            return java.util.Collections.emptyList();
        }
        String body = requestRaw(baseUri, username, password, timeoutSeconds,
                "/_cat/segments/" + index + "?format=json&bytes=b"
                        + "&h=shard,prirep,segment,docs.count,size,size.memory,version");
        if (body == null) {
            log.warn("[ES-SEGMENTS] request failed (non-200/timeout/oversize) index={} baseUri={}",
                    index, baseUri);
            return java.util.Collections.emptyList();
        }
        java.util.List<java.util.Map<String, String>> rows = copyRows(body, "shard", "prirep",
                "segment", "docs.count", "size", "size.memory", "version");
        if (rows.isEmpty()) {
            log.warn("[ES-SEGMENTS] parse produced no rows index={} bodyHead={}",
                    index, body.substring(0, Math.min(200, body.length())));
        }
        return rows;
    }

    /** 2026-11-21 波8 R166 B4 面板：单别名的目标索引行（_cat/aliases/{alias}）。 */
    @Override
    public java.util.List<java.util.Map<String, String>> listIndicesForAlias(
            String baseUri, String username, char[] password, int timeoutSeconds, String alias) {
        if (alias == null || !ES_NAME.matcher(alias).matches()) {
            return java.util.Collections.emptyList();
        }
        String body = requestRaw(baseUri, username, password, timeoutSeconds,
                "/_cat/aliases/" + alias + "?format=json&h=alias,index,filter");
        if (body == null) {
            return java.util.Collections.emptyList();
        }
        return copyRows(body, "alias", "index", "filter");
    }

    /** 2026-11-21 波8 R166 B4 面板：单数据流详情（_cat/data_streams/{name}，首行口径）。 */
    @Override
    public java.util.Map<String, String> getDataStreamDetail(
            String baseUri, String username, char[] password, int timeoutSeconds, String dataStream) {
        if (dataStream == null || !ES_NAME.matcher(dataStream).matches()) {
            return java.util.Collections.emptyMap();
        }
        String body = requestRaw(baseUri, username, password, timeoutSeconds,
                "/_cat/data_streams/" + dataStream
                        + "?format=json&h=name,generation,timestamp_field,backing_indices");
        if (body == null) {
            return java.util.Collections.emptyMap();
        }
        java.util.List<java.util.Map<String, String>> rows =
                copyRows(body, "name", "generation", "timestamp_field", "backing_indices");
        return rows.isEmpty() ? java.util.Collections.emptyMap() : rows.get(0);
    }

    /** 2026-11-21 波10 R183：集群健康白名单行（_cluster/health 四键 + GET / 的 version 一键）。 */
    @Override
    public java.util.Map<String, String> getClusterHealth(
            String baseUri, String username, char[] password, int timeoutSeconds) {
        String healthBody = requestRaw(baseUri, username, password, timeoutSeconds, "/_cluster/health");
        String rootBody = requestRaw(baseUri, username, password, timeoutSeconds, "/");
        if (healthBody == null) {
            // status/节点数/分片数全部来自 _cluster/health——该请求失败即无集群级判定
            return java.util.Collections.emptyMap();
        }
        try {
            JsonNode health = objectMapper.readTree(healthBody);
            if (health == null || !health.isObject()) {
                return java.util.Collections.emptyMap();
            }
            java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
            copyField(health, "cluster_name", row);
            JsonNode status = health.get("status");
            if (status != null && status.isTextual() && !status.textValue().isEmpty()) {
                row.put("status", status.textValue()
                        .toUpperCase(java.util.Locale.ROOT));
            }
            copyNumericField(health, "number_of_nodes", "numberOfNodes", row);
            copyNumericField(health, "active_shards", "activeShards", row);
            // version 只在 GET / 根端点（_cluster/health 无该键）；失败只缺这一键
            if (rootBody != null) {
                JsonNode root = objectMapper.readTree(rootBody);
                JsonNode number = root == null ? null : root.path("version").get("number");
                if (number != null && number.isTextual() && !number.textValue().isEmpty()) {
                    row.put("version", number.textValue());
                }
            }
            return row.isEmpty()
                    ? java.util.Collections.emptyMap() : java.util.Collections.unmodifiableMap(row);
        } catch (java.io.IOException exception) {
            return java.util.Collections.emptyMap();
        }
    }

    /** _cat JSON 行→保序 KV 行拷贝（仅收文本/数字列，行数超限整体拒绝——fail-closed 同族）。 */
    private java.util.List<java.util.Map<String, String>> copyRows(
            String body, String... fields) {
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isArray() || root.size() > MAX_ITEMS) {
                return java.util.Collections.emptyList();
            }
            java.util.List<java.util.Map<String, String>> result = new java.util.ArrayList<>();
            for (JsonNode item : root) {
                java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                for (String field : fields) {
                    JsonNode value = item.get(field);
                    if (value == null || value.isNull()) {
                        continue;
                    }
                    String text = value.isTextual()
                            ? value.textValue() : String.valueOf(value.asLong());
                    if (!text.isEmpty()) {
                        row.put(field, text);
                    }
                }
                if (!row.isEmpty()) {
                    result.add(row);
                }
            }
            return result;
        } catch (java.io.IOException exception) {
            return java.util.Collections.emptyList();
        }
    }

    /** GET /{index} 响应中提取该索引的 mappings+settings 子树，pretty-print 为定义文本。 */
    String extractDefinition(String body, String index) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode indexNode = root == null ? null : root.get(index);
            if (indexNode == null || !indexNode.isObject()) {
                return null;
            }
            com.fasterxml.jackson.databind.node.ObjectNode definition =
                    objectMapper.createObjectNode();
            if (indexNode.has("mappings")) {
                definition.set("mappings", indexNode.get("mappings"));
            }
            if (indexNode.has("settings")) {
                definition.set("settings", indexNode.get("settings"));
            }
            if (definition.size() == 0) {
                return null;
            }
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(definition);
        } catch (IOException exception) {
            return null;
        }
    }

    private List<String> parse(String body, String field) {
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isArray() || root.size() > MAX_ITEMS) {
                return Collections.emptyList();
            }
            List<String> result = new ArrayList<>();
            Set<String> unique = new HashSet<>();
            for (JsonNode item : root) {
                JsonNode value = item.get(field);
                if (value == null || !value.isTextual()) {
                    continue;
                }
                String name = value.textValue();
                if (name == null || !safeName(name) || !unique.add(name)) {
                    continue;
                }
                result.add(name);
            }
            Collections.sort(result);
            return Collections.unmodifiableList(result);
        } catch (RuntimeException | IOException exception) {
            return Collections.emptyList();
        }
    }

    private static boolean safeName(String value) {
        return value != null && value.length() <= MAX_ITEM_LENGTH
                && value.equals(Normalizer.normalize(value, Normalizer.Form.NFC))
                && ES_NAME.matcher(value).matches();
    }

    private static List<URI> validateBaseUris(String value) {
        if (value == null || value.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String[] parts = value.split(",");
        List<URI> result = new ArrayList<>(parts.length);
        for (String part : parts) {
            URI uri = validateBaseUri(part.trim());
            if (uri != null) {
                result.add(uri);
            }
        }
        return result;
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

    private static String readLimited(InputStream input) throws IOException {
        return readLimited(input, MAX_RESPONSE_BYTES);
    }

    /** 1.0.5：上限可配（mapping 512KB / cat 列表 128KB）。 */
    private static String readLimited(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() + count > maxBytes) {
                throw new IOException("response too large");
            }
            output.write(buffer, 0, count);
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    static final class NoRedirectRequestFactory extends SimpleClientHttpRequestFactory {
        private static final int DEFAULT_TIMEOUT_MS = 10_000;
        static final ThreadLocal<Integer> TIMEOUT_OVERRIDE_MS = new ThreadLocal<Integer>();
        private final ThreadLocal<java.net.HttpURLConnection> currentConnection =
                new ThreadLocal<java.net.HttpURLConnection>();

        NoRedirectRequestFactory() {
            setConnectTimeout(DEFAULT_TIMEOUT_MS);
            setReadTimeout(DEFAULT_TIMEOUT_MS);
        }

        @Override
        protected void prepareConnection(java.net.HttpURLConnection connection, String httpMethod)
                throws IOException {
            super.prepareConnection(connection, httpMethod);
            connection.setInstanceFollowRedirects(false);
            Integer overrideMs = TIMEOUT_OVERRIDE_MS.get();
            int preferred = overrideMs != null && overrideMs.intValue() > 0
                    ? overrideMs.intValue() : DEFAULT_TIMEOUT_MS;
            int bounded = InfrastructureCancelContext.boundTimeoutMillis(preferred);
            connection.setConnectTimeout(bounded);
            connection.setReadTimeout(bounded);
            currentConnection.set(connection);
        }

        @Override
        public org.springframework.http.client.ClientHttpRequest createRequest(
                URI uri, HttpMethod httpMethod) throws IOException {
            InfrastructureCancelContext.checkCancelled();
            currentConnection.remove();
            final org.springframework.http.client.ClientHttpRequest delegate =
                    super.createRequest(uri, httpMethod);
            final java.net.HttpURLConnection conn = currentConnection.get();
            currentConnection.remove();
            return new org.springframework.http.client.ClientHttpRequest() {
                @Override
                public org.springframework.http.client.ClientHttpResponse execute() throws IOException {
                    try (InfrastructureCancelContext.Scope ignored =
                            InfrastructureCancelContext.registerHttpConnection(conn)) {
                        InfrastructureCancelContext.checkCancelled();
                        return delegate.execute();
                    }
                }

                @Override
                public java.io.OutputStream getBody() throws IOException {
                    return delegate.getBody();
                }

                @Override
                public HttpMethod getMethod() {
                    return delegate.getMethod();
                }

                @Override
                public URI getURI() {
                    return delegate.getURI();
                }

                @Override
                public java.util.Map<String, Object> getAttributes() {
                    return delegate.getAttributes();
                }

                @Override
                public org.springframework.http.HttpHeaders getHeaders() {
                    return delegate.getHeaders();
                }
            };
        }
    }
}
