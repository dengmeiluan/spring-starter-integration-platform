package io.github.dengmeiluan.infra.registry;

import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Single fact source describing every infrastructure product the connection
 * center understands. Parsing support, verification support, architecture
 * labels, and credential allowlists must be read from here instead of local
 * hardcoded sets so the answers cannot drift apart.
 */
@Component
public final class InfrastructureProductCapabilityRegistry {

    public static final String UNKNOWN_PRODUCT_KEY = "UNKNOWN";

    private static final String PROOF_SQL_CATALOG = "SQL_CATALOG";
    private static final String PROOF_ACL_METADATA = "ACL_METADATA";
    private static final String PROOF_UNVERIFIABLE = "UNVERIFIABLE";

    private final Map<String, InfrastructureProductDescriptor> descriptors;
    private final Set<String> productKeys;

    public InfrastructureProductCapabilityRegistry() {
        Map<String, InfrastructureProductDescriptor> registrations = new LinkedHashMap<>();
        List<String> sqlDatabaseReveal = Collections.singletonList("password");
        List<String> sqlDatabaseCopy = Arrays.asList(
                "CONNECTION_URL", "PASSWORD", "USERNAME_PASSWORD", "READ_WRITE_PROPERTIES");
        for (String key : Arrays.asList(
                "MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL")) {
            register(registrations, key, "DATABASE", true, true, true,
                    PROOF_SQL_CATALOG, sqlDatabaseReveal, sqlDatabaseCopy);
        }
        List<String> connectionPropertiesOnly =
                Collections.singletonList("CONNECTION_PROPERTIES");
        for (String key : Arrays.asList("ORACLE", "SQLSERVER")) {
            register(registrations, key, "DATABASE", true, true, true,
                    PROOF_SQL_CATALOG,
                    Collections.singletonList("password"), connectionPropertiesOnly);
        }
        register(registrations, "REDIS", "CACHE", false, true, true,
                PROOF_ACL_METADATA,
                Collections.singletonList("password"),
                Arrays.asList("PASSWORD", "CONNECTION_URL"));
        register(registrations, "ELASTICSEARCH", "SEARCH", false, true, true,
                PROOF_ACL_METADATA,
                Arrays.asList("password", "apiKey"),
                Arrays.asList("PASSWORD", "API_KEY", "CONNECTION_PROPERTIES"));
        // 2026-11-29：OSS connectivityVerifiable false→true。理由与 RABBITMQ 同批：
        // parser 已落 endpointHost/port，TCP 探针无副作用；此前六条 OSS 连接恒
        // 「不适用」——用户要的「每条连接都要精确验证可靠性」在这里是空白。
        // 注意边界：TCP 可达 ≠ 桶可读，凭证层仍需云 OpenAPI（未接入，见审计台账）。
        register(registrations, "OSS", "OBJECT_STORAGE", false, true, true,
                PROOF_UNVERIFIABLE,
                Collections.singletonList("secretKey"),
                Collections.singletonList("CLIENT_PROPERTIES"));
        register(registrations, "MILVUS", "VECTOR_DATABASE", false, true, true,
                PROOF_UNVERIFIABLE,
                Arrays.asList("ro_passwd", "rw_passwd"),
                Arrays.asList("READ_ONLY_PROPERTIES", "READ_WRITE_PROPERTIES"));
        register(registrations, "NACOS", "CONFIG_CENTER", false, false, false,
                PROOF_UNVERIFIABLE,
                Collections.<String>emptyList(), Collections.<String>emptyList());
        register(registrations, "KAFKA", "MESSAGING", false, true, true,
                PROOF_ACL_METADATA,
                Collections.singletonList("password"),
                Arrays.asList("SASL_PASSWORD", "CLIENT_PROPERTIES"));
        register(registrations, "ROCKETMQ", "MESSAGING", false, true, true,
                PROOF_ACL_METADATA,
                Arrays.asList("secretKey", "token"),
                Arrays.asList("SECRET_KEY", "CLIENT_PROPERTIES"));
        // 三百零二批：connectivityVerifiable false→true——RABBITMQ 纳入 TCP 连通
        // 探针（EndpointReachability PRODUCTS 扩容配套），生产/测试均可验证可用性。
        register(registrations, "RABBITMQ", "MESSAGING", false, true, true,
                PROOF_ACL_METADATA,
                Collections.singletonList("password"), connectionPropertiesOnly);
        for (String key : Arrays.asList("CANAL", "KETTLEPACK")) {
            register(registrations, key, "DATA_PIPELINE", false, true, true,
                    PROOF_UNVERIFIABLE,
                    Collections.singletonList("password"), connectionPropertiesOnly);
        }
        register(registrations, "DINGTALK", "INTEGRATION", false, true, false,
                PROOF_UNVERIFIABLE,
                Arrays.asList("accessToken", "syncWarnAccessToken", "updateWarnAccessToken"),
                Collections.singletonList("CLIENT_PROPERTIES"));
        register(registrations, UNKNOWN_PRODUCT_KEY, "UNKNOWN", false, false, false,
                PROOF_UNVERIFIABLE,
                Collections.<String>emptyList(), Collections.<String>emptyList());
        this.descriptors = Collections.unmodifiableMap(registrations);
        this.productKeys = Collections.unmodifiableSet(registrations.keySet());
    }

    public Set<String> productKeys() {
        return productKeys;
    }

    public boolean contains(String productKey) {
        String normalized = normalize(productKey);
        return normalized != null && descriptors.containsKey(normalized);
    }

    public InfrastructureProductDescriptor describe(String productKey) {
        String normalized = normalize(productKey);
        InfrastructureProductDescriptor descriptor =
                normalized == null ? null : descriptors.get(normalized);
        if (descriptor == null) {
            throw new IllegalArgumentException("Unregistered infrastructure product");
        }
        return descriptor;
    }

    public InfrastructureProductDescriptor describeOrUnknown(String productKey) {
        String normalized = normalize(productKey);
        InfrastructureProductDescriptor descriptor =
                normalized == null ? null : descriptors.get(normalized);
        return descriptor == null ? descriptors.get(UNKNOWN_PRODUCT_KEY) : descriptor;
    }

    /**
     * Maps legacy resource-catalog cloud categories onto canonical product keys.
     */
    public String canonicalKeyForLegacy(String legacyName) {
        String normalized = normalize(legacyName);
        if (normalized == null) {
            return UNKNOWN_PRODUCT_KEY;
        }
        normalized = normalized.toUpperCase(Locale.ROOT);
        if ("RDS".equals(normalized)) {
            return "MYSQL";
        }
        if ("POLARDB".equals(normalized)) {
            return "POLARDB_MYSQL";
        }
        return normalized;
    }

    private static void register(Map<String, InfrastructureProductDescriptor> registrations,
                                 String productKey,
                                 String architectureType,
                                 boolean database,
                                 boolean parserSupported,
                                 boolean connectivityVerifiable,
                                 String permissionProofKind,
                                 List<String> revealFields,
                                 List<String> copyFormats) {
        registrations.put(productKey, new InfrastructureProductDescriptor(
                productKey, architectureType, database, parserSupported,
                connectivityVerifiable, permissionProofKind, revealFields, copyFormats));
    }

    private static String normalize(String productKey) {
        if (productKey == null) {
            return null;
        }
        String trimmed = productKey.trim();
        // Lookups are case-sensitive on purpose: product keys are canonical
        // upper-case tokens and anything else must fail closed to UNKNOWN.
        return trimmed.isEmpty() ? null : trimmed;
    }
}
