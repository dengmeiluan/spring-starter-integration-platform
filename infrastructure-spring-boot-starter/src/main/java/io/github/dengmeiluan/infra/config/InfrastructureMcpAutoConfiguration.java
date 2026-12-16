package io.github.dengmeiluan.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.mcp.McpAccessService;
import io.github.dengmeiluan.infra.mcp.McpController;
import io.github.dengmeiluan.infra.mcp.McpIpAllowlistGuard;
import io.github.dengmeiluan.infra.mcp.McpJsonRpcHandler;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.McpResourceReader;
import io.github.dengmeiluan.infra.mcp.McpToolDispatcher;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.mcp.audit.InMemoryMcpCallAuditStore;
import io.github.dengmeiluan.infra.mcp.audit.JdbcMcpCallAuditStore;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditStore;
import io.github.dengmeiluan.infra.mcp.key.InMemoryMcpKeyStore;
import io.github.dengmeiluan.infra.mcp.key.JdbcMcpKeyStore;
import io.github.dengmeiluan.infra.mcp.key.McpKeyAdminController;
import io.github.dengmeiluan.infra.mcp.key.McpKeyLiveProbeService;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.mcp.key.McpKeyStore;
import io.github.dengmeiluan.infra.mcp.key.McpSecretCipher;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.util.ClassUtils;

import javax.sql.DataSource;

/**
 * MCP 外部接入自动装配。默认关闭：仅当 infrastructure.mcp.enabled=true 时装配。
 * 所有 bean 均 @ConditionalOnMissingBean——宿主可替换（如自定义 McpToolDispatcher 接自有能力）。
 *
 * <p>P1（docs/MCP.md §8.4）新增密钥生命周期组件：{@code McpSecretCipher} /
 * {@code McpKeyStore} / {@code McpKeyService} / {@code McpKeyAdminController}。
 * bean 名一律 {@code infrastructure} 前缀——宿主可能同时引入别的 MCP starter
 * （实测过 {@code mcpAccessService} 这类通用名直接撞车启动失败）。
 */
@AutoConfiguration
/*
 * 2026-11-26 生产事故修正（方向修正）：MCP 允许「独立于核心开门」
 * （infrastructure.enabled=false + mcp.enabled=true，见 McpProductionWriteE2ETest），
 * 因此不能把整张装配表绑在总开关上。真正要修的是 dispatcher：它硬依赖
 * InfrastructureConnectionService/ResourceLocatorService，核心关掉时缺 Bean → 启动失败。
 * 改为 dispatcher 按 Bean 存在装配（@ConditionalOnBean + @AutoConfigureAfter），
 * handler 容忍 dispatcher 缺席（tools/call 回可行动错误），与其余「软注入」判例一致。
 */
