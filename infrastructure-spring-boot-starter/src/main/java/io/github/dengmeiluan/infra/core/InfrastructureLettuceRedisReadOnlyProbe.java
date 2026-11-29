package io.github.dengmeiluan.infra.core;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;

/**
 * Lettuce backed read-only Redis probe.
 *
 * <p>Implements both the reachability PING used by the connection verifier
 * and the O(1) single-key inspection (EXISTS/TYPE/TTL) used by the key probe
 * service. Only single-key read-only commands are issued; enumeration and
 * value-reading commands are never sent.</p>
 */
@Component
public class InfrastructureLettuceRedisReadOnlyProbe implements InfrastructureRedisConnectionVerifier.Probe, RedisKeyInspector, RedisCatalogDataPlane {

    @Override
    public InfrastructureRedisConnectionVerifier.ProbeOutcome ping(
            String host,
            int port,
            int database,
            boolean ssl,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        try (ProbeSession session = open(host, port, database, ssl, username, password,
                connectTimeoutSeconds, operationTimeoutSeconds)) {
            String response = session.commands.ping();
            return "PONG".equalsIgnoreCase(response)
                    ? InfrastructureRedisConnectionVerifier.ProbeOutcome.REACHABLE
                    : InfrastructureRedisConnectionVerifier.ProbeOutcome.UNREACHABLE;
        } catch (RedisCommandExecutionException exception) {
            return commandFailure(exception);
        } catch (RuntimeException exception) {
            return commandFailure(exception);
        }
    }

    @Override
    public RedisKeyInspection inspect(
            String host,
            int port,
            int database,
            boolean ssl,
            String username,
            char[] password,
            String key,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        if (key == null || key.trim().isEmpty()) {
            return RedisKeyInspection.outcome(RedisKeyProbeOutcome.POLICY_BLOCKED)
                    .message("key is required").build();
        }
        try (ProbeSession session = open(host, port, database, ssl, username, password,
                connectTimeoutSeconds, operationTimeoutSeconds)) {
            long exists = session.commands.exists(key);
            if (exists <= 0L) {
                return RedisKeyInspection.outcome(RedisKeyProbeOutcome.NOT_FOUND).build();
            }
            String type = session.commands.type(key);
            long ttl = session.commands.ttl(key);
            Long ttlSeconds = ttl < 0L ? null : Long.valueOf(ttl);
            RedisKeyInspection.Builder inspection = RedisKeyInspection
                    .outcome(RedisKeyProbeOutcome.FOUND)
                    .type(type)
                    .ttlSeconds(ttlSeconds);
            // 2026-11-29（用户裁决「REDIS 仅仅提供 key-value 查询即可」）：string 键读一次值，
            // 按 RedisValueMasker 截断/打码。非 string 不给 value——单键多字段读取不在本轮范围，
            // 如实缺席好过返回半截结构让人误读。
            if ("string".equalsIgnoreCase(type)) {
                String raw = session.commands.get(key);
                RedisValueMasker.Masked masked = RedisValueMasker.mask(raw);
                inspection.value(masked.getValue(), masked.isTruncated());
            }
            return inspection.build();
        } catch (RedisCommandExecutionException exception) {
            return commandInspectionFailure(exception);
        } catch (RuntimeException exception) {
            return commandInspectionFailure(exception);
        }
    }

    private static ProbeSession open(
            String host,
            int port,
            int database,
            boolean ssl,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        RedisURI uri = new RedisURI();
        uri.setHost(host);
        uri.setPort(port);
        uri.setDatabase(database);
        uri.setSsl(ssl);
        uri.setTimeout(Duration.ofSeconds(operationTimeoutSeconds));
        if (username != null && !username.trim().isEmpty()) {
            uri.setUsername(username);
        }
        if (password != null && password.length > 0) {
            uri.setPassword(password);
        }

        RedisClient client = RedisClient.create(uri);
        client.setOptions(ClientOptions.builder()
                .autoReconnect(false)
                .socketOptions(SocketOptions.builder()
                        .connectTimeout(Duration.ofSeconds(connectTimeoutSeconds))
                        .build())
                .build());
        // 2026-09-15 线程泄漏根治：connect 失败（不可达/超时/鉴权失败）时 client 尚未
        // 进入 ProbeSession 的 try-with-resources，必须就地 shutdown——否则其私有
        // DefaultClientResources（netty 事件循环+定时器+执行器线程组）永久泄漏。
        // 产线实证：失败源每轮扫描重试，17h 泄漏 47 组 epoll/timer/eventExecutor
        // 线程（共 144 线程、FD 782），是背景 CPU 与句柄增长的真凶。
        try {
            StatefulRedisConnection<String, String> connection = client.connect();
            return new ProbeSession(client, connection);
        } catch (RuntimeException exception) {
            client.shutdown();
            throw exception;
        }
    }

    private RedisKeyInspection commandInspectionFailure(RuntimeException exception) {
        String value = failureText(exception);
        if (value.contains("NOPERM")) {
            return RedisKeyInspection.outcome(RedisKeyProbeOutcome.PERMISSION_LIMITED)
                    .message("Redis key inspection permission is unavailable").build();
        }
        if (value.contains("NOAUTH") || value.contains("WRONGPASS")
                || value.contains("AUTHENTICATION")) {
            return RedisKeyInspection.outcome(RedisKeyProbeOutcome.AUTH_FAILED)
                    .message("Redis authentication failed").build();
        }
        return RedisKeyInspection.outcome(RedisKeyProbeOutcome.UNREACHABLE)
                .message("Redis key inspection could not reach the target").build();
    }

