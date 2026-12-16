package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import io.github.dengmeiluan.infra.config.InfrastructureDataSourceResolver;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyStore;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.ClassUtils;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import net.javacrumbs.shedlock.core.LockProvider;

/**
 * 统一基础设施安全审计自动配置（由 {@code InfrastructureAutoConfiguration} 经 {@code @Import} 引入）。
 *
 * <p>装配全部统一安全审计底座组件：
 * <ol>
 *   <li>{@link InfraSecurityAuditStore}：宿主主 {@code DataSource} 可用时落库（表
 *       {@code infra_security_audit}，启动期幂等建表 + 增量加列），否则安全降级为进程内环形存储；</li>
 *   <li>{@link InfraSecurityAuditService}：UI/WS + MCP 统一写入、MCP 密钥归属人自动解析、HMAC 防篡改封签、
 *       双向镜像闭环与查询导出；</li>
 *   <li>{@link BridgingInfrastructureAuditLoggerPostProcessor}：自动包装容器内的
 *       {@link InfrastructureAuditLogger} Bean，零修改接入 100% 既有审计调用点；</li>
 *   <li>{@link InfrastructureSecurityDenialAuditFilter}（order = {@code DEFAULT_FILTER_ORDER - 2}）与
 *       {@link InfrastructureSecurityDenialAuditFilter.HumanActivityAuditFilter}（order =
 *       {@code DEFAULT_FILTER_ORDER + 10}）：外层兜住全部 401/403，内层在 Spring Security 认证上下文有效期内
 *       捕获真实人类用户并留痕有价值的 UI 操作；</li>
 *   <li>{@link InfrastructureSecurityAuditController}：REST 查询 / 汇总 / CSV 导出接口。</li>
 * </ol>
 */