@ConditionalOnProperty(prefix = "infrastructure.mcp", name = "enabled", havingValue = "true")
@AutoConfigureAfter(InfrastructureAutoConfiguration.class)
@EnableConfigurationProperties(McpProperties.class)
public class InfrastructureMcpAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureMcpAutoConfiguration.class);

    /** spring-jdbc 缺席的宿主（纯内存控制台）不该被密钥面拖死：按类名探测，不引编译期硬依赖。 */
    private static final String JDBC_TEMPLATE_CLASS = "org.springframework.jdbc.core.JdbcTemplate";

    @Bean("infrastructureMcpToolRegistry")
    @ConditionalOnMissingBean
    public McpToolRegistry mcpToolRegistry() {
        return new McpToolRegistry();
    }

    /** key 明文回显用的加密器（主密钥缺失时进程内随机 + WARN，见 McpSecretCipher）。 */
    @Bean("infrastructureMcpSecretCipher")
    @ConditionalOnMissingBean
    public McpSecretCipher infrastructureMcpSecretCipher(McpProperties properties) {
        return new McpSecretCipher(properties.getKeyEncryptionKey(), properties.getKeyEncryptionActiveKeyId(),
                properties.getKeyEncryptionKeyring());
    }

    /**
     * 密钥存储：宿主 DataSource 可用时落库（{@code infra_mcp_key}，启动期幂等建表），
     * 否则退回进程内。
     *
     * <p>为什么在**一个方法里**做选档而不是两个 {@code @ConditionalOnBean(DataSource)} /
     * {@code @ConditionalOnMissingBean} 的 Bean 方法：starter 自己还有一个
     * {@code infrastructureDataSource}（且被标记为非自动装配候选），按类型「数候选」判档
     * 会把选择逻辑交给条件注解的解析顺序——那是一个只有到宿主现场才会暴露的坑。
     * 这里显式解析、显式决策、显式打日志，运维一眼能看出自己落到了哪一档。
     */
    @Bean("infrastructureMcpKeyStore")
    @ConditionalOnMissingBean(McpKeyStore.class)
    public McpKeyStore infrastructureMcpKeyStore(org.springframework.beans.factory.BeanFactory beanFactory,
                                                 ObjectProvider<DataSource> dataSources,
                                                 ObjectProvider<ObjectMapper> objectMappers) {
        DataSource targetDataSource = InfrastructureDataSourceResolver.resolveInfraDataSource(beanFactory, dataSources);
        if (targetDataSource != null && ClassUtils.isPresent(JDBC_TEMPLATE_CLASS, getClass().getClassLoader())) {
            try {
                ObjectMapper mapper = objectMappers.getIfAvailable();
                JdbcMcpKeyStore store = new JdbcMcpKeyStore(targetDataSource, mapper);
                log.info("[Infrastructure] MCP key 存储：jdbc（{}，表 {}）",
                        store.isPostgreSql() ? "Infra PG 原生" : "非 PG 兜底", "infra_mcp_key");
                return store;
            } catch (RuntimeException ex) {
                log.warn("[Infrastructure] MCP key 落库失败（表 infra_mcp_key 初始化异常），已退回内存档：{}",
                        ex.getMessage());
                return new InMemoryMcpKeyStore();
            }
        }
        log.warn("[Infrastructure] MCP key 存储：memory（未检测到可用 DataSource）——进程重启后已签发的 key 全部失效");
        return new InMemoryMcpKeyStore();
    }

    /**
     * 密钥生命周期服务。弱依赖 {@code McpToolRegistry}（工具白名单校验）与审计 SPI：
     * 两者缺席时服务仍可用——白名单不校验比「签不出 key」更可接受，而审计缺席是既有口径（no-op + WARN）。
     */
    @Bean("infrastructureMcpKeyService")
    @ConditionalOnMissingBean
    public McpKeyService infrastructureMcpKeyService(McpProperties properties,
                                                     McpKeyStore keyStore,
                                                     McpSecretCipher cipher,
                                                     ObjectProvider<McpToolRegistry> registryProvider,
                                                     ObjectProvider<InfrastructureAuditLogger> auditProvider,
                                                     ObjectProvider<McpCallAuditRecorder> auditRecorderProvider) {
        return new McpKeyService(properties, keyStore, cipher,
                registryProvider.getIfAvailable(), auditProvider.getIfAvailable(),
                defaultMcpClock(), auditRecorderProvider.getIfAvailable());
    }

    /** 默认时钟（可被宿主替换的真实毫秒时钟）。 */
    private static java.util.function.LongSupplier defaultMcpClock() {
        return new java.util.function.LongSupplier() {
            @Override
            public long getAsLong() {
                return System.currentTimeMillis();
            }
        };
    }

    /**
     * 调用审计存储（P2）：宿主主 DataSource 可用时落库（{@code infra_mcp_call}，启动期幂等建表），
     * 否则进程内环形档（容量见 {@link InMemoryMcpCallAuditStore#CAPACITY}）。
     *
     * <p>与 key 存储同一个「一个方法里显式选档」的理由（见 {@code infrastructureMcpKeyStore}）：
     * 按类型数候选会把选择逻辑交给条件注解的解析顺序，那只有到宿主现场才暴露。
     *
     * <p><b>建表失败不阻断启动</b>：审计丢的是历史，不该让应用起不来。降级到内存档 + WARN，
     * 报文写清后果（重启即空）与修法（给主库建表权限或自行建表）。
     */
    @Bean("infrastructureMcpCallAuditStore")
    @ConditionalOnMissingBean(McpCallAuditStore.class)
    public McpCallAuditStore infrastructureMcpCallAuditStore(
            org.springframework.beans.factory.BeanFactory beanFactory,
            ObjectProvider<DataSource> dataSources) {
        DataSource targetDataSource = InfrastructureDataSourceResolver.resolveInfraDataSource(beanFactory, dataSources);
        if (targetDataSource != null && ClassUtils.isPresent(JDBC_TEMPLATE_CLASS, getClass().getClassLoader())) {
            try {
                JdbcMcpCallAuditStore store = new JdbcMcpCallAuditStore(targetDataSource);
                log.info("[Infrastructure] MCP 调用审计存储：jdbc（{}，表 {}）",
                        store.isPostgreSql() ? "Infra PG 原生" : "非 PG 兜底", "infra_mcp_call");
                return store;
            } catch (RuntimeException ex) {
                log.warn("[Infrastructure] MCP 调用审计落库失败，已退回内存档：{}", ex.getMessage());
                return new InMemoryMcpCallAuditStore();
            }
        }
        log.warn("[Infrastructure] MCP 调用审计存储：memory（未检测到可用 DataSource）");
        return new InMemoryMcpCallAuditStore();
    }

    /**
     * 审计写入器（P2）：一条 JSON-RPC 调用一条 + 两族日志 + 懒 prune。
     *
     * <p>**刻意不在 starter 里起调度线程**（没有 {@code @Scheduled}、没有
     * {@code ScheduledExecutorService}）：宿主关掉 {@code @EnableScheduling} 就静默不跑，
     * 多实例时又是 N 个实例定时同时 DELETE；改成「下次请求顺带判定」，有请求才有必要维护。
     */
    @Bean("infrastructureMcpCallAuditRecorder")
    @ConditionalOnMissingBean
    public McpCallAuditRecorder infrastructureMcpCallAuditRecorder(
            McpProperties properties,
            McpCallAuditStore auditStore,
            ObjectProvider<io.github.dengmeiluan.infra.audit.InfraSecurityAuditService> securityAuditServiceProvider) {
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(auditStore, properties);
        io.github.dengmeiluan.infra.audit.InfraSecurityAuditService securityAuditService =
                securityAuditServiceProvider == null ? null : securityAuditServiceProvider.getIfAvailable();
        if (securityAuditService != null) {
            recorder.setSecurityAuditService(securityAuditService);
        }
        return recorder;
    }

    /**
     * 密钥面板数据面。安全上下文用 ObjectProvider 软取：
     * MCP 允许独立于核心开门（{@code infrastructure.enabled=false} + {@code mcp.enabled=true}），
     * 此时 {@code InfrastructureSecurityContext} 可能不存在——控制器收到 null 后 fail-closed（403 + 修法报文），
     * 而不是启动即炸。
     */
    @Bean("infrastructureMcpKeyLiveProbeService")
    @ConditionalOnMissingBean
    public McpKeyLiveProbeService infrastructureMcpKeyLiveProbeService(
            McpKeyService keyService,
            ObjectProvider<McpJsonRpcHandler> rpcHandlerProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        return new McpKeyLiveProbeService(keyService,
                rpcHandlerProvider == null ? null : rpcHandlerProvider.getIfAvailable(),
                objectMapperProvider == null ? null : objectMapperProvider.getIfAvailable());
    }

    @Bean("infrastructureMcpKeyAdminController")
    @ConditionalOnMissingBean
    public McpKeyAdminController infrastructureMcpKeyAdminController(
            McpKeyService keyService,
            ObjectProvider<InfrastructureSecurityContext> securityContextProvider,
            ObjectProvider<McpKeyLiveProbeService> liveProbeServiceProvider) {
        return new McpKeyAdminController(keyService,
                securityContextProvider == null ? null : securityContextProvider.getIfAvailable(),
                liveProbeServiceProvider == null ? null : liveProbeServiceProvider.getIfAvailable());
    }

    @Bean("infrastructureMcpAccessService")
    @ConditionalOnMissingBean
    public McpAccessService mcpAccessService(McpProperties properties,
                                             InfrastructureAuditLogger auditLogger,
                                             ObjectProvider<McpKeyService> keyServiceProvider) {
        // store 存在时认证先查 store、未命中回落 yml bootstrap key（见 McpAccessService 类注释）
        return new McpAccessService(properties, auditLogger,
                keyServiceProvider == null ? null : keyServiceProvider.getIfAvailable());
    }

    @Bean("infrastructureMcpToolDispatcher")
    @ConditionalOnMissingBean
    @ConditionalOnBean({InfrastructureConnectionService.class, InfrastructureResourceLocatorService.class})
    public McpToolDispatcher mcpToolDispatcher(ObjectProvider<InfrastructurePlatformLinkService> platformLinkProvider,
                                               InfrastructureConnectionService connectionService,
                                               InfrastructureResourceLocatorService resourceLocatorService,
                                               ObjectProvider<InfrastructureConfigCenterService> configCenterProvider,
                                               ObjectProvider<InfrastructureUnifiedSearchDocMapper> unifiedSearchMapperProvider,
                                               ObjectProvider<McpKeyService> keyServiceProvider) {
        // 配置中心默认关闭：用 ObjectProvider 取值，未装配时传 null——
        // infra_config_center 的每个 action 都会 fail-closed，不会误放行
        // 平台链接同理软注入（2026-11-16 真实宿主 boot 实证）：MCP 允许独立于核心开门
        // （infrastructure.enabled=false + mcp.enabled=true 是合法形态，见
        // McpProductionWriteE2ETest），核心未装配时平台链接工具优雅拒绝而非炸启动。
        // 2026-11-19 P0 两件同判例软注入：unified_search 的 mapper（检索面未装配时
        // 该工具明确报「未装配」）与 session 配额回显的 keyService（密钥面未开时
        // enforced=false，不影响身份/权限回显）——都不许把「模块没开」变成宿主启动失败。
        return new McpToolInvoker(platformLinkProvider == null ? null : platformLinkProvider.getIfAvailable(),
                connectionService, resourceLocatorService,
                configCenterProvider == null ? null : configCenterProvider.getIfAvailable(),
                unifiedSearchMapperProvider == null ? null : unifiedSearchMapperProvider.getIfAvailable(),
                keyServiceProvider == null ? null : keyServiceProvider.getIfAvailable());
    }

    @Bean("infrastructureMcpJsonRpcHandler")
    @ConditionalOnMissingBean
    public McpJsonRpcHandler mcpJsonRpcHandler(McpToolRegistry registry,
                                               McpAccessService accessService,
                                               ObjectProvider<McpToolDispatcher> dispatcherProvider,
                                               ObjectMapper objectMapper,
                                               McpProperties properties,
                                               ObjectProvider<McpCallAuditRecorder> auditRecorderProvider,
                                               ObjectProvider<McpResourceReader> resourceReaderProvider,
                                               ObjectProvider<io.github.dengmeiluan.infra.spi.InfrastructureCache> cacheProvider) {
        // 2026-11-23 v3.5：传共享缓存 → 异步续传任务可跨实例取回（多实例部署的关键）。
        // 2026-11-26：核心未装配（enabled=false）时 dispatcher 缺席——handler 容忍并 fail-closed，
        // 而不是让「整站停用」变成启动失败。
        McpToolDispatcher dispatcher = dispatcherProvider == null ? null : dispatcherProvider.getIfAvailable();
        final McpJsonRpcHandler handler = new McpJsonRpcHandler(registry, accessService,
                dispatcher,
                objectMapper,
                auditRecorderProvider.getIfAvailable(), resourceReaderProvider.getIfAvailable(),
                properties, properties.getPath(), cacheProvider.getIfAvailable());
        if (dispatcher instanceof McpToolInvoker) {
            ((McpToolInvoker) dispatcher).setTaskCoordinator(new McpToolInvoker.TaskCoordinator() {
                @Override
                public java.util.Map<String, Object> getTask(
                        io.github.dengmeiluan.infra.mcp.McpPrincipal principal, String taskId, boolean consume) {
                    return handler.getTaskForOwner(principal, taskId, consume);
                }

                @Override
                public java.util.Map<String, Object> listTasks(
                        io.github.dengmeiluan.infra.mcp.McpPrincipal principal, int limit) {
                    return handler.listTasksForOwner(principal, limit);
                }

                @Override
                public java.util.Map<String, Object> cancelTask(
                        io.github.dengmeiluan.infra.mcp.McpPrincipal principal, String taskId, String reason) {
                    return handler.cancelTaskForOwner(principal, taskId, reason);
                }
            });
        }
        return handler;
    }

    /**
     * 资源面读取器（P3）：{@code resources/read} 的实现。
     *
     * <p>三个中心服务全部软注入（{@code ObjectProvider}）：MCP 允许独立于核心开门，
     * 核心未装配时资源面应当**优雅拒绝**（明确报「模块未装配」）而不是启动期炸掉宿主。
     * 这与平台链接工具的处理是同一个判例（见 {@code mcpToolDispatcher}）。
     */
    @Bean("infrastructureMcpResourceReader")
    @ConditionalOnMissingBean
    public McpResourceReader infrastructureMcpResourceReader(
            ObjectProvider<InfrastructureConnectionService> connectionProvider,
            ObjectProvider<InfrastructureResourceLocatorService> resourceProvider,
            ObjectProvider<InfrastructurePlatformLinkService> platformLinkProvider,
            ObjectProvider<InfrastructureConfigCenterService> configCenterProvider,
            ObjectMapper objectMapper) {
        // 配置中心同样软注入：宿主未开 infrastructure.config-center.enabled 时
        // infra://configs/* 模板仍在目录里（能力声明），read 诚实报「模块未装配」。
        // 传 null 与 4 参兼容构造等价，但这里显式走 5 参——装配点只有一个形态，
        // 不会出现「4 参兼容构造将来被删、这里悄悄退化」的漂移。
        return new McpResourceReader(connectionProvider.getIfAvailable(),
                resourceProvider.getIfAvailable(), platformLinkProvider.getIfAvailable(),
                configCenterProvider.getIfAvailable(), objectMapper);
    }

    @Bean("infrastructureMcpIpAllowlistGuard")
    @ConditionalOnMissingBean
    public McpIpAllowlistGuard infrastructureMcpIpAllowlistGuard(McpProperties properties) {
        return new McpIpAllowlistGuard(properties);
    }

    @Bean("infrastructureMcpController")
    @ConditionalOnMissingBean
    public McpController mcpController(
            McpJsonRpcHandler handler,
            McpProperties properties,
            ObjectProvider<McpCallAuditRecorder> auditRecorderProvider,
            ObjectProvider<McpIpAllowlistGuard> ipAllowlistGuardProvider,
            ObjectProvider<InfraSecurityAuditService> securityAuditServiceProvider) {
        // 端点路径随 infrastructure.mcp.path 走（宿主可能与其它 MCP 共存，需可配置）
        McpIpAllowlistGuard guard = ipAllowlistGuardProvider == null ? null : ipAllowlistGuardProvider.getIfAvailable();
        if (guard == null) {
            guard = new McpIpAllowlistGuard(properties);
        }
        return new McpController(
                handler,
                properties.getPath(),
                properties,
                auditRecorderProvider == null ? null : auditRecorderProvider.getIfAvailable(),
                guard,
                securityAuditServiceProvider == null ? null : securityAuditServiceProvider.getIfAvailable());
    }

    /**
     * 运营面板的只读数据面。**刻意也挂在 mcp.enabled 闸门内**：
     * 但注意它与 MCP 端点不同——即使 MCP 关着，宿主也可能需要看到「它关着」这件事，
     * 所以当前实现随开关走；若将来需要「关闭状态下也能检查」，把本 bean 移到
     * 非条件装配即可，面板自身已能正确表达 enabled=false。
     */
    @Bean("infrastructureMcpAdminController")
    @ConditionalOnMissingBean
    public io.github.dengmeiluan.infra.mcp.McpAdminController mcpAdminController(
            McpProperties properties, McpToolRegistry registry) {
        return new io.github.dengmeiluan.infra.mcp.McpAdminController(properties, registry);
    }
}