    private InfrastructureRedisConnectionVerifier.ProbeOutcome commandFailure(RuntimeException exception) {
        String value = failureText(exception);
        if (value.contains("NOPERM")) {
            return InfrastructureRedisConnectionVerifier.ProbeOutcome.PERMISSION_LIMITED;
        }
        if (value.contains("NOAUTH") || value.contains("WRONGPASS")
                || value.contains("AUTHENTICATION")) {
            return InfrastructureRedisConnectionVerifier.ProbeOutcome.AUTH_FAILED;
        }
        return InfrastructureRedisConnectionVerifier.ProbeOutcome.UNREACHABLE;
    }

    private static String failureText(RuntimeException exception) {
        StringBuilder messages = new StringBuilder();
        Throwable current = exception;
        while (current != null && messages.length() < 2048) {
            if (current.getMessage() != null) {
                messages.append(' ').append(current.getMessage().toUpperCase(Locale.ROOT));
            }
            current = current.getCause();
        }
        return messages.toString();
    }

    @Override
    public java.util.Map<String, String> fetchInstanceInfo(
            String host,
            int port,
            boolean ssl,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        try (ProbeSession session = open(host, port, 0, ssl, username, password,
                connectTimeoutSeconds, operationTimeoutSeconds)) {
            java.util.Map<String, String> result = new java.util.LinkedHashMap<>();
            String server = session.commands.info("server");
            String version = infoValue(server, "redis_version");
            if (version != null) {
                result.put("version", version);
            }
            String keyspace = session.commands.info("keyspace");
            long[] totals = keyspaceTotals(keyspace);
            if (totals[0] >= 0) {
                result.put("keyCount", String.valueOf(totals[0]));
                result.put("dbCount", String.valueOf(totals[1]));
            }
            return result;
        } catch (RuntimeException exception) {
            return java.util.Collections.emptyMap();
        }
    }

    /** 2026-09-04 面板：完整 INFO 一次取回并按节解析（仍是只读 INFO 契约）。 */
    @Override
    public java.util.Map<String, java.util.Map<String, String>> fetchInfoSections(
            String host,
            int port,
            boolean ssl,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        try (ProbeSession session = open(host, port, 0, ssl, username, password,
                connectTimeoutSeconds, operationTimeoutSeconds)) {
            String info = session.commands.info();
            return parseInfoSections(info);
        } catch (RuntimeException exception) {
            return java.util.Collections.emptyMap();
        }
    }

    /** INFO 文本 → 节名→(field→value)；# 开头为节头，节外字段（如两组 db 行）归入前一节。 */
    public static java.util.Map<String, java.util.Map<String, String>> parseInfoSections(String info) {
        java.util.Map<String, java.util.Map<String, String>> sections =
                new java.util.LinkedHashMap<>();
        if (info == null || info.isEmpty()) {
            return sections;
        }
        String current = null;
        for (String line : info.split("\r\n|\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (trimmed.startsWith("#")) {
                current = trimmed.substring(1).trim().toLowerCase(Locale.ROOT);
                sections.putIfAbsent(current, new java.util.LinkedHashMap<>());
                continue;
            }
            int colon = trimmed.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            java.util.Map<String, String> target = sections.get(current);
            if (target == null) {
                target = new java.util.LinkedHashMap<>();
                sections.put(current, target);
            }
            target.put(trimmed.substring(0, colon).trim(),
                    trimmed.substring(colon + 1).trim());
        }
        return sections;
    }

    /** INFO keyspace 汇总：[总 key 数, db 数]；不可考时 [-1, -1]。 */
    private static long[] keyspaceTotals(String info) {
        if (info == null || info.isEmpty()) {
            return new long[]{-1L, -1L};
        }
        long keys = 0;
        int dbs = 0;
        for (String line : info.split("\r\n|\n")) {
            int colon = line.indexOf(':');
            if (colon <= 0 || !line.startsWith("db")) {
                continue;
            }
            int keysIndex = line.indexOf("keys=");
            if (keysIndex < 0) {
                continue;
            }
            String value = line.substring(keysIndex + 5);
            int comma = value.indexOf(',');
            long parsed;
            try {
                parsed = Long.parseLong(comma < 0 ? value.trim() : value.substring(0, comma));
            } catch (NumberFormatException exception) {
                continue;
            }
            keys += parsed;
            dbs += 1;
        }
        return dbs == 0 ? new long[]{-1L, -1L} : new long[]{keys, dbs};
    }

    private static String infoValue(String info, String key) {
        if (info == null) {
            return null;
        }
        for (String line : info.split("\r\n|\n")) {
            if (line.startsWith(key + ":")) {
                return line.substring(key.length() + 1).trim();
            }
        }
        return null;
    }

    private static final class ProbeSession implements AutoCloseable {
        private final RedisClient client;
        private final StatefulRedisConnection<String, String> connection;
        private final RedisCommands<String, String> commands;

        private ProbeSession(
                RedisClient client,
                StatefulRedisConnection<String, String> connection) {
            this.client = client;
            this.connection = connection;
            this.commands = connection.sync();
        }

        @Override
        public void close() {
            connection.close();
            client.shutdown();
        }
    }
}
