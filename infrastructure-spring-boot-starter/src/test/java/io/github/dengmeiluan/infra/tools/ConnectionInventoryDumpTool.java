package io.github.dengmeiluan.infra.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.ConfigDocumentDecoder;
import io.github.dengmeiluan.infra.core.DefaultInfrastructureNacosDataPlaneClient;
import io.github.dengmeiluan.infra.core.InfrastructureSecretClassifier;
import io.github.dengmeiluan.infra.core.InfrastructureTypeDetector;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.parser.DatabaseConnectionParser;
import io.github.dengmeiluan.infra.parser.ElasticsearchConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParserRegistry;
import io.github.dengmeiluan.infra.parser.KafkaConnectionParser;
import io.github.dengmeiluan.infra.parser.MilvusConnectionParser;
import io.github.dengmeiluan.infra.parser.RabbitMqConnectionParser;
import io.github.dengmeiluan.infra.parser.RedisConnectionParser;
import io.github.dengmeiluan.infra.parser.RocketMqConnectionParser;
import io.github.dengmeiluan.infra.parser.ServiceIntegrationConnectionParser;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.security.InfrastructureAliyunCredentialProvider;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 连接中心全量连接文件校准——真实内容落盘 + 机器判定工具（20260921）。
 * ⚠仅手工触发：必须设置 CONN_CALIB_DUMP_DIR 才运行（否则跳过，全量套件零网络）。
 * 数据源=生产 Nacos 数据面（qa2/uat2/prd 三个已启用实例），链路与生产完全同源：
 * DefaultInfrastructureNacosDataPlaneClient（RAM 签名）→ ConfigDocumentDecoder →
 * InfrastructureTypeDetector → 八解析器注册表（含 scopedValues 前缀剥离语义）。
 * 产出：
 * ①{dumpDir}/dump/{env}__{ns}__{dataId}——真实配置文件原文（含密码，仅供本地
 *   LLM 校准代理读取；目录在仓外，严禁入库）；
 * ②{dumpDir}/machine-verdicts.jsonl——每文件一行的机器判定（不含任何密码值）。
 * AK/SK 从 CONN_CALIB_ENV_FILE（产线 .env 抓取件）读取，不写入任何输出。
 */
class ConnectionInventoryDumpTool {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void dumpInventory() throws Exception {
        String dumpDir = System.getenv("CONN_CALIB_DUMP_DIR");
        assumeTrue(dumpDir != null && !dumpDir.trim().isEmpty(),
                "CONN_CALIB_DUMP_DIR 未设置——校准工具仅在手工触发时运行");
        String envFile = System.getenv("CONN_CALIB_ENV_FILE");
        String envFilePath = envFile == null || envFile.trim().isEmpty()
                ? System.getProperty("java.io.tmpdir")
                        + File.separator + "quotehub-prod-env-inf.txt"
                : envFile;
        Map<String, String> env = readEnvFile(envFilePath);
        Path root = Paths.get(dumpDir);
        Path dump = root.resolve("dump");
        Files.createDirectories(dump);

        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setRequestTimeoutSeconds(15);
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances =
                new LinkedHashMap<>();
        instances.put("tencent-qa", instance(env, "TENCENT_QA", "qa",
                "qa"));
        instances.put("tencent-uat", instance(env, "TENCENT_UAT", "uat",
                "uat"));
        instances.put("aliyun-prod", instance(env, "ALIYUN_PROD", "prd",
                "intl-prd,spider,prd"));
        properties.setNacosDataPlaneInstances(instances);

        InfrastructureAliyunCredentialProvider provider = provider(env);
        DefaultInfrastructureNacosDataPlaneClient client = new DefaultInfrastructureNacosDataPlaneClient(
                properties, provider);
        ConfigDocumentDecoder decoder = new ConfigDocumentDecoder();
        InfrastructureTypeDetector detector = new InfrastructureTypeDetector();
        InfrastructureConnectionParserRegistry registry = new InfrastructureConnectionParserRegistry(
                Arrays.<InfrastructureConnectionParser>asList(
                        new DatabaseConnectionParser(new InfrastructureSecretClassifier()),
                        new RedisConnectionParser(new InfrastructureSecretClassifier()),
                        new ElasticsearchConnectionParser(new InfrastructureSecretClassifier()),
                        new KafkaConnectionParser(new InfrastructureSecretClassifier()),
                        new RocketMqConnectionParser(new InfrastructureSecretClassifier()),
                        new RabbitMqConnectionParser(new InfrastructureSecretClassifier()),
                        new MilvusConnectionParser(new InfrastructureSecretClassifier()),
                        new ServiceIntegrationConnectionParser(new InfrastructureSecretClassifier())));