@Configuration
public class InfrastructureSecurityAuditAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureSecurityAuditAutoConfiguration.class);
    private static final String JDBC_TEMPLATE_CLASS = "org.springframework.jdbc.core.JdbcTemplate";

    @Bean("infrastructureSecurityAuditStore")
    @ConditionalOnMissingBean(InfraSecurityAuditStore.class)
    public InfraSecurityAuditStore infrastructureSecurityAuditStore(BeanFactory beanFactory,
                                                                    ObjectProvider<DataSource> dataSources) {
        DataSource targetDataSource = InfrastructureDataSourceResolver.resolveInfraDataSource(beanFactory, dataSources);
        if (targetDataSource != null && ClassUtils.isPresent(JDBC_TEMPLATE_CLASS, getClass().getClassLoader())) {
            try {
                JdbcInfraSecurityAuditStore store = new JdbcInfraSecurityAuditStore(targetDataSource);
                log.info("[Infrastructure] 统一安全审计存储：jdbc（{}，表 {}）",
                        store.isPostgreSql() ? "Infra PG 原生" : "非 PG 兜底",
                        JdbcInfraSecurityAuditStore.TABLE);
                return store;
            } catch (RuntimeException ex) {
                log.warn("[Infrastructure] 统一安全审计表 {} 初始化失败，已安全降级为进程内环形存储。原因：{}",
                        JdbcInfraSecurityAuditStore.TABLE, ex.getMessage());
                return new InMemoryInfraSecurityAuditStore();
            }
        }
        log.info("[Infrastructure] 统一安全审计存储：memory（未检测到可用 DataSource，容量 {}）",
                Integer.valueOf(InMemoryInfraSecurityAuditStore.CAPACITY));
        return new InMemoryInfraSecurityAuditStore();
    }

    @Bean("infrastructureSecurityAuditService")
    @ConditionalOnMissingBean
    public InfraSecurityAuditService infrastructureSecurityAuditService(
            InfraSecurityAuditStore auditStore,
            ObjectProvider<InfrastructureAuditDigestService> digestServiceProvider,
            ObjectProvider<McpProperties> mcpPropertiesProvider,
            ObjectProvider<InfrastructureAuditProperties> auditPropertiesProvider,
            ObjectProvider<LockProvider> lockProvider,
            BeanFactory beanFactory) {
        Function<String, String> keyOwnerResolver = buildKeyOwnerResolver(
                () -> beanFactory.getBeanProvider(McpKeyStore.class).getIfAvailable());
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                auditStore,
                digestServiceProvider.getIfAvailable(),
                mcpPropertiesProvider.getIfAvailable(),
                () -> beanFactory.getBeanProvider(InfrastructureAuditLogger.class).getIfAvailable(),
                () -> beanFactory.getBeanProvider(InfrastructureSecurityContext.class).getIfAvailable(),
                System::currentTimeMillis,
                keyOwnerResolver);
        InfrastructureAuditProperties auditProperties = auditPropertiesProvider.getIfAvailable();
        if (auditProperties != null) {
            service.setClientIpResolver(new TrustedClientIpResolver(auditProperties.getTrustedProxies()));
        }
        if (service.isDurable()) {
            service.startBackgroundProcessing(lockProvider.getIfAvailable());
        }
        return service;
    }

    @Bean("infrastructureBridgingAuditLoggerPostProcessor")
    public static BridgingInfrastructureAuditLoggerPostProcessor infrastructureBridgingAuditLoggerPostProcessor(
            BeanFactory beanFactory) {
        return new BridgingInfrastructureAuditLoggerPostProcessor(beanFactory);
    }

    @Bean("infrastructureSecurityAuditController")
    @ConditionalOnMissingBean
    public InfrastructureSecurityAuditController infrastructureSecurityAuditController(
            InfraSecurityAuditService auditService,
            ObjectProvider<InfrastructureSecurityContext> securityContextProvider) {
        return new InfrastructureSecurityAuditController(
                auditService,
                securityContextProvider.getIfAvailable());
    }

    @Bean("infrastructureSecurityDenialAuditFilter")
    public FilterRegistrationBean<InfrastructureSecurityDenialAuditFilter> infrastructureSecurityDenialAuditFilter(
            BeanFactory beanFactory) {
        FilterRegistrationBean<InfrastructureSecurityDenialAuditFilter> registration =
                new FilterRegistrationBean<InfrastructureSecurityDenialAuditFilter>();
        registration.setFilter(new InfrastructureSecurityDenialAuditFilter(
                () -> beanFactory.getBeanProvider(InfraSecurityAuditService.class).getIfAvailable(),
                () -> beanFactory.getBeanProvider(InfrastructureSecurityContext.class).getIfAvailable()));
        registration.addUrlPatterns("/api/infrastructure/*");
        registration.setOrder(SecurityProperties.DEFAULT_FILTER_ORDER - 2);
        return registration;
    }

    @Bean("infrastructureHumanActivityAuditFilter")
    public FilterRegistrationBean<InfrastructureSecurityDenialAuditFilter.HumanActivityAuditFilter>
    infrastructureHumanActivityAuditFilter(BeanFactory beanFactory) {
        FilterRegistrationBean<InfrastructureSecurityDenialAuditFilter.HumanActivityAuditFilter> registration =
                new FilterRegistrationBean<InfrastructureSecurityDenialAuditFilter.HumanActivityAuditFilter>();
        registration.setFilter(new InfrastructureSecurityDenialAuditFilter.HumanActivityAuditFilter(
                () -> beanFactory.getBeanProvider(InfraSecurityAuditService.class).getIfAvailable(),
                () -> beanFactory.getBeanProvider(InfrastructureSecurityContext.class).getIfAvailable()));
        registration.addUrlPatterns("/api/infrastructure/*");
        registration.setOrder(SecurityProperties.DEFAULT_FILTER_ORDER + 10);
        return registration;
    }

    /**
     * 构造带短时只读快照缓存的 MCP 密钥归属人解析器（零故障，支持 keyId / 6 位 id 前缀 / prefix / name 匹配）。
     */
    static Function<String, String> buildKeyOwnerResolver(Supplier<McpKeyStore> keyStoreSupplier) {
        return new CachedMcpKeyOwnerResolver(keyStoreSupplier);
    }

    private static final class CachedMcpKeyOwnerResolver implements Function<String, String> {
        private static final long CACHE_TTL_MS = 30_000L;
        private static final long MISS_REFRESH_COOLDOWN_MS = 5_000L;

        private final Supplier<McpKeyStore> keyStoreSupplier;
        private volatile KeyOwnerSnapshot snapshot = KeyOwnerSnapshot.EMPTY;

        CachedMcpKeyOwnerResolver(Supplier<McpKeyStore> keyStoreSupplier) {
            this.keyStoreSupplier = keyStoreSupplier;
        }

        @Override
        public String apply(String rawLookup) {
            if (rawLookup == null || keyStoreSupplier == null) {
                return null;
            }
            String lookup = rawLookup.trim();
            if (lookup.startsWith("key:") && lookup.length() > 4) {
                lookup = lookup.substring(4).trim();
            }
            if (lookup.isEmpty() || "-".equals(lookup)) {
                return null;
            }
            try {
                McpKeyStore store = keyStoreSupplier.get();
                if (store == null) {
                    return null;
                }
                long now = System.currentTimeMillis();
                KeyOwnerSnapshot current = this.snapshot;
                if (current.loadedAt > 0L && now - current.loadedAt < CACHE_TTL_MS) {
                    String cached = current.find(lookup);
                    if (cached != null) {
                        return cached;
                    }
                }
                // 优先精确按主键查（新签发 key 零延迟命中）
                McpKeyRecord exact = store.findById(lookup);
                if (exact != null && exact.getOwner() != null && !exact.getOwner().trim().isEmpty()) {
                    return exact.getOwner().trim();
                }
                // 刷新列表快照（按 TTL 或 miss 冷却闸门防高频扫表）
                if (now - current.loadedAt >= CACHE_TTL_MS || now - current.loadedAt >= MISS_REFRESH_COOLDOWN_MS) {
                    current = refreshSnapshot(store, now);
                }
                return current.find(lookup);
            } catch (RuntimeException ignored) {
                return null;
            }
        }

        private synchronized KeyOwnerSnapshot refreshSnapshot(McpKeyStore store, long now) {
            KeyOwnerSnapshot current = this.snapshot;
            if (current.loadedAt > 0L && now - current.loadedAt < MISS_REFRESH_COOLDOWN_MS) {
                return current;
            }
            List<McpKeyRecord> all = store.list();
            Map<String, String> byId = new HashMap<String, String>();
            Map<String, String> byId6 = new HashMap<String, String>();
            Map<String, String> byPrefix = new HashMap<String, String>();
            Map<String, String> byName = new HashMap<String, String>();
            if (all != null) {
                for (McpKeyRecord r : all) {
                    if (r == null || r.getOwner() == null || r.getOwner().trim().isEmpty()) {
                        continue;
                    }
                    String owner = r.getOwner().trim();
                    if (r.getId() != null && !r.getId().trim().isEmpty()) {
                        String id = r.getId().trim();
                        byId.put(id, owner);
                        if (id.length() >= 6) {
                            byId6.putIfAbsent(id.substring(0, 6), owner);
                        }
                    }
                    if (r.getPrefix() != null && !r.getPrefix().trim().isEmpty()) {
                        byPrefix.put(r.getPrefix().trim(), owner);
                    }
                    if (r.getName() != null && !r.getName().trim().isEmpty()) {
                        byName.put(r.getName().trim(), owner);
                    }
                }
            }
            KeyOwnerSnapshot next = new KeyOwnerSnapshot(now, byId, byId6, byPrefix, byName);
            this.snapshot = next;
            return next;
        }

        private static final class KeyOwnerSnapshot {
            static final KeyOwnerSnapshot EMPTY = new KeyOwnerSnapshot(
                    0L, new HashMap<String, String>(), new HashMap<String, String>(),
                    new HashMap<String, String>(), new HashMap<String, String>());

            final long loadedAt;
            final Map<String, String> byId;
            final Map<String, String> byId6;
            final Map<String, String> byPrefix;
            final Map<String, String> byName;

            KeyOwnerSnapshot(long loadedAt,
                             Map<String, String> byId,
                             Map<String, String> byId6,
                             Map<String, String> byPrefix,
                             Map<String, String> byName) {
                this.loadedAt = loadedAt;
                this.byId = byId;
                this.byId6 = byId6;
                this.byPrefix = byPrefix;
                this.byName = byName;
            }

            String find(String lookup) {
                String owner = byId.get(lookup);
                if (owner != null) {
                    return owner;
                }
                owner = byPrefix.get(lookup);
                if (owner != null) {
                    return owner;
                }
                owner = byName.get(lookup);
                if (owner != null) {
                    return owner;
                }
                owner = byId6.get(lookup);
                if (owner != null) {
                    return owner;
                }
                if (lookup.length() >= 6) {
                    for (Map.Entry<String, String> entry : byId.entrySet()) {
                        if (entry.getKey().startsWith(lookup)) {
                            return entry.getValue();
                        }
                    }
                    for (Map.Entry<String, String> entry : byPrefix.entrySet()) {
                        if (entry.getKey().startsWith(lookup)) {
                            return entry.getValue();
                        }
                    }
                }
                return null;
            }
        }
    }
}
