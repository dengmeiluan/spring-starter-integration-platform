package io.github.dengmeiluan.infra.core;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.DefaultClientResources;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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

    /**
     * 进程级共享 Lettuce ClientResources（延迟初始化、固定 3 I/O + 3 计算守护线程）：
     * 消除每次探针/面板重建 Netty EventLoopGroup 造成的线程创建开销与 2s 静默期延迟。
     */
    private static final class SharedResourcesHolder {
        private static final AtomicInteger THREAD_SEQ = new AtomicInteger(0);
        static final ClientResources INSTANCE = DefaultClientResources.builder()
                .ioThreadPoolSize(3)
                .computationThreadPoolSize(3)
                .threadFactoryProvider(poolName -> new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable runnable) {
                        Thread thread = new Thread(runnable,
                                "infra-redis-" + poolName + "-" + THREAD_SEQ.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    }
                })
                .build();
    }

    /** 供 Redis 探针与详情面板复用的共享只读 Lettuce ClientResources 单例。 */
    public static ClientResources sharedClientResources() {
        return SharedResourcesHolder.INSTANCE;
    }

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
        InfrastructureCancelContext.checkCancelled();
        try (ProbeSession session = open(host, port, database, ssl, username, password,
                connectTimeoutSeconds, operationTimeoutSeconds)) {
            InfrastructureCancelContext.checkCancelled();
            String response = session.commands.ping();
            return "PONG".equalsIgnoreCase(response)
                    ? InfrastructureRedisConnectionVerifier.ProbeOutcome.REACHABLE
                    : InfrastructureRedisConnectionVerifier.ProbeOutcome.UNREACHABLE;
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RedisCommandExecutionException exception) {
            if (InfrastructureCancelContext.isCancelled()) {
                InfrastructureCancelContext.checkCancelled();
            }
            return commandFailure(exception);
        } catch (RuntimeException exception) {
            if (InfrastructureCancelContext.isCancelled()) {
                InfrastructureCancelContext.checkCancelled();
            }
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
        // 默认 fail-closed：未显式声明 readValue=true 时绝不发送取值命令。
        return inspect(host, port, database, ssl, username, password, key,
                false, connectTimeoutSeconds, operationTimeoutSeconds);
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
            boolean readValue,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        InfrastructureCancelContext.checkCancelled();
        if (key == null || key.trim().isEmpty()) {
            return RedisKeyInspection.outcome(RedisKeyProbeOutcome.POLICY_BLOCKED)
                    .message("key is required").build();
        }
        try (ProbeSession session = open(host, port, database, ssl, username, password,
                connectTimeoutSeconds, operationTimeoutSeconds)) {
            InfrastructureCancelContext.checkCancelled();
            return inspectCommands(session.commands, key, readValue);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RedisCommandExecutionException exception) {
            if (InfrastructureCancelContext.isCancelled()) {
                InfrastructureCancelContext.checkCancelled();
            }
            return commandInspectionFailure(exception);
        } catch (RuntimeException exception) {
            if (InfrastructureCancelContext.isCancelled()) {
                InfrastructureCancelContext.checkCancelled();
            }
            return commandInspectionFailure(exception);
        }
    }

    /**
     * 包内纯命令执行入口（便于单测用 mock RedisCommands 直接验证发出的命令集）。
     *
     * <p>{@code readValue == false}（生产/预发/未知环境）：仅执行 EXISTS/TYPE/PTTL
     * （以及 string 键可选的 STRLEN 字节数），绝不发送取值命令，保证零字节键值离开 Redis。
     * {@code readValue == true}（仅测试域）：string 键读值后经 {@link RedisValueMasker}
     * 截断打码，集合类型（hash/list/set/zset）补充 O(1) 基数（HLEN/LLEN/SCARD/ZCARD）。</p>
     */
    static RedisKeyInspection inspectCommands(
            RedisCommands<String, String> commands,
            String key,
            boolean readValue) {
        InfrastructureCancelContext.checkCancelled();
        Long exists = commands.exists(key);
        if (exists == null || exists.longValue() <= 0L) {
            return RedisKeyInspection.outcome(RedisKeyProbeOutcome.NOT_FOUND).build();
        }
        InfrastructureCancelContext.checkCancelled();
        String type = commands.type(key);
        InfrastructureCancelContext.checkCancelled();
        Long ttlSeconds = resolveTtlSeconds(commands, key);
        RedisKeyInspection.Builder inspection = RedisKeyInspection
                .outcome(RedisKeyProbeOutcome.FOUND)
                .type(type)
                .ttlSeconds(ttlSeconds);

        if (!readValue) {
            // 生产/非测试域：绝不调用 commands.get(...)；仅可选读 string 的 STRLEN 字节数（零值字节外泄）。
            if ("string".equalsIgnoreCase(type)) {
                Long byteLen = safeLongCommand(() -> commands.strlen(key));
                if (byteLen != null && byteLen.longValue() >= 0L) {
                    inspection.message("string 字节长度 " + byteLen);
                }
            }
            return inspection.build();
        }

        // 测试域（readValue == true）：string 读值并经 RedisValueMasker 截断打码；集合类型补 O(1) 基数。
        if ("string".equalsIgnoreCase(type)) {
            String raw = commands.get(key);
            RedisValueMasker.Masked masked = RedisValueMasker.mask(raw);
            inspection.value(masked.getValue(), masked.isTruncated());
        } else if ("hash".equalsIgnoreCase(type)) {
            inspection.cardinality(safeLongCommand(() -> commands.hlen(key)));
        } else if ("list".equalsIgnoreCase(type)) {
            inspection.cardinality(safeLongCommand(() -> commands.llen(key)));
        } else if ("set".equalsIgnoreCase(type)) {
            inspection.cardinality(safeLongCommand(() -> commands.scard(key)));
        } else if ("zset".equalsIgnoreCase(type)) {
            inspection.cardinality(safeLongCommand(() -> commands.zcard(key)));
        }
        return inspection.build();
    }

    private static Long resolveTtlSeconds(RedisCommands<String, String> commands, String key) {
        try {
            Long pttl = commands.pttl(key);
            if (pttl != null) {
                if (pttl.longValue() < 0L) {
                    return null;
                }
                if (pttl.longValue() == 0L) {
                    return Long.valueOf(0L);
                }
                return Long.valueOf((pttl.longValue() + 999L) / 1000L);
            }
        } catch (RedisCommandExecutionException ignored) {
            // 部分代理不支持 PTTL 时回退到 TTL（仍属只读元数据命令）
        }
        Long ttl = commands.ttl(key);
        return ttl == null || ttl.longValue() < 0L ? null : ttl;
    }

    private static Long safeLongCommand(java.util.function.Supplier<Long> supplier) {
        try {
            return supplier.get();
        } catch (RedisCommandExecutionException ignored) {
            // 某些受限 ACL 账号可能仅放行 EXISTS/TYPE/TTL，基数/长度命令被拒时诚实留 null
            return null;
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
        InfrastructureCancelContext.checkCancelled();
        int connectMs = InfrastructureCancelContext.boundTimeoutMillis(
                Math.max(1, connectTimeoutSeconds) * 1000);
        int operationMs = InfrastructureCancelContext.boundTimeoutMillis(
                Math.max(1, operationTimeoutSeconds) * 1000);
        RedisURI uri = new RedisURI();
        uri.setHost(host);
        uri.setPort(port);
        uri.setDatabase(database);
        uri.setSsl(ssl);
        uri.setTimeout(Duration.ofMillis(operationMs));
        if (username != null && !username.trim().isEmpty()) {
            uri.setUsername(username);
        }
        if (password != null && password.length > 0) {
            uri.setPassword(password);
        }

        final RedisClient client = RedisClient.create(sharedClientResources(), uri);
        client.setOptions(ClientOptions.builder()
                .autoReconnect(false)
                .socketOptions(SocketOptions.builder()
                        .connectTimeout(Duration.ofMillis(connectMs))
                        .build())
                .build());
        final AtomicReference<StatefulRedisConnection<String, String>> connRef =
                new AtomicReference<StatefulRedisConnection<String, String>>();
        final AtomicBoolean shutdownOnce = new AtomicBoolean(false);
        final Runnable cleanup = new Runnable() {
            @Override
            public void run() {
                if (!shutdownOnce.compareAndSet(false, true)) {
                    return;
                }
                StatefulRedisConnection<String, String> active = connRef.get();
                if (active != null) {
                    try {
                        active.close();
                    } catch (Throwable ignored) {
                        // ignore close failure on cancel
                    }
                }
                try {
                    client.shutdown(0, 0, TimeUnit.MILLISECONDS);
                } catch (Throwable ignored) {
                    // ignore shutdown failure
                }
            }
        };
        InfrastructureCancelContext.Scope cancelHook = InfrastructureCancelContext.register(cleanup);
        try {
            InfrastructureCancelContext.checkCancelled();
            StatefulRedisConnection<String, String> connection = client.connect();
            connRef.set(connection);
            if (InfrastructureCancelContext.isCancelled()) {
                cleanup.run();
                cancelHook.close();
                InfrastructureCancelContext.checkCancelled();
            }
            return new ProbeSession(connection, cleanup, cancelHook);
        } catch (RuntimeException exception) {
            cancelHook.close();
            cleanup.run();
            if (InfrastructureCancelContext.isCancelled()) {
                InfrastructureCancelContext.checkCancelled();
            }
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
        InfrastructureCancelContext.checkCancelled();
        try (ProbeSession session = open(host, port, 0, ssl, username, password,
                connectTimeoutSeconds, operationTimeoutSeconds)) {
            InfrastructureCancelContext.checkCancelled();
            java.util.Map<String, String> result = new java.util.LinkedHashMap<>();
            String server = session.commands.info("server");
            String version = infoValue(server, "redis_version");
            if (version != null) {
                result.put("version", version);
            }
            InfrastructureCancelContext.checkCancelled();
            String keyspace = session.commands.info("keyspace");
            long[] totals = keyspaceTotals(keyspace);
            if (totals[0] >= 0) {
                result.put("keyCount", String.valueOf(totals[0]));
                result.put("dbCount", String.valueOf(totals[1]));
            }
            return result;
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException exception) {
            if (InfrastructureCancelContext.isCancelled()) {
                InfrastructureCancelContext.checkCancelled();
            }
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
        InfrastructureCancelContext.checkCancelled();
        try (ProbeSession session = open(host, port, 0, ssl, username, password,
                connectTimeoutSeconds, operationTimeoutSeconds)) {
            InfrastructureCancelContext.checkCancelled();
            String info = session.commands.info();
            return parseInfoSections(info);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException exception) {
            if (InfrastructureCancelContext.isCancelled()) {
                InfrastructureCancelContext.checkCancelled();
            }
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
        private final RedisCommands<String, String> commands;
        private final Runnable cleanup;
        private final InfrastructureCancelContext.Scope cancelHook;

        private ProbeSession(
                StatefulRedisConnection<String, String> connection,
                Runnable cleanup,
                InfrastructureCancelContext.Scope cancelHook) {
            this.commands = connection.sync();
            this.cleanup = cleanup;
            this.cancelHook = cancelHook;
        }

        @Override
        public void close() {
            try {
                cancelHook.close();
            } finally {
                cleanup.run();
            }
        }
    }
}