        Path verdicts = root.resolve("machine-verdicts.jsonl");
        StringBuilder out = new StringBuilder();
        int total = 0;
        int parseFailures = 0;
        for (Map.Entry<String, InfrastructureModuleProperties.NacosDataPlaneInstance> entry
                : instances.entrySet()) {
            String name = entry.getKey();
            InfrastructureModuleProperties.NacosDataPlaneInstance instance = entry.getValue();
            AliyunCredentialDomain domain = "prd".equals(instance.getEnvironment())
                    ? AliyunCredentialDomain.PROD : AliyunCredentialDomain.TEST;
            String serverAddress = canonical(instance);
            String instanceId = instance.getInstanceId();
            for (String namespaceId : instance.getNamespaceIds()) {
                List<NacosConfigMetadata> configs = new ArrayList<>();
                int pageNum = 1;
                while (true) {
                    List<NacosConfigMetadata> page = client.listConfigs(domain,
                            serverAddress, instanceId, namespaceId, "public", pageNum, 100);
                    configs.addAll(page);
                    if (page.size() < 100) {
                        break;
                    }
                    pageNum++;
                }
                System.out.println("[calib] " + name + "/" + namespaceId + " configs="
                        + configs.size());
                for (NacosConfigMetadata metadata : configs) {
                    total++;
                    Map<String, Object> verdict = new LinkedHashMap<>();
                    verdict.put("env", instance.getEnvironment());
                    verdict.put("instance", instance.getInstanceName());
                    verdict.put("namespace", namespaceId);
                    verdict.put("group", "public");
                    verdict.put("dataId", metadata.getDataId());
                    verdict.put("format", metadata.getFormat());
                    String content;
                    try {
                        content = client.getConfigContent(domain, serverAddress,
                                instanceId, namespaceId, "public", metadata.getDataId());
                    } catch (RuntimeException exception) {
                        verdict.put("fetchError", String.valueOf(exception.getMessage()));
                        out.append(objectMapper.writeValueAsString(verdict)).append('\n');
                        parseFailures++;
                        continue;
                    }
                    String fileKey = instance.getEnvironment() + "__" + namespaceId
                            + "__" + sanitize(metadata.getDataId());
                    Files.write(dump.resolve(fileKey),
                            content.getBytes(StandardCharsets.UTF_8));
                    verdict.put("dumpFile", "dump/" + fileKey);
                    Map<String, String> values;
                    try {
                        values = decoder.decode(metadata.getFormat(), content);
                    } catch (RuntimeException exception) {
                        verdict.put("decodeError", String.valueOf(exception.getMessage()));
                        out.append(objectMapper.writeValueAsString(verdict)).append('\n');
                        parseFailures++;
                        continue;
                    }
                    verdict.put("keyCount", values.size());
                    verdict.put("keys", new ArrayList<>(values.keySet()));
                    Map<String, String> scoped = scopedValues("public",
                            metadata.getDataId(), values);
                    verdict.put("scopedApplied", !scoped.equals(values));
                    Optional<String> detected = detector.detect(metadata.getDataId());
                    String productType = detected.orElse("UNKNOWN");
                    verdict.put("productType", productType);
                    if ("UNKNOWN".equals(productType)) {
                        verdict.put("parseOk", false);
                        verdict.put("reason", "UNKNOWN_PRODUCT");
                        out.append(objectMapper.writeValueAsString(verdict)).append('\n');
                        parseFailures++;
                        continue;
                    }
                    try {
                        ResolvedInfrastructureConnection resolved = registry.parse(
                                source(instance, namespaceId, metadata, productType), scoped);
                        verdict.put("parseOk", true);
                        verdict.put("endpoint", resolved.getEndpointSummary());
                        verdict.put("principal", resolved.getPrincipalSummary());
                        SecretState state = resolved.getState();
                        verdict.put("state", state == null ? null : state.name());
                        verdict.put("safeFieldKeys",
                                new ArrayList<>(resolved.getSafeFields().keySet()));
                        verdict.put("secretFields",
                                new ArrayList<>(secretFieldNames(resolved)));
                    } catch (RuntimeException exception) {
                        verdict.put("parseOk", false);
                        verdict.put("reason", String.valueOf(exception.getMessage()));
                        parseFailures++;
                    }
                    out.append(objectMapper.writeValueAsString(verdict)).append('\n');
                }
            }
        }
        Files.write(verdicts, out.toString().getBytes(StandardCharsets.UTF_8));
        System.out.println("[calib] total=" + total + " parseFailures=" + parseFailures
                + " verdicts=" + verdicts);
    }

    private List<String> secretFieldNames(ResolvedInfrastructureConnection resolved) {
        List<String> names = new ArrayList<>();
        for (String field : Arrays.asList("password", "ro_passwd", "rw_passwd",
                "secretKey", "token")) {
            if (resolved.supportsReveal(field)) {
                names.add(field);
            }
        }
        return names;
    }

