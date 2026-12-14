package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.yaml.snakeyaml.error.YAMLException;
import io.github.dengmeiluan.infra.common.BizException;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

public class ConfigDocumentDecoder {

    private static final int MAX_CONTENT_BYTES = 1_048_576;
    // The root object counts as depth 1.
    private static final int MAX_NESTING_DEPTH = 64;
    private static final String TOO_LARGE_MESSAGE = "配置文件过大";
    private static final String DUPLICATE_KEY_MESSAGE = "配置键重复";
    private static final String UNSUPPORTED_STRUCTURE_MESSAGE = "配置结构不受支持";
    private static final String UNSUPPORTED_FORMAT_MESSAGE = "配置格式不受支持";
    private static final String PARSE_FAILURE_MESSAGE = "配置文件解析失败";
    private static final String DEPTH_LIMIT_MESSAGE = "配置结构层级过深";

    private final ObjectMapper jsonMapper = mapper(new ObjectMapper());
    private final ObjectMapper yamlMapper = mapper(new ObjectMapper(ConfigYamlSupport.newFactory()));

    public Map<String, String> decode(String format, String content) {
        if (content == null) {
            throw new BizException(PARSE_FAILURE_MESSAGE);
        }
        if (content.getBytes(StandardCharsets.UTF_8).length > MAX_CONTENT_BYTES) {
            throw new BizException(TOO_LARGE_MESSAGE);
        }
        String normalizedFormat = normalizeFormat(format);
        if (!"properties".equals(normalizedFormat)
                && !"json".equals(normalizedFormat)
                && !"yaml".equals(normalizedFormat)
                && !"yml".equals(normalizedFormat)) {
            throw new BizException(UNSUPPORTED_FORMAT_MESSAGE);
        }
        try {
            if ("properties".equals(normalizedFormat)) {
                return decodeProperties(content);
            }
            if ("yaml".equals(normalizedFormat) || "yml".equals(normalizedFormat)) {
                ConfigYamlSupport.validate(content);
            }
            return decodeTree("json".equals(normalizedFormat) ? jsonMapper : yamlMapper, content);
        } catch (DuplicateKeyException exception) {
            throw new BizException(DUPLICATE_KEY_MESSAGE);
        } catch (DepthLimitException exception) {
            throw new BizException(DEPTH_LIMIT_MESSAGE);
        } catch (UnsupportedStructureException exception) {
            throw new BizException(UNSUPPORTED_STRUCTURE_MESSAGE);
        } catch (JsonProcessingException exception) {
            if (isDuplicateFieldFailure(exception)) {
                throw new BizException(DUPLICATE_KEY_MESSAGE);
            }
            throw new BizException(PARSE_FAILURE_MESSAGE);
        } catch (YAMLException exception) {
            if (exception.getMessage() != null && exception.getMessage().startsWith("Nesting Depth exceeded")) {
                throw new BizException(DEPTH_LIMIT_MESSAGE);
            }
            throw new BizException(PARSE_FAILURE_MESSAGE);
        } catch (Exception exception) {
            throw new BizException(PARSE_FAILURE_MESSAGE);
        }
    }

    private Map<String, String> decodeProperties(String content) throws Exception {
        NormalizedProperties properties = new NormalizedProperties();
        properties.load(new StringReader(content));
        return properties.normalizedValues();
    }

    private Map<String, String> decodeTree(ObjectMapper mapper, String content) throws IOException {
        requireDepthWithinLimit(mapper, content);
        JsonNode root = mapper.readTree(content);
        if (root == null || !root.isObject()) {
            throw new UnsupportedStructureException();
        }
        Map<String, String> values = new LinkedHashMap<>();
        flatten(root, "", values);
        return values;
    }

    private void requireDepthWithinLimit(ObjectMapper mapper, String content) throws IOException {
        try (JsonParser parser = mapper.getFactory().createParser(content)) {
            int depth = 0;
            JsonToken token;
            while ((token = parser.nextToken()) != null) {
                if (token == JsonToken.START_OBJECT || token == JsonToken.START_ARRAY) {
                    depth++;
                    if (depth > MAX_NESTING_DEPTH) {
                        throw new DepthLimitException();
                    }
                } else if (token == JsonToken.END_OBJECT || token == JsonToken.END_ARRAY) {
                    depth--;
                }
            }
        }
    }

    private void flatten(JsonNode node, String path, Map<String, String> values) {
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            if (!fields.hasNext()) {
                throw new UnsupportedStructureException();
            }
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                String childPath = path.isEmpty() ? field.getKey() : path + "." + field.getKey();
                flatten(field.getValue(), childPath, values);
            }
            return;
        }
        if (node.isArray() || path.isEmpty()) {
            throw new UnsupportedStructureException();
        }
        if (!node.isValueNode()) {
            throw new UnsupportedStructureException();
        }
        String normalizedKey = normalizeKey(path);
        if (values.containsKey(normalizedKey)) {
            throw new DuplicateKeyException();
        }
        values.put(normalizedKey, node.isNull() ? null : node.asText());
    }

    private String normalizeFormat(String format) {
        if (format == null) {
            return "";
        }
        String normalized = format.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith(".") ? normalized.substring(1) : normalized;
    }

    private static String normalizeKey(String key) {
        return key.toLowerCase(Locale.ROOT);
    }

    private static ObjectMapper mapper(ObjectMapper mapper) {
        mapper.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        mapper.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        return mapper;
    }

    private boolean isDuplicateFieldFailure(JsonProcessingException exception) {
        String message = exception.getOriginalMessage();
        return message != null && message.toLowerCase(Locale.ROOT).contains("duplicate field");
    }

    private static final class NormalizedProperties extends Properties {
        private final Map<String, String> normalizedValues = new LinkedHashMap<>();

        @Override
        public synchronized Object put(Object key, Object value) {
            String normalizedKey = normalizeKey(String.valueOf(key));
            if (normalizedValues.containsKey(normalizedKey)) {
                throw new DuplicateKeyException();
            }
            normalizedValues.put(normalizedKey, String.valueOf(value));
            return super.put(key, value);
        }

        Map<String, String> normalizedValues() {
            return new LinkedHashMap<>(normalizedValues);
        }
    }

    private static final class DuplicateKeyException extends RuntimeException {
    }

    private static final class DepthLimitException extends RuntimeException {
    }

    private static final class UnsupportedStructureException extends RuntimeException {
    }
}