    /** 复刻 DefaultInfrastructureConnectionResolver.scopedValues 的前缀剥离语义（含 sharedGroupScope 回退）。 */
    private Map<String, String> scopedValues(String group, String dataId,
                                             Map<String, String> values) {
        String normalizedGroup = group.toLowerCase(Locale.ROOT).replace('-', '_');
        String normalizedDataId = dataId.toLowerCase(Locale.ROOT);
        int extension = normalizedDataId.lastIndexOf('.');
        String prefix = normalizedGroup + '.'
                + normalizedDataId.substring(0, extension) + '.';
        if (!containsPrefix(values.keySet(), prefix)) {
            String sharedPrefix = sharedGroupScope(normalizedGroup, values.keySet());
            if (sharedPrefix != null) {
                prefix = sharedPrefix;
            }
        }
        Map<String, String> scoped = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String key = entry.getKey();
            String scopedKey = key.startsWith(prefix)
                    ? key.substring(prefix.length()) : key;
            if (scopedKey.isEmpty() || scoped.putIfAbsent(scopedKey,
                    entry.getValue()) != null) {
                throw new IllegalStateException("SCOPED_KEY_CONFLICT:" + scopedKey);
            }
        }
        return scoped;
    }

    private boolean containsPrefix(java.util.Set<String> keys, String prefix) {
        for (String key : keys) {
            if (key.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 逐字复刻 DefaultInfrastructureConnectionResolver.sharedGroupScope。 */
    private String sharedGroupScope(String group, java.util.Set<String> keys) {
        String groupPrefix = group + '.';
        String sharedPrefix = null;
        for (String key : keys) {
            if (key == null || !key.startsWith(groupPrefix)) {
                return null;
            }
            int fieldSeparator = key.lastIndexOf('.');
            if (fieldSeparator <= groupPrefix.length()) {
                return null;
            }
            String candidate = key.substring(0, fieldSeparator + 1);
            if (sharedPrefix == null) {
                sharedPrefix = candidate;
            } else if (!sharedPrefix.equals(candidate)) {
                return null;
            }
        }
        return sharedPrefix;
    }

    private SourceLocator source(InfrastructureModuleProperties.NacosDataPlaneInstance instance,
                                 String namespaceId,
                                 NacosConfigMetadata metadata,
                                 String productType) {
        String dataId = metadata.getDataId();
        return new SourceLocator(
                "calib-" + dataId, "calib-" + dataId,
                instance.getRegionId(), instance.getInstanceId(),
                instance.getInstanceName(), namespaceId, namespaceId,
                "public", dataId, metadata.getFormat(), "CALIBRATION", productType);
    }

    private String canonical(InfrastructureModuleProperties.NacosDataPlaneInstance instance) {
        return instance.getInstanceId() + "-nacos-ans.mse.aliyuncs.com:8848";
    }

    private InfrastructureModuleProperties.NacosDataPlaneInstance instance(
            Map<String, String> env, String prefix, String environment,
            String namespaces) {
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        instance.setEnabled(true);
        instance.setEnvironment(environment);
        instance.setProviderType("DIRECT");
        instance.setRegionId("cn-shanghai");
        instance.setInstanceId(env.get("QUOTEHUB_NACOS_" + prefix + "_INSTANCE_ID"));
        instance.setInstanceName(env.getOrDefault("QUOTEHUB_NACOS_" + prefix
                + "_INSTANCE_NAME", instance.getInstanceId()));
        instance.setServerAddress(env.get("QUOTEHUB_NACOS_" + prefix + "_SERVER_ADDRESS"));
        List<String> ns = new ArrayList<>();
        for (String part : namespaces.split(",")) {
            ns.add(part.trim());
        }
        instance.setNamespaceIds(ns);
        List<String> groups = new ArrayList<>();
        groups.add("public");
        instance.setGroups(groups);
        return instance;
    }

    private InfrastructureAliyunCredentialProvider provider(Map<String, String> env) {
        String testId = env.get("QUOTEHUB_INFRA_ALIYUN_TEST_ACCESS_KEY_ID");
        String testSecret = env.get("QUOTEHUB_INFRA_ALIYUN_TEST_ACCESS_KEY_SECRET");
        String prodId = env.get("QUOTEHUB_INFRA_ALIYUN_PROD_ACCESS_KEY_ID");
        String prodSecret = env.get("QUOTEHUB_INFRA_ALIYUN_PROD_ACCESS_KEY_SECRET");
        return domain -> {
            String id = domain == AliyunCredentialDomain.PROD ? prodId : testId;
            String secret = domain == AliyunCredentialDomain.PROD ? prodSecret : testSecret;
            try {
                return new com.aliyun.credentials.Client(new com.aliyun.credentials.models.Config()
                        .setType("access_key")
                        .setAccessKeyId(id)
                        .setAccessKeySecret(secret));
            } catch (Exception exception) {
                throw new IllegalStateException("credential create failed", exception);
            }
        };
    }

    private Map<String, String> readEnvFile(String path) throws IOException {
        assumeTrue(new File(path).exists(), "产线 env 抓取件不存在: " + path);
        Map<String, String> env = new LinkedHashMap<>();
        for (String line : Files.readAllLines(Paths.get(path), StandardCharsets.UTF_8)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || !trimmed.contains("=")) {
                continue;
            }
            int eq = trimmed.indexOf('=');
            env.put(trimmed.substring(0, eq), trimmed.substring(eq + 1));
        }
        return env;
    }

    private String sanitize(String dataId) {
        return dataId.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
